package radio.ks3ckc.cwaf.cw

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * CW (Morse) demodulator for off-air signals: it finds the station near the
 * tone it is set to, measures the station's own speed, and reads the keying
 * against the noise actually present.
 *
 * ## Front end
 * The audio is mixed down so [CwConfig.toneHz] sits at zero, low-passed and
 * decimated to about [BASEBAND_RATE] samples a second. Everything after that
 * works on this slow complex signal, so none of it costs much.
 *
 * ## Tone tracking
 * A [CwToneTracker] watches the spectrum [CwConfig.CAPTURE_RANGE_HZ] either
 * side of the tone and reports where the station really is. The rest of the
 * decoder runs a tenth of a second behind it, so by the time the first dit of
 * an over reaches the detector the detector is already on its frequency.
 * [toneHz] is where the decoder is listening.
 *
 * ## Detection
 * A second, fine mixer centres the tracked tone and a window a little shorter
 * than a dit averages it: narrow enough to shed most of the noise, short enough
 * that a dit still reaches full height. Because the window is symmetric a mark
 * crosses half height exactly as far from each of its ends, so its measured
 * length is its true length. The decision on each sample is made a window
 * late, so "half height" can be taken against the mark's own height: a mark
 * starts at half the level it is about to reach and ends at half the level it
 * has just had, which follows a signal through fading. The last mark's level
 * ([markLevel]) is remembered for a few dits, so that much weaker blips between
 * the marks are not taken for marks. Runs too short to be keying are ignored.
 *
 * ## Squelch
 * The tracker's noise reading, scaled to what the detection window passes, is
 * the noise floor ([noiseFloorDb]). In the noise-tracking modes
 * ([CwSquelchMode.AUTO], [CwSquelchMode.SEMI]) the squelch opens while the
 * tracker has a station and the smoothed level ([levelDb]) stands a margin
 * above that floor; [CwSquelchMode.MANUAL] opens it at a fixed level instead.
 * A mark must itself clear about the level that opens the squelch. The squelch
 * then holds open for [SQUELCH_HANG_DITS] dits, long enough to bridge a word
 * gap. A decoder starts with the squelch shut.
 *
 * ## Timing
 * CW has no clock: a mark is a dit or a dah, a gap separates elements,
 * characters or words, and the unit is whatever the sender's hand makes it. A
 * [CwTimingEstimator] works the dit out from the marks and gaps heard, starting
 * from [CwConfig.charWpm] but not bound to it ([speedWpm] is what it finds).
 * Marks are turned into dits and dahs only when their character ends, by which
 * time the estimate has seen them; at the start of an over, before it has
 * heard enough, characters are held back for a moment rather than printed on a
 * guess. The gap that makes a word space follows the sender's own spacing, so
 * wide (Farnsworth) character gaps stop being read as spaces after the first
 * few characters.
 *
 * State persists across [process] calls, so audio can be streamed in any chunk
 * size. The decoder runs about a fifth of a second behind its input; [finish]
 * pushes the remainder through when the audio has ended.
 *
 * @param config modem parameters
 * @param onChar optional per-character sink; [process] also returns the chunk
 */
