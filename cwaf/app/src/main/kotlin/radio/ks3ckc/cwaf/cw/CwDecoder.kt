package radio.ks3ckc.cwaf.cw

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.sin

/**
 * CW (Morse) demodulator with adaptive tone detection and self-calibrating
 * element/gap timing.
 *
 * ## Tone detection
 * A quadrature (I/Q) product detector tuned to [CwConfig.toneHz], followed by a
 * one-pole low-pass smoother, gives a running estimate of the energy at the
 * keying tone. A slow-decay peak tracker (`agcMax`) makes the keyed/unkeyed
 * decision *relative* to the signal's own level, so it works regardless of
 * absolute volume, and a Schmitt trigger (hysteresis) debounces it.
 *
 * ## Squelch
 * That relative decision has no idea whether anything is there: on an empty
 * channel it keys on the noise's own peaks and prints a stream of E, I, S and
 * H. The squelch gates it. It smooths the tone energy over a quarter of a dit
 * and, in the noise-tracking modes ([CwSquelchMode.AUTO], [CwSquelchMode.SEMI]),
 * follows the channel's noise floor: a tracker that drops quickly into the gaps
 * between elements and climbs back slowly, so keying does not drag it up to the
 * signal. The squelch opens while the level stands a margin above that floor —
 * a ratio, so it behaves the same at any audio level — and then holds open for
 * [SQUELCH_HANG_DITS] dits, long enough to bridge a word gap.
 * [CwSquelchMode.MANUAL] compares the level with a fixed threshold instead.
 *
 * A decoder starts with the squelch shut and takes the first level it sees as
 * the floor, so it prints nothing while it finds out what the channel sounds
 * like. Started in the middle of an element, it misses that element and opens
 * on the next one.
 *
 * ## Timing recovery
 * CW has no clock — meaning is carried entirely by the *durations* of key-down
 * marks (dit vs dah) and key-up gaps (intra-character / inter-character /
 * inter-word). The decoder measures each run in samples and classifies it
 * against an adaptive dit-length estimate ([ditEst]) that tracks the incoming
 * speed:
 *
 *  - a key-down shorter than 2 dits is a **dit**, otherwise a **dah**;
 *  - a key-up ≥ 2 dits ends the **character** (decode + emit);
 *  - a key-up ≥ 5 dits also ends the **word** (emit a space).
 *
 * Characters flush on the trailing gap (not the next key-down), so the final
 * character of a transmission still prints once the carrier drops. State
 * persists across [process] calls, so audio can be streamed in any chunk size.
 *
 * Note: the gap thresholds are calibrated for standard (PARIS) spacing. Heavy
 * Farnsworth spacing — where inter-character gaps are stretched well beyond
 * three dits — can read as word breaks; robust Farnsworth *decode* is a known
 * area for refinement (the encoder's Farnsworth timing is exact regardless).
 *
 * @param config modem parameters
 * @param onChar optional per-character sink; [process] also returns the chunk
 */
