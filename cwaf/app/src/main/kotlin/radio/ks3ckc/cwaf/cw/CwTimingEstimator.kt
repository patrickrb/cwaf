package radio.ks3ckc.cwaf.cw

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/**
 * Works out how long the sender's dit is from the marks and gaps heard so far.
 *
 * Morse has no clock: a mark is one dit long or three, a gap one, three or
 * seven, and the unit is whatever the sender's hand makes it. The estimator
 * keeps the last [WINDOW] marks and gaps and asks, for each speed from
 * [minDit] to [maxDit], how well those lengths fit that speed's dits, dahs
 * and gaps; the best fit is the dit. Because it weighs all of them at once it
 * does not matter what order they came in or what the speed was assumed to be
 * beforehand, so it locks on within a few elements of a station much faster or
 * slower than the last.
 *
 * Some text cannot say what speed it is: a run of Ts is a run of Es at a third
 * of the speed. A fit of one unit scores a little more than a fit of three,
 * because real text always has dits in it, and a speed far from the current
 * one has to fit clearly better ([SWITCH_MARGIN]) to replace it.
 *
 * Lengths are in whatever unit the caller uses, as long as it is the same
 * throughout (the decoder uses envelope samples).
 *
 * @param startDit the dit to assume before anything has been heard
 */
internal class CwTimingEstimator(
    private val startDit: Double,
    private val minDit: Double,
    private val maxDit: Double,
) {
    private val marks = DoubleArray(WINDOW)
    private val gaps = DoubleArray(WINDOW)
    private var markCount = 0
    private var markAt = 0
    private var gapCount = 0
    private var gapAt = 0

    /** The current estimate of one dit. */
    var dit = startDit.coerceIn(minDit, maxDit)
        private set

    /** Whether enough marks have been heard since [forget] for [dit] to be more than the assumption it started as. */
    val settled: Boolean get() = markCount >= SETTLED_MARKS

    /** A key-down of [length] just ended. */
    fun addMark(length: Double) {
        marks[markAt] = length
        markAt = (markAt + 1) % WINDOW
        if (markCount < WINDOW) markCount++
        estimate()
    }

    /** A key-up of [length] just ended. */
    fun addGap(length: Double) {
        gaps[gapAt] = length
        gapAt = (gapAt + 1) % WINDOW
        if (gapCount < WINDOW) gapCount++
    }

    /** Drop what has been heard but keep the estimate: the next station may send at another speed. */
    fun forget() {
        markCount = 0
        markAt = 0
        gapCount = 0
        gapAt = 0
    }

    fun reset() {
        forget()
        dit = startDit.coerceIn(minDit, maxDit)
    }

    private fun estimate() {
        if (markCount < 2) return // one mark fits any speed as a dit or a dah
        var best = dit
        var bestScore = -1.0
        var candidate = minDit
        while (candidate <= maxDit) {
            val score = fit(candidate)
            if (score > bestScore) {
                bestScore = score
                best = candidate
            }
            candidate *= GRID_RATIO
        }
        val farFromCurrent = abs(ln(best / dit)) > ln(SAME_SPEED_RATIO)
        val chosen = if (farFromCurrent && bestScore < SWITCH_MARGIN * fit(dit)) dit else best
        dit = refined(chosen)
    }

    /** How well the marks and gaps in the window fit a dit of [unit]. */
    private fun fit(unit: Double): Double {
        var score = 0.0
        for (i in 0 until markCount) {
            val ratio = marks[i] / unit
            score += maxOf(closeness(ratio), DAH_WEIGHT * closeness(ratio / 3.0))
        }
        for (i in 0 until gapCount) {
            val ratio = gaps[i] / unit
            score += if (ratio > LONG_GAP_DITS) {
                LONG_GAP_WEIGHT // a word gap or a pause: says little about the speed
            } else {
                maxOf(closeness(ratio), CHAR_GAP_WEIGHT * closeness(ratio / 3.0))
            }
        }
        return score
    }

    /** 1 when [ratio] is 1, falling away as it departs either way; [SPREAD] is the spread in log terms. */
    private fun closeness(ratio: Double): Double {
        val log = ln(ratio)
        return exp(-log * log / (2.0 * SPREAD * SPREAD))
    }

    /** [unit] moved to the centre of the dits, dahs and element gaps that agree with it. */
    private fun refined(unit: Double): Double {
        var sum = 0.0
        var count = 0
        for (i in 0 until markCount) {
            val asDit = marks[i] / if (marks[i] < DIT_DAH_BOUNDARY * unit) 1.0 else 3.0
            val log = ln(asDit / unit)
            if (abs(log) < ln(REFINE_REACH)) {
                sum += log
                count++
            }
        }
        for (i in 0 until gapCount) {
            if (gaps[i] >= DIT_DAH_BOUNDARY * unit) continue // only the gaps inside a character are a dit long
            val log = ln(gaps[i] / unit)
            if (abs(log) < ln(REFINE_REACH)) {
                sum += log
                count++
            }
        }
        if (count < 2) return unit
        return (unit * exp(sum / count)).coerceIn(minDit, maxDit)
    }

    companion object {
        /** How many marks, and how many gaps, the estimate is drawn from. */
        const val WINDOW = 24

        /** A mark at least this many dits long is a dah; a gap this long ends the character. */
        const val DIT_DAH_BOUNDARY = 1.73 // the geometric mean of 1 and 3

        private const val SETTLED_MARKS = 5
        private const val GRID_RATIO = 1.03
        private const val SPREAD = 0.25
        private const val DAH_WEIGHT = 0.9
        private const val CHAR_GAP_WEIGHT = 0.8
        private const val LONG_GAP_DITS = 5.0
        private const val LONG_GAP_WEIGHT = 0.5
        private const val SAME_SPEED_RATIO = 1.25
        private const val SWITCH_MARGIN = 1.2
        private const val REFINE_REACH = 1.6
    }
}