class CwDecoder(
    val config: CwConfig,
    private val onChar: ((Char) -> Unit)? = null,
) {
    // --- front end: mix to baseband, low-pass, decimate ----------------------
    private val decimation = (config.sampleRate / BASEBAND_RATE).roundToInt().coerceAtLeast(1)
    private val rate = config.sampleRate.toDouble() / decimation
    private val lowPass = lowPassTaps(decimation)
    private val mixI = DoubleArray(lowPass.size)
    private val mixQ = DoubleArray(lowPass.size)
    private var mixAt = 0
    private var untilBaseband = decimation
    private val toneStep = 2.0 * PI * config.toneHz / config.sampleRate
    private var tonePhase = 0.0

    // --- tone tracker and the delay that lets it lead the detector ------------
    private val blockLength = (BLOCK_SECONDS * rate).roundToInt().coerceAtLeast(8)
    private val hop = blockLength / 2
    private val tracker = CwToneTracker(
        rate, blockLength, CwConfig.CAPTURE_RANGE_HZ, rate / hop,
        // "Just now", to the squelch: the detector's own delay behind the tracker, and a dit or so over.
        freshSeconds = (LOOKAHEAD_HOPS * hop + 3 * maxWindowSamples(rate)) / rate,
    )
    private val blockI = DoubleArray(blockLength)
    private val blockQ = DoubleArray(blockLength)
    private val orderedI = DoubleArray(blockLength)
    private val orderedQ = DoubleArray(blockLength)
    private var blockAt = 0
    private var untilBlock = blockLength
    private var seenLock = 0

    private val lookahead = LOOKAHEAD_HOPS * hop
    private val delayI = DoubleArray(lookahead)
    private val delayQ = DoubleArray(lookahead)
    private var delayAt = 0
    private var finePhase = 0.0

    // --- detection window ------------------------------------------------------
    private val maxWindow = maxWindowSamples(rate)
    private val minWindow = (MIN_WINDOW_SECONDS * rate).roundToInt().coerceIn(4, maxWindow)
    private val channelI = DoubleArray(maxWindow)
    private val channelQ = DoubleArray(maxWindow)
    private var channelAt = 0
    private var window = DoubleArray(0)
    private var windowNoiseGain = 1.0
    private var smoothLength = 1
    private var minMark = 1
    private var minGap = 1

    // --- level, noise floor, squelch --------------------------------------------
    private val configDit = config.ditSamples / decimation
    private val marginRatio = 10.0.pow((config.squelchOpenMarginDb ?: CwConfig.AUTO_SQUELCH_MARGIN_DB) / 10.0)
    private val manualLevel = 10.0.pow(config.squelchLevelDb / 10.0)
    private var smoothed = 0.0
    private var floorPower = 0.0
    private var samplesSinceAbove = Int.MAX_VALUE
    private var chunkPeakDb = MIN_LEVEL_DB
    private var chunkHadLevel = false

    // --- keyed decision ----------------------------------------------------------
    // The last 2·span + 1 levels: the one being decided on sits in the middle,
    // with a window's worth after it (what is coming) and before it (what has been).
    private val span = maxWindow
    private val levels = DoubleArray(2 * span + 1)
    private var levelsAt = 0
    private var markLevel = 0.0
    private var rawOn = false
    private var keyed = false
    private var run = 0
    private var pending = 0
    private var peak = 0.0
    private var pendingPeak = 0.0

    // --- timing / framing ---------------------------------------------------------
    private val timing = CwTimingEstimator(
        startDit = configDit,
        minDit = 1.2 * rate / MAX_WPM,
        maxDit = 1.2 * rate / MIN_WPM,
    )
    private val marks = DoubleArray(MAX_ELEMENTS)
    private val gapAfter = DoubleArray(MAX_ELEMENTS)
    private var elements = 0
    private val pattern = StringBuilder()
    private var charGapDits = STANDARD_CHAR_GAP
    private var wordGapDits = wordGapFor(STANDARD_CHAR_GAP)
    private var wideGapsRunning = 0
    private var narrowestWideGap = Double.MAX_VALUE
    private var spaceDone = true
    private var lastWasSpace = true
    private var forgotten = true
    private var speedHeard = false

    /** Whether the squelch is open, i.e. the decoder is treating the channel as carrying a signal. */
    var squelchOpen = config.squelchMode == CwSquelchMode.OFF
        private set

    /**
     * The level in the decoder's passband in dB relative to a full-scale tone
     * (0 dB): the highest it reached during the last [process] call.
     */
    var levelDb = MIN_LEVEL_DB
        private set

    /**
     * The noise floor in the decoder's passband, on the same scale as [levelDb].
     * Tracked in every mode, so the operator can see it while choosing a manual level.
     */
    var noiseFloorDb = MIN_LEVEL_DB
        private set

    /** The tone the decoder is listening on: the tracked station's, or [CwConfig.toneHz] when it has none. */
    val toneHz: Double get() = config.toneHz + if (tracker.locked) tracker.offsetHz else 0.0

    /** Whether [toneHz] is a station the decoder has found, rather than just the tone it was set to. */
    val toneLocked: Boolean get() = tracker.locked

    /** The speed of the station being copied in WPM, or null until one has been heard. */
    val speedWpm: Double? get() = if (speedHeard) 1.2 * rate / timing.dit else null

    init {
        setWindow(windowFor(configDit))
    }

    /** Reset all demodulator state to its power-on condition. */
    fun reset() {
        mixI.fill(0.0); mixQ.fill(0.0); mixAt = 0; untilBaseband = decimation; tonePhase = 0.0
        tracker.reset()
        blockI.fill(0.0); blockQ.fill(0.0); blockAt = 0; untilBlock = blockLength; seenLock = 0
        delayI.fill(0.0); delayQ.fill(0.0); delayAt = 0; finePhase = 0.0
        channelI.fill(0.0); channelQ.fill(0.0); channelAt = 0
        smoothed = 0.0; floorPower = 0.0; samplesSinceAbove = Int.MAX_VALUE
        chunkPeakDb = MIN_LEVEL_DB; chunkHadLevel = false
        levelDb = MIN_LEVEL_DB; noiseFloorDb = MIN_LEVEL_DB
        squelchOpen = config.squelchMode == CwSquelchMode.OFF
        levels.fill(0.0); levelsAt = 0
        markLevel = 0.0; rawOn = false; keyed = false; run = 0; pending = 0; peak = 0.0; pendingPeak = 0.0
        timing.reset()
        elements = 0
        charGapDits = STANDARD_CHAR_GAP; wordGapDits = wordGapFor(STANDARD_CHAR_GAP)
        wideGapsRunning = 0; narrowestWideGap = Double.MAX_VALUE
        spaceDone = true; lastWasSpace = true; forgotten = true; speedHeard = false
        setWindow(windowFor(configDit))
    }

    /** Feed 16-bit PCM; see [process] (FloatArray). */
    fun process(samples: ShortArray): String {
        val f = FloatArray(samples.size)
        for (i in samples.indices) f[i] = samples[i] / 32768.0f
        return process(f)
    }

    /**
     * Feed a chunk of mono audio. Returns the text decoded from this chunk
     * (possibly empty); each character is also delivered to [onChar].
     */
    fun process(samples: FloatArray): String {
        val sb = StringBuilder()
        chunkPeakDb = MIN_LEVEL_DB
        chunkHadLevel = false
        for (s in samples) frontEnd(s.toDouble(), sb)
        if (chunkHadLevel) levelDb = chunkPeakDb
        return sb.toString()
    }

    /**
     * The audio has ended: run [seconds] of silence through, so the text still
     * inside the decoder's delay comes out. Returns that text.
     */
    fun finish(seconds: Double = FINISH_SECONDS): String =
        process(FloatArray((seconds * config.sampleRate).toInt().coerceAtLeast(0)))

    /** One audio sample: mix it down and, every [decimation] samples, hand on one baseband sample. */
    private fun frontEnd(x: Double, sb: StringBuilder) {
        mixI[mixAt] = x * cos(tonePhase)
        mixQ[mixAt] = -x * sin(tonePhase)
        tonePhase += toneStep
        if (tonePhase >= 2.0 * PI) tonePhase -= 2.0 * PI
        if (++mixAt == mixI.size) mixAt = 0
        if (--untilBaseband > 0) return
        untilBaseband = decimation

        // The ring's oldest sample is at mixAt; the taps are symmetric, so the order does not matter.
        var i = 0.0
        var q = 0.0
        var k = 0
        for (n in mixAt until mixI.size) {
            i += lowPass[k] * mixI[n]
            q += lowPass[k] * mixQ[n]
            k++
        }
        for (n in 0 until mixAt) {
            i += lowPass[k] * mixI[n]
            q += lowPass[k] * mixQ[n]
            k++
        }
        baseband(i, q, sb)
    }

    /** One baseband sample: show it to the tracker, then detect on the sample from [lookahead] ago. */
    private fun baseband(i: Double, q: Double, sb: StringBuilder) {
        blockI[blockAt] = i
        blockQ[blockAt] = q
        if (++blockAt == blockLength) blockAt = 0
        if (--untilBlock == 0) {
            untilBlock = hop
            for (k in 0 until blockLength) {
                val n = (blockAt + k) % blockLength
                orderedI[k] = blockI[n]
                orderedQ[k] = blockQ[n]
            }
            tracker.update(orderedI, orderedQ)
            if (tracker.lockCount != seenLock) {
                // A different signal: neither the last one's level nor its speed says anything about this one.
                seenLock = tracker.lockCount
                markLevel = 0.0
                timing.forget()
            }
        }

        val di = delayI[delayAt]
        val dq = delayQ[delayAt]
        delayI[delayAt] = i
        delayQ[delayAt] = q
        if (++delayAt == lookahead) delayAt = 0

        // Fine mixer: bring the tracked tone to zero.
        val offset = if (tracker.locked) tracker.offsetHz else 0.0
        finePhase += 2.0 * PI * offset / rate
        if (finePhase >= PI) finePhase -= 2.0 * PI else if (finePhase < -PI) finePhase += 2.0 * PI
        val c = cos(finePhase)
        val s = sin(finePhase)
        channelI[channelAt] = di * c + dq * s
        channelQ[channelAt] = dq * c - di * s
        if (++channelAt == maxWindow) channelAt = 0

        var yi = 0.0
        var yq = 0.0
        var n = channelAt
        for (k in window.indices) {
            if (--n < 0) n = maxWindow - 1
            yi += window[k] * channelI[n]
            yq += window[k] * channelQ[n]
        }
        // A full-scale tone arrives here with I² + Q² = 1/4, so ×4 puts it at 1 (0 dB).
        envelope(4.0 * (yi * yi + yq * yq), sb)
    }

    /** One sample of power in the detection window: level, noise floor, squelch, then the keyed decision. */
    private fun envelope(p: Double, sb: StringBuilder) {
        levels[levelsAt] = p
        if (++levelsAt == levels.size) levelsAt = 0

        // The level the squelch judges by: the mean over the last two windows.
        // (A plain mean, not a decaying one, which would take half a second to
        // come down from a strong signal.)
        var sum = 0.0
        var n = levelsAt
        for (k in 0 until smoothLength) {
            if (--n < 0) n = levels.size - 1
            sum += levels[n]
        }
        smoothed = sum / smoothLength
        val db = decibels(smoothed)
        if (db > chunkPeakDb) chunkPeakDb = db
        chunkHadLevel = true

        floorPower = 4.0 * tracker.noisePower * windowNoiseGain
        noiseFloorDb = decibels(floorPower)
        val floor = maxOf(floorPower, MIN_POWER)

        val above = when (config.squelchMode) {
            CwSquelchMode.OFF -> true
            CwSquelchMode.MANUAL -> smoothed > manualLevel
            // A level over the noise is not enough: there must be a signal with
            // a frequency of its own here. A strong station next door throws
            // clicks across the whole passband every time it keys.
            CwSquelchMode.AUTO, CwSquelchMode.SEMI -> tracker.fresh && smoothed > floor * marginRatio
        }
        if (above) {
            samplesSinceAbove = 0
        } else if (samplesSinceAbove < Int.MAX_VALUE) {
            samplesSinceAbove++
        }
        val dit = timing.dit
        squelchOpen = samplesSinceAbove <= SQUELCH_HANG_DITS * dit + span

        // The decision is made on the level from `span` samples ago, knowing
        // the highest level in the window after it and in the window before it.
        n = levelsAt // the oldest level
        var recent = 0.0
        for (k in 0..span) {
            if (levels[n] > recent) recent = levels[n]
            if (++n == levels.size) n = 0
        }
        // n is now one past the middle
        val pd = levels[if (n == 0) levels.size - 1 else n - 1]
        var coming = pd
        for (k in 0 until span) {
            if (levels[n] > coming) coming = levels[n]
            if (++n == levels.size) n = 0
        }

        // What a single mark must clear: the level that opens the squelch, or
        // a little less for a mark in the company of others. The first mark
        // after a pause gets no such allowance — that is where a burst of
        // noise would otherwise print as a stray E.
        val company = if (keyed || run <= COMPANY_DITS * dit) MARK_GATE else 1.0
        val gate = when (config.squelchMode) {
            CwSquelchMode.OFF -> OPEN_GATE_RATIO * floorPower
            CwSquelchMode.MANUAL -> company * manualLevel
            CwSquelchMode.AUTO, CwSquelchMode.SEMI -> company * floor * marginRatio
        }
        // Noise alone peaks a few times over its mean; the mark level never falls under that.
        if (markLevel < NOISE_PEAK_RATIO * floorPower) markLevel = NOISE_PEAK_RATIO * floorPower
        val threshold = if (rawOn) {
            // A mark ends when it falls well under the height it has just had ...
            maxOf(MARK_OFF * recent, GATE_RELEASE * gate)
        } else {
            // ... and starts when it rises to half the height it is about to
            // reach, as long as that is not far below the last mark.
            maxOf(MARK_ON * maxOf(coming, MARK_MEMORY * markLevel), gate)
        }
        rawOn = squelchOpen && pd > threshold

        key(rawOn, pd, dit, sb)
    }

    /** Debounce the raw decision into marks and gaps, and time them. */
    private fun key(raw: Boolean, pd: Double, dit: Double, sb: StringBuilder) {
        run++
        if (raw != keyed) {
            if (pending == 0) pendingPeak = 0.0
            pending++
            if (raw && pd > pendingPeak) pendingPeak = pd
            if (pending >= (if (raw) minMark else minGap)) {
                // The change happened `pending` samples ago; the run before it ended there.
                val ended = (run - pending).toDouble()
                if (keyed) markEnded(ended, sb) else gapEnded(ended, sb)
                keyed = raw
                run = pending
                pending = 0
                peak = pendingPeak
                if (keyed) markLevel = peak
            }
        } else {
            pending = 0
        }

        if (keyed) {
            if (pd > peak) {
                peak = pd
                markLevel = pd
            }
        } else {
            // Let the mark level sink once the sender has paused, so a weaker
            // station (or the same one, faded) is not held to the old level.
            if (run > MARK_HOLD_DITS * dit) markLevel *= exp(-MARK_DECAY_PER_DIT / dit)
            if (pending == 0) gapTick(run.toDouble(), dit, sb)
        }
    }

    private fun markEnded(length: Double, sb: StringBuilder) {
        timing.addMark(length)
        if (timing.settled) speedHeard = true
        if (elements == MAX_ELEMENTS) forceOut(sb)
        marks[elements] = length
        gapAfter[elements] = 0.0
        elements++
        spaceDone = false
        forgotten = false
    }

    private fun gapEnded(length: Double, sb: StringBuilder) {
        if (elements == 0 && lastWasSpace && forgotten) return // the silence before anything was heard
        timing.addGap(length)
        val dit = timing.dit
        if (speedHeard && length >= CHAR_GAP * dit) noteCharGap(length / dit)
        if (elements > 0) {
            gapAfter[elements - 1] = length
            release(length, ended = true, dit, sb)
        }
    }

    /** The gap after the last mark has grown to [gap]: print what it completes. */
    private fun gapTick(gap: Double, dit: Double, sb: StringBuilder) {
        if (elements > 0) release(gap, ended = false, dit, sb)
        if (elements == 0 && !spaceDone && gap >= wordGapDits * dit) {
            spaceDone = true
            space(sb)
        }
        if (!forgotten && gap >= FORGET_GAP_DITS * dit) {
            // A long pause: what comes next may be another station at another speed.
            forgotten = true
            timing.forget()
        }
    }

    /**
     * Print the characters among the waiting marks that a gap has completed.
     * [lastGap] is the gap after the last of them, [ended] whether that gap is
     * over (a new mark has begun) or still running.
     */
    private fun release(lastGap: Double, ended: Boolean, dit: Double, sb: StringBuilder) {
        // Before the speed is known, wait: either for enough marks to know it,
        // or for a pause long enough that the sender has plainly stopped.
        if (!timing.settled && lastGap < UNSETTLED_GAP_DITS * dit) return
        var start = 0
        for (i in 0 until elements) {
            val gap = if (i < elements - 1) gapAfter[i] else lastGap
            if (gap < CHAR_GAP * dit) continue
            character(start, i, dit, sb)
            if ((i < elements - 1 || ended) && gap >= wordGapDits * dit) space(sb)
            start = i + 1
        }
        drop(start)
        if (start > 0 && elements == 0) retune(dit)
    }

    /** No character gap in [MAX_ELEMENTS] marks: break at the widest gap rather than lose them all. */
    private fun forceOut(sb: StringBuilder) {
        var widest = 0
        for (i in 1 until elements - 1) if (gapAfter[i] > gapAfter[widest]) widest = i
        character(0, widest, timing.dit, sb)
        drop(widest + 1)
    }

    private fun drop(count: Int) {
        if (count <= 0) return
        for (i in count until elements) {
            marks[i - count] = marks[i]
            gapAfter[i - count] = gapAfter[i]
        }
        elements -= count
    }

    /** Decode marks [from]..[to] as one character and print it. */
    private fun character(from: Int, to: Int, dit: Double, sb: StringBuilder) {
        pattern.setLength(0)
        for (i in from..to) pattern.append(if (marks[i] >= CwTimingEstimator.DIT_DAH_BOUNDARY * dit) '-' else '.')
        val ch = Morse.decode(pattern.toString()) ?: return
        sb.append(ch)
        onChar?.invoke(ch)
        lastWasSpace = false
    }

    private fun space(sb: StringBuilder) {
        if (lastWasSpace) return
        sb.append(' ')
        onChar?.invoke(' ')
        lastWasSpace = true
    }

    /** Learn how wide this sender's character gaps are, and from that what counts as a word gap. */
    private fun noteCharGap(dits: Double) {
        if (dits < wordGapDits) {
            charGapDits += CHAR_GAP_ADAPT * (dits - charGapDits)
            wideGapsRunning = 0
            narrowestWideGap = Double.MAX_VALUE
        } else if (dits < LONGEST_SPACING_GAP) {
            // A run of nothing but "word gaps" is no run of one-letter words:
            // the sender spaces the characters wider than was assumed
            // (Farnsworth timing). Take the narrowest of them as the character gap.
            if (dits < narrowestWideGap) narrowestWideGap = dits
            if (++wideGapsRunning >= WIDE_SPACING_RUN) {
                charGapDits = narrowestWideGap
                wideGapsRunning = 0
                narrowestWideGap = Double.MAX_VALUE
            }
        }
        wordGapDits = wordGapFor(charGapDits)
    }

    /** Between characters, with the speed known: fit the detection window to the dit. */
    private fun retune(dit: Double) {
        if (!timing.settled) return
        val wanted = windowFor(dit)
        if (abs(wanted - window.size) > WINDOW_STEP * window.size) setWindow(wanted)
    }

    private fun windowFor(dit: Double): Int = (WINDOW_DITS * dit).roundToInt().coerceIn(minWindow, maxWindow)

    private fun setWindow(length: Int) {
        // Hann: symmetric, so mark lengths survive it, and with skirts low enough to shut out a neighbour.
        val shape = DoubleArray(length) { k -> 0.5 - 0.5 * cos(2.0 * PI * (k + 0.5) / length) }
        val sum = shape.sum()
        window = DoubleArray(length) { shape[it] / sum }
        windowNoiseGain = window.sumOf { it * it }
        smoothLength = (SMOOTH_WINDOWS * length).roundToInt().coerceIn(1, levels.size)
        minMark = (MIN_MARK_WINDOWS * length).roundToInt().coerceAtLeast(2)
        minGap = (MIN_GAP_WINDOWS * length).roundToInt().coerceAtLeast(2)
    }

    private fun decibels(power: Double): Double = (10.0 * log10(power + 1e-30)).coerceAtLeast(MIN_LEVEL_DB)

    private fun wordGapFor(charGap: Double): Double = (WORD_GAP_RATIO * charGap).coerceIn(MIN_WORD_GAP, MAX_WORD_GAP)

    companion object {
        /** The lowest level reported: below any real audio, and a floor for silence. */
        const val MIN_LEVEL_DB = -96.0
        private val MIN_POWER = 10.0.pow(MIN_LEVEL_DB / 10.0)

        /** The rate the detector works at, in samples a second. */
        private const val BASEBAND_RATE = 1000.0

        /** Length of the front end's low-pass, in baseband samples. */
        private const val FRONT_TAPS_PER_STEP = 8

        /** The tone tracker looks at blocks this long, half-overlapped ... */
        private const val BLOCK_SECONDS = 0.064

        /** ... and leads the detector by this many half-blocks. */
        private const val LOOKAHEAD_HOPS = 3

        /** The detection window is this much of a dit, within these limits. */
        private const val WINDOW_DITS = 0.9
        private const val MIN_WINDOW_SECONDS = 0.018
        private const val MAX_WINDOW_SECONDS = 0.054

        /** The window is refitted when the dit has moved it by more than this fraction. */
        private const val WINDOW_STEP = 0.12

        /** The squelch looks at the level smoothed over this many windows. */
        private const val SMOOTH_WINDOWS = 2.0

        /**
         * A mark shorter than this much of the window is not keying: a burst of
         * noise, or the click of a station keying next door, comes through the
         * window as a pulse about this long. A dropout inside a mark is shorter still.
         */
        private const val MIN_MARK_WINDOWS = 0.5
        private const val MIN_GAP_WINDOWS = 0.35

        /** A mark starts above this fraction of the height it is about to reach, and ends below [MARK_OFF] of the height it has had: either side of half height (0.25 in power). */
        private const val MARK_ON = 0.30
        private const val MARK_OFF = 0.20

        /** A mark within [COMPANY_DITS] dits of the last need only clear this fraction (−3 dB) of the level that opens the squelch ... */
        private const val MARK_GATE = 0.5
        private const val COMPANY_DITS = 4.0

        /** ... and, once keyed, may dip to this fraction of that before it ends. */
        private const val GATE_RELEASE = 0.5

        /** With the squelch off a mark need only stand this far over the noise floor (4 dB): noise often does. */
        private const val OPEN_GATE_RATIO = 2.5

        /**
         * A mark may be this much weaker than the last one (7 dB) and still be
         * measured against its own height; a weaker one than that is measured
         * against this fraction of the last, and has to be half of that to count.
         */
        private const val MARK_MEMORY = 0.2

        /** The mark level is never taken to be less than this many times the noise floor. */
        private const val NOISE_PEAK_RATIO = 4.0

        /** The mark level holds for this many dits of silence, then sinks at [MARK_DECAY_PER_DIT] (in nepers of power: about 2 dB) a dit. */
        private const val MARK_HOLD_DITS = 2.5
        private const val MARK_DECAY_PER_DIT = 0.46

        /** The squelch stays open this long after the level last cleared the threshold: over a word gap (7 dits). */
        private const val SQUELCH_HANG_DITS = 10.0

        /** A gap of this many dits ends the character. */
        private const val CHAR_GAP = 2.0

        /** Before the speed is known, a gap this long still ends the character: the sender has stopped. */
        private const val UNSETTLED_GAP_DITS = 5.0

        /** A gap this long ends the over: the timing heard so far is dropped (the dit estimate is kept). */
        private const val FORGET_GAP_DITS = 30.0

        /** Character gaps are three dits by the book; a word gap is one this many times the sender's usual character gap. */
        private const val STANDARD_CHAR_GAP = 3.0
        private const val WORD_GAP_RATIO = 1.7
        private const val MIN_WORD_GAP = 4.5
        private const val MAX_WORD_GAP = 25.0
        private const val CHAR_GAP_ADAPT = 0.15

        /** This many gaps in a row all taken for word gaps mean the character gap is wider than thought; a gap past [LONGEST_SPACING_GAP] dits is a pause, not spacing. */
        private const val WIDE_SPACING_RUN = 5
        private const val LONGEST_SPACING_GAP = 40.0

        /** The most marks held waiting for a character gap; no character has this many. */
        private const val MAX_ELEMENTS = 16

        /** The range of speeds the timing estimator will consider. */
        private const val MIN_WPM = 5.0
        private const val MAX_WPM = 60.0

        /** How much silence [finish] runs through by default: more than the decoder's delay plus a word gap at any usual speed. */
        private const val FINISH_SECONDS = 1.0

        private fun maxWindowSamples(rate: Double): Int = (MAX_WINDOW_SECONDS * rate).roundToInt().coerceAtLeast(4)

        /**
         * A low-pass for decimating by [decimation]: a Blackman-windowed sinc
         * cutting off at half the output rate, summing to one.
         */
        private fun lowPassTaps(decimation: Int): DoubleArray {
            val length = FRONT_TAPS_PER_STEP * decimation
            val centre = (length - 1) / 2.0
            val taps = DoubleArray(length) { n ->
                val t = (n - centre) / decimation
                val sinc = if (abs(t) < 1e-9) 1.0 else sin(PI * t) / (PI * t)
                val blackman = 0.42 - 0.5 * cos(2.0 * PI * n / (length - 1).coerceAtLeast(1)) +
                    0.08 * cos(4.0 * PI * n / (length - 1).coerceAtLeast(1))
                sinc * blackman
            }
            val sum = taps.sum()
            return DoubleArray(length) { taps[it] / sum }
        }
    }
}
