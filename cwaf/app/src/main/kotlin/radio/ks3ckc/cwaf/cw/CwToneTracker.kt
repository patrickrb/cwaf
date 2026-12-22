package radio.ks3ckc.cwaf.cw

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Finds the station's tone near the one the operator set, follows it, and
 * measures the noise around it.
 *
 * The decoder's filter is only a few tens of hertz wide — that is where its
 * sensitivity comes from — and nobody tunes a radio that closely by ear. So the
 * tracker looks [rangeHz] either side of the nominal tone, one block of
 * baseband audio at a time, and reports where the signal actually is as an
 * offset from nominal ([offsetHz]).
 *
 * It takes each block's spectrum and calls a peak a signal when it stands well
 * clear of the block's median bin ([STRONG_RATIO]), which noise alone rarely
 * does, and above the bins a little way off on either side, which the skirt of
 * a station outside the window never does. With no signal in hand it goes to
 * the strongest such peak. A lock made on one block is provisional: unless the
 * signal shows again it is dropped within [PROVISIONAL_SECONDS], and meanwhile
 * it gives way to any stronger peak. Once confirmed ([CONFIRM_SIGHTINGS]), the
 * lock is kept through the gaps between words and overs ([HOLD_SECONDS]),
 * nudged as the station drifts, and moved to another station inside the window
 * only when that one has been clearly stronger ([SWITCH_RATIO]) for several
 * blocks running.
 *
 * The same spectrum gives the noise: most bins hold nothing but noise even
 * while a station is keying, so a low quantile of them is a noise reading.
 * [noisePower] follows it, with one exception. A block that catches a keying
 * edge has the station's own sidebands in every bin, so on or next to a block
 * with a signal in it, a reading that rises is ignored if those sidebands
 * could account for it ([SIDEBAND_RATIO]), and otherwise followed only slowly.
 * Each reading is therefore taken one block late, when the block after it has
 * been seen: the decoder runs further behind than that anyway.
 *
 * @param rate        baseband samples per second
 * @param blockLength samples in each block handed to [update]
 * @param rangeHz     how far either side of nominal a signal is followed
 * @param blocksPerSecond how often [update] is called (blocks may overlap)
 * @param freshSeconds how long after the signal last showed it still counts as there ([fresh])
 */