class CwDecoder(
    val config: CwConfig,
    private val onChar: ((Char) -> Unit)? = null,
) {
    // --- tone detector -----------------------------------------------------
    private val toneInc = 2.0 * PI * config.toneHz / config.sampleRate
    private val lpAlpha = exp(-2.0 * PI * config.detectorHalfWidthHz / config.sampleRate)

    private var angle = 0.0
    private var iAcc = 0.0
    private var qAcc = 0.0

    // --- keyed decision (relative AGC + Schmitt) ---------------------------
    private var agcMax = 0.0
    private var keyed = false

    // --- squelch (level against the noise floor, or a fixed level) ----------
    // All three time constants scale with the dit, like the detector's own
    // low-pass, so the squelch behaves the same at every speed.
    private val smoothAlpha = 1.0 - exp(-1.0 / (SQUELCH_SMOOTH_DITS * config.ditSamples))
    private val floorFallAlpha = 1.0 - exp(-1.0 / (FLOOR_FALL_DITS * config.ditSamples))
    private val floorRiseAlpha = 1.0 - exp(-1.0 / (FLOOR_RISE_DITS * config.ditSamples))
    private val warmUpSamples = (SQUELCH_SMOOTH_DITS * config.ditSamples).toInt().coerceAtLeast(1)
    private val hangSamples = (SQUELCH_HANG_DITS * config.ditSamples).toInt()
    private val openMarginDb = config.squelchOpenMarginDb

    private var smoothed = 0.0
    private var samplesSeen = 0
    private var floorKnown = false
    private var samplesSinceAbove = Int.MAX_VALUE
    private var chunkPeakDb = MIN_LEVEL_DB

    /** Whether the squelch is open, i.e. the decoder is treating the channel as carrying a signal. */
    var squelchOpen = config.squelchMode == CwSquelchMode.OFF
        private set

    /**
     * The tone channel's level in dB relative to a full-scale tone (0 dB): the
     * highest it reached during the last [process] call.
     */
    var levelDb = MIN_LEVEL_DB
        private set

    /**
     * The noise floor the squelch is tracking, on the same scale as [levelDb].
     * Tracked in every mode, so the operator can see it while choosing a manual level.
     */
    var noiseFloorDb = MIN_LEVEL_DB
        private set

    // --- timing / framing --------------------------------------------------
    private var ditEst = config.ditSamples
    private var runLen = 0
    private val symbol = StringBuilder()
    private var charFlushed = true
    private var spaceEmitted = true
    private var lastEmittedSpace = true

    /** Reset all demodulator state to its power-on condition. */
    fun reset() {
        angle = 0.0; iAcc = 0.0; qAcc = 0.0
        agcMax = 0.0; keyed = false
        smoothed = 0.0; samplesSeen = 0; floorKnown = false
        samplesSinceAbove = Int.MAX_VALUE
        chunkPeakDb = MIN_LEVEL_DB; levelDb = MIN_LEVEL_DB; noiseFloorDb = MIN_LEVEL_DB
        squelchOpen = config.squelchMode == CwSquelchMode.OFF
        ditEst = config.ditSamples
        runLen = 0
        symbol.setLength(0)
        charFlushed = true
        spaceEmitted = true
        lastEmittedSpace = true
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
        for (s in samples) {
            val nowKeyed = detect(s.toDouble())
            if (nowKeyed != keyed) {
                if (nowKeyed) onKeyDown() else onKeyUp()
                keyed = nowKeyed
                runLen = 0
            } else {
                runLen++
                if (!keyed) onGapTick(sb)
            }
        }
        if (samples.isNotEmpty()) levelDb = chunkPeakDb
        return sb.toString()
    }

    /** Advance the I/Q detector + AGC/Schmitt by one sample; returns the keyed state. */
    private fun detect(x: Double): Boolean {
        val c = cos(angle); val s = sin(angle)
        angle += toneInc; if (angle >= 2.0 * PI) angle -= 2.0 * PI

        // One-pole LPF: y += (1-a)*(x - y).
        iAcc += (1 - lpAlpha) * (x * c - iAcc)
        qAcc += (1 - lpAlpha) * (x * s - qAcc)
        val mag = iAcc * iAcc + qAcc * qAcc

        updateSquelch(mag)

        // Relative AGC: fast attack to the peak, slow decay, so thresholds track
        // the signal's own level rather than an absolute volume.
        if (mag > agcMax) agcMax = mag else agcMax *= AGC_DECAY

        if (!squelchOpen || agcMax < 1e-9) return false
        return if (keyed) mag > AGC_OFF * agcMax else mag > AGC_ON * agcMax
    }

    /** Advance the level, the noise floor and the squelch by one sample of tone energy. */
    private fun updateSquelch(mag: Double) {
        smoothed += smoothAlpha * (mag - smoothed)
        // A full-scale tone has I² + Q² = 1/4, so 4·mag puts it at 0 dB.
        val db = (10.0 * log10(4.0 * smoothed + 1e-30)).coerceAtLeast(MIN_LEVEL_DB)
        if (db > chunkPeakDb) chunkPeakDb = db

        if (!floorKnown) {
            // Let the smoother settle, then take what is there as the floor.
            if (++samplesSeen >= warmUpSamples) {
                noiseFloorDb = db
                floorKnown = true
            }
        } else {
            val alpha = if (db < noiseFloorDb) floorFallAlpha else floorRiseAlpha
            noiseFloorDb += alpha * (db - noiseFloorDb)
        }

        val above = when (config.squelchMode) {
            CwSquelchMode.OFF -> true
            CwSquelchMode.MANUAL -> db > config.squelchLevelDb
            CwSquelchMode.AUTO, CwSquelchMode.SEMI ->
                floorKnown && db - noiseFloorDb > (openMarginDb ?: CwConfig.AUTO_SQUELCH_MARGIN_DB)
        }
        if (above) {
            samplesSinceAbove = 0
        } else if (samplesSinceAbove < Int.MAX_VALUE) {
            samplesSinceAbove++
        }
        squelchOpen = samplesSinceAbove <= hangSamples
    }

    /** Rising edge: the preceding key-up run just ended. */
    private fun onKeyDown() {
        // Nothing to classify here — gaps are handled continuously in onGapTick
        // so the last character still flushes on trailing silence.
    }

    /** Falling edge: classify the key-down run just ended as a dit or a dah. */
    private fun onKeyUp() {
        val mark = runLen.toDouble()
        val isDah = mark >= 2.0 * ditEst
        symbol.append(if (isDah) '-' else '.')
        // Adapt the dit estimate toward the observed element length.
        val observedDit = if (isDah) mark / 3.0 else mark
        ditEst += DIT_ADAPT * (observedDit - ditEst)
        ditEst = ditEst.coerceIn(config.ditSamples * 0.2, config.ditSamples * 5.0)
        charFlushed = false
        spaceEmitted = false
    }

    /** While keyed-up: emit the character (then the word space) as the gap grows. */
    private fun onGapTick(sb: StringBuilder) {
        if (!charFlushed && symbol.isNotEmpty() && runLen >= CHAR_GAP * ditEst) {
            val ch = Morse.decode(symbol.toString())
            symbol.setLength(0)
            charFlushed = true
            if (ch != null) {
                sb.append(ch)
                onChar?.invoke(ch)
                lastEmittedSpace = false
            }
        }
        if (!spaceEmitted && charFlushed && runLen >= WORD_GAP * ditEst) {
            spaceEmitted = true
            if (!lastEmittedSpace) {
                sb.append(' ')
                onChar?.invoke(' ')
                lastEmittedSpace = true
            }
        }
    }

    companion object {
        /** The lowest level reported: below any real audio, and a floor for silence. */
        const val MIN_LEVEL_DB = -96.0

        /** The tone energy is smoothed over this many dits before the squelch looks at it. */
        private const val SQUELCH_SMOOTH_DITS = 0.25

        /** The noise floor drops into a gap within about this many dits... */
        private const val FLOOR_FALL_DITS = 0.5

        /** ...and climbs back over about this many, so a dah barely lifts it. */
        private const val FLOOR_RISE_DITS = 25.0

        /** The squelch stays open this long after the level last cleared the threshold: over a word gap (7 dits). */
        private const val SQUELCH_HANG_DITS = 10.0

        /** Per-sample decay of the AGC peak tracker (holds across a word gap). */
        private const val AGC_DECAY = 0.99993

        /** Schmitt thresholds as a fraction of the tracked peak (on > off → hysteresis). */
        private const val AGC_ON = 0.55
        private const val AGC_OFF = 0.35

        /** EMA rate at which [CwDecoder.ditEst] tracks the incoming speed. */
        private const val DIT_ADAPT = 0.15

        /** Key-up ≥ this many dits ends the character; ≥ [WORD_GAP] also ends the word. */
        private const val CHAR_GAP = 2.0
        private const val WORD_GAP = 5.0
    }
}