internal class CwToneTracker(
    private val rate: Double,
    private val blockLength: Int,
    private val rangeHz: Double,
    blocksPerSecond: Double,
    freshSeconds: Double,
) {
    /** Spacing of the analysis bins: half the block's own resolution, so a peak between two bins is not missed. */
    private val stepHz = rate / (2.0 * blockLength)

    // The bins reach a little beyond the range each side, so that a signal at
    // the edge of the range can still be told from the skirt of one outside it.
    private val half = ceil(rangeHz / stepHz).toInt() + SHOULDER_BINS
    private val bins = 2 * half + 1

    // Each table row is one bin's oscillator, already shaped by a Hann window,
    // which keeps a strong signal from leaking across the whole window.
    private val window = DoubleArray(blockLength) { k -> 0.5 - 0.5 * cos(2.0 * PI * (k + 0.5) / blockLength) }
    private val windowEnergy = window.sumOf { it * it }
    private val cosTable = Array(bins) { b -> DoubleArray(blockLength) { k -> window[k] * cos(2.0 * PI * (b - half) * stepHz * k / rate) } }
    private val sinTable = Array(bins) { b -> DoubleArray(blockLength) { k -> window[k] * sin(2.0 * PI * (b - half) * stepHz * k / rate) } }

    private val power = DoubleArray(bins)
    private val held = DoubleArray(bins)
    private val sorted = DoubleArray(bins)

    private val holdBlocks = (HOLD_SECONDS * blocksPerSecond).roundToInt().coerceAtLeast(1)
    private val provisionalBlocks = (PROVISIONAL_SECONDS * blocksPerSecond).roundToInt().coerceAtLeast(1)
    private val freshBlocks = (freshSeconds * blocksPerSecond).roundToInt().coerceAtLeast(1)
    private val noiseRise = 1.0 - exp(-1.0 / (NOISE_RISE_SECONDS * blocksPerSecond))
    private val jumpBlocks = (NOISE_JUMP_SECONDS * blocksPerSecond).roundToInt().coerceAtLeast(1)

    private var sightings = 0
    private var blocksSinceSignal = 0
    private var switchVotes = 0
    private var lockPower = 0.0
    private var noiseLog = Double.NaN
    private var blocksFarAbove = 0

    // The last block's noise reading, waiting for this block to say what followed it.
    private var pendingNoise = 0.0
    private var pendingQuiet = false
    private var quietBefore = false

    /** Where the tracked signal is, in Hz above (+) or below (−) the nominal tone. Zero when not [locked]. */
    var offsetHz = 0.0
        private set

    /** Whether the tracker has a signal it is following (or was, within [HOLD_SECONDS]). */
    var locked = false
        private set

    /**
     * Whether a confirmed signal is there now: it has shown, with a peak of its
     * own, within the last moments. A lock alone says less — it is held for
     * seconds after the station stops.
     */
    val fresh: Boolean get() = locked && sightings >= CONFIRM_SIGHTINGS && blocksSinceSignal <= freshBlocks

    /** Counts the locks made: it changes whenever the tracker takes up a new signal. */
    var lockCount = 0
        private set

    /**
     * The noise in one baseband sample (the mean of I² + Q²), or 0 before any
     * has been heard. Multiply by a filter's noise gain for the noise it passes.
     */
    val noisePower: Double get() = if (noiseLog.isNaN()) 0.0 else exp(noiseLog)

    fun reset() {
        offsetHz = 0.0
        locked = false
        lockCount = 0
        sightings = 0
        blocksSinceSignal = 0
        switchVotes = 0
        lockPower = 0.0
        noiseLog = Double.NaN
        blocksFarAbove = 0
        pendingNoise = 0.0
        pendingQuiet = false
        quietBefore = false
        held.fill(0.0)
    }

    /** Take one block of baseband samples ([re], [im]; [blockLength] of each) and update the estimates. */
    fun update(re: DoubleArray, im: DoubleArray) {
        var heldPeak = 0.0
        for (b in 0 until bins) {
            val c = cosTable[b]
            val s = sinTable[b]
            var sumRe = 0.0
            var sumIm = 0.0
            for (k in 0 until blockLength) {
                sumRe += re[k] * c[k] + im[k] * s[k]
                sumIm += im[k] * c[k] - re[k] * s[k]
            }
            power[b] = sumRe * sumRe + sumIm * sumIm
            held[b] = maxOf(power[b], held[b] * HELD_DECAY)
            if (held[b] > heldPeak) heldPeak = held[b]
        }
        System.arraycopy(power, 0, sorted, 0, bins)
        sorted.sort()
        val signalLevel = STRONG_RATIO * sorted[bins / 2]

        // A block is clear of any station only if no peak shows in it or in
        // the blocks either side: the block before a mark catches the mark's
        // first milliseconds as a burst across every bin, with no peak of its
        // own to give it away.
        val quiet = sorted[bins - 1] <= signalLevel
        updateNoise(
            blockNoise = pendingNoise,
            flat = quietBefore && pendingQuiet && quiet,
            sidebands = SIDEBAND_RATIO * heldPeak / windowEnergy,
        )
        quietBefore = pendingQuiet
        pendingQuiet = quiet
        pendingNoise = sorted[bins / 4] / LOWER_QUARTILE_OF_MEAN / windowEnergy
        if (signalLevel <= 0.0) return // digital silence: nothing to follow

        if (locked) follow(signalLevel)
        if (!locked) {
            val peak = strongest(power, SHOULDER_BINS, bins - 1 - SHOULDER_BINS)
            if (isSignal(peak, signalLevel)) lockTo(peak)
        }
    }

    /**
     * Take one block's noise reading. [flat] says neither the block nor its
     * neighbours had a signal in them; [sidebands] is the most that the keying
     * of the strongest station lately in the window could have added to it.
     */
    private fun updateNoise(blockNoise: Double, flat: Boolean, sidebands: Double) {
        // Digital silence (a gap in the audio, or the end of it) says nothing
        // about the noise: keep the last reading.
        if (blockNoise <= 0.0) return
        val log = ln(blockNoise)
        if (noiseLog.isNaN()) {
            noiseLog = log
            return
        }
        val step = log - noiseLog
        if (!flat && step > 0.0 && blockNoise <= sidebands) {
            // A keying edge puts the station's own sidebands in every bin. A
            // reading that rises by no more than they could account for is no
            // news about the noise. (Under a weak station they account for
            // nothing, and every reading counts.)
            blocksFarAbove = 0
            return
        }
        if (flat || step < NOISE_SCATTER_LOG) {
            // An ordinary reading: within the scatter of the last, or from a
            // block with no signal in it. Average it in — but never fall far at
            // once: a block that is half silence reads much lower than the
            // noise in the audio still being decoded.
            noiseLog += maxOf(NOISE_TRACK * step, -NOISE_MAX_FALL_LOG)
            blocksFarAbove = 0
            return
        }
        // A high reading from a block with a signal in it, and more than that
        // signal's sidebands: noise or interference. Give it little weight
        // unless it stays far above the estimate for a while.
        noiseLog += noiseRise * step
        if (step > NOISE_JUMP_LOG) {
            if (++blocksFarAbove >= jumpBlocks) {
                noiseLog = log
                blocksFarAbove = 0
            }
        } else {
            blocksFarAbove = 0
        }
    }

    /**
     * A peak is a signal when it clears the noise, lies in the range, and
     * stands above the bins a little way off on both sides. The skirt of a
     * station outside the window, and the clicks of its keying, clear the
     * noise too, but they only slope: they have no peak of their own.
     */
    private fun isSignal(bin: Int, signalLevel: Double): Boolean =
        bin in SHOULDER_BINS until bins - SHOULDER_BINS &&
            power[bin] > signalLevel &&
            power[bin] >= power[bin - 1] && power[bin] >= power[bin + 1] &&
            abs(frequencyAt(bin)) <= rangeHz &&
            power[bin] > PEAK_RATIO * maxOf(power[bin - SHOULDER_BINS], power[bin + SHOULDER_BINS])

    private fun follow(signalLevel: Double) {
        val lockBin = ((offsetHz / stepHz).roundToInt() + half).coerceIn(0, bins - 1)
        val near = strongest(power, lockBin - NEAR_BINS, lockBin + NEAR_BINS)
        val seen = isSignal(near, signalLevel)
        lockPower *= HELD_DECAY
        if (seen) {
            blocksSinceSignal = 0
            if (sightings < CONFIRM_SIGHTINGS) sightings++
            val measured = frequencyAt(near)
            if (power[near] > lockPower) {
                // The best look at the signal yet (the first block of an over
                // catches only the start of a mark): take its word outright.
                lockPower = power[near]
                offsetHz = measured.coerceIn(-rangeHz, rangeHz)
            } else {
                offsetHz = (offsetHz + TRACK_RATE * (measured - offsetHz)).coerceIn(-rangeHz, rangeHz)
            }
        } else {
            blocksSinceSignal++
        }
        val confirmed = sightings >= CONFIRM_SIGHTINGS
        if (blocksSinceSignal > (if (confirmed) holdBlocks else provisionalBlocks)) {
            unlock()
            return
        }

        // Is there another station in the window?
        var rival = -1
        for (b in SHOULDER_BINS until bins - SHOULDER_BINS) {
            if (abs(b - lockBin) <= RIVAL_CLEARANCE_BINS) continue
            if (rival < 0 || power[b] > power[rival]) rival = b
        }
        if (rival < 0 || !isSignal(rival, signalLevel)) {
            if (seen) switchVotes = 0
            return
        }
        val own = held[strongest(held, lockBin - NEAR_BINS, lockBin + NEAR_BINS)]
        if (!confirmed) {
            // A lock nothing has confirmed gives way at once to anything stronger.
            if (!seen && power[rival] > own) lockTo(rival)
            return
        }
        if (held[rival] > SWITCH_RATIO * own) {
            if (++switchVotes >= SWITCH_VOTES) lockTo(rival)
        } else if (seen) {
            switchVotes = 0
        }
    }

    private fun lockTo(bin: Int) {
        offsetHz = frequencyAt(bin).coerceIn(-rangeHz, rangeHz)
        lockPower = power[bin]
        locked = true
        lockCount++
        sightings = 1
        blocksSinceSignal = 0
        switchVotes = 0
    }

    private fun unlock() {
        locked = false
        offsetHz = 0.0
        sightings = 0
        blocksSinceSignal = 0
        switchVotes = 0
    }

    private fun strongest(values: DoubleArray, from: Int, to: Int): Int {
        var best = from.coerceIn(0, bins - 1)
        for (b in best..to.coerceIn(0, bins - 1)) if (values[b] > values[best]) best = b
        return best
    }

    /** The frequency of the peak at [bin], placed between bins by fitting a parabola to it and its neighbours. */
    private fun frequencyAt(bin: Int): Double {
        var shift = 0.0
        if (bin in 1 until bins - 1 && power[bin - 1] > 0.0 && power[bin + 1] > 0.0) {
            val left = ln(power[bin - 1])
            val centre = ln(power[bin])
            val right = ln(power[bin + 1])
            val curve = left - 2.0 * centre + right
            if (curve < 0.0) shift = (0.5 * (left - right) / curve).coerceIn(-0.5, 0.5)
        }
        return (bin - half + shift) * stepHz
    }

    companion object {
        /** A peak this many times the block's median bin is a signal: about 10 dB over the noise. */
        private const val STRONG_RATIO = 16.0

        /** A peak must be this many times (6 dB) the bins [SHOULDER_BINS] either side of it: well clear of its own skirts. */
        private const val PEAK_RATIO = 4.0
        private const val SHOULDER_BINS = 6

        /** Noise bins are exponentially distributed, so their lower quartile is this fraction of their mean. */
        private const val LOWER_QUARTILE_OF_MEAN = 0.2877

        /** A confirmed lock outlives the signal by this long, to span the pauses of one contact. */
        private const val HOLD_SECONDS = 5.0

        /** A lock is confirmed once the signal has shown in this many blocks ... */
        private const val CONFIRM_SIGHTINGS = 3

        /** ... and until then it is dropped this long after the signal was last seen. */
        private const val PROVISIONAL_SECONDS = 0.5

        /** Per-block decay of the remembered peak in each bin. */
        private const val HELD_DECAY = 0.9

        /** A rival must be this many times stronger (6 dB) ... */
        private const val SWITCH_RATIO = 4.0

        /** ... on this many blocks before the tracker moves to it. */
        private const val SWITCH_VOTES = 6

        /** How much of each block's measured error the estimate takes up. */
        private const val TRACK_RATE = 0.3

        /** Bins either side of the lock that still count as the locked station. */
        private const val NEAR_BINS = 3

        /** Bins either side of the lock that cannot be a rival: the locked station's own skirts. */
        private const val RIVAL_CLEARANCE_BINS = 6

        /** The noise estimate takes up this much of each ordinary reading, falling at most [NOISE_MAX_FALL_LOG] (1.5 dB) a block. */
        private const val NOISE_TRACK = 0.25
        private const val NOISE_MAX_FALL_LOG = 0.345

        /**
         * With a signal in the block, a rising reading under this fraction
         * (−20 dB) of the strongest bin lately seen is ignored: a hard keying
         * edge in the middle of a block reads about −23 dB, a shaped one less.
         */
        private const val SIDEBAND_RATIO = 0.01

        /** Readings scatter about this much (3 dB) block to block; one further above than that, with a signal present, is suspect ... */
        private const val NOISE_SCATTER_LOG = 0.69

        /** ... and is followed only this slowly. */
        private const val NOISE_RISE_SECONDS = 1.5

        /** A reading this far over the estimate (20 dB) for [NOISE_JUMP_SECONDS] replaces it. */
        private const val NOISE_JUMP_LOG = 4.605
        private const val NOISE_JUMP_SECONDS = 0.6
    }
}
