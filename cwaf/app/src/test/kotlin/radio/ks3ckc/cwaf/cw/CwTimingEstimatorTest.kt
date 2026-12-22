package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.util.Random
import kotlin.math.exp

/**
 * The timing estimator on its own: fed the marks and gaps of real text, as the
 * decoder measures them, at speeds other than the one it was told to expect.
 * Lengths here are in milliseconds; 60 is a dit at 20 WPM.
 */
class CwTimingEstimatorTest {

    /** 60 WPM to 5 WPM. */
    private fun estimator(startDit: Double = 60.0) = CwTimingEstimator(startDit, minDit = 20.0, maxDit = 240.0)

    /**
     * Send [text] with a dit of [dit]: each mark, and before every mark but the
     * first the gap that led up to it — the order the decoder reports them in.
     * [jitter] is the spread of each length, as a fraction.
     */
    private fun CwTimingEstimator.hear(text: String, dit: Double, jitter: Double = 0.0, seed: Long = 1, limit: Int = Int.MAX_VALUE) {
        val random = Random(seed)
        fun length(dits: Double) = dits * dit * if (jitter > 0.0) exp(random.nextGaussian() * jitter) else 1.0
        var marks = 0
        var pendingGap = 0.0
        for (word in text.trim().split(' ')) {
            for (ch in word) {
                val pattern = Morse.encode(ch) ?: continue
                for (element in pattern) {
                    if (marks >= limit) return
                    if (pendingGap > 0.0) addGap(length(pendingGap))
                    addMark(length(if (element == '-') 3.0 else 1.0))
                    marks++
                    pendingGap = 1.0
                }
                pendingGap = 3.0
            }
            pendingGap = 7.0
        }
    }

    @Test
    fun itStartsAtTheSpeedItWasGiven() {
        val estimator = estimator(startDit = 80.0)
        assertThat(estimator.dit).isEqualTo(80.0)
        assertThat(estimator.settled).isFalse()
    }

    @Test
    fun atTheExpectedSpeed_itStaysThere() {
        val estimator = estimator()
        estimator.hear("CQ CQ DE K1ABC K", dit = 60.0)
        assertThat(estimator.dit).isWithin(1.0).of(60.0)
        assertThat(estimator.settled).isTrue()
    }

    @Test
    fun itFindsASenderFarFromTheExpectedSpeed_withinACharacterOrTwo() {
        // Told 20 WPM; the sender is at 35, 10 and 6. "CQ" is eight marks.
        for (dit in doubleArrayOf(34.0, 120.0, 200.0)) {
            val estimator = estimator(startDit = 60.0)
            estimator.hear("CQ", dit)
            assertWithMessage("dit $dit after CQ").that(estimator.dit / dit).isWithin(0.08).of(1.0)
        }
    }

    @Test
    fun twoMarksAndTheGapBetween_areEnoughToTellFastFromSlow() {
        // "M" at 35 WPM: two dahs of 103 ms, 34 ms apart. Taken alone the dahs
        // could be dits at a third of the speed; the gap between them cannot.
        val estimator = estimator(startDit = 60.0)
        estimator.hear("M", dit = 34.0)
        assertThat(estimator.dit).isWithin(4.0).of(34.0)
    }

    @Test
    fun textWithNoDitsInIt_isNotTakenForSlowDits() {
        // T, M, O and 0 are all dahs. The gaps inside M, O and 0 are one dit
        // long, which no three-times-slower reading can explain.
        val estimator = estimator()
        estimator.hear("TOM 0 TO MOTTO", dit = 60.0)
        assertThat(estimator.dit).isWithin(4.0).of(60.0)
    }

    @Test
    fun whatCannotBeTold_isLeftAsItWas() {
        // A run of Ts is a run of Es at a third of the speed, gaps and all.
        val estimator = estimator()
        estimator.hear("TTTT", dit = 60.0)
        assertThat(estimator.dit).isWithin(4.0).of(60.0)
    }

    @Test
    fun aHandSentFist_isAveragedOut() {
        for (seed in 1L..5L) {
            val estimator = estimator(startDit = 75.0)
            estimator.hear("CQ CQ DE K1ABC K1ABC PSE K", dit = 50.0, jitter = 0.15, seed = seed)
            assertWithMessage("seed $seed").that(estimator.dit / 50.0).isWithin(0.1).of(1.0)
        }
    }

    @Test
    fun strayShortMarks_doNotMoveIt() {
        // Bursts of noise that got past the debounce: a third of a dit long.
        val estimator = estimator()
        estimator.hear("CQ CQ DE", dit = 60.0)
        repeat(4) {
            estimator.addGap(200.0)
            estimator.addMark(20.0)
        }
        estimator.hear("K1ABC", dit = 60.0)
        assertThat(estimator.dit).isWithin(4.0).of(60.0)
    }

    @Test
    fun itStaysInsideItsLimits() {
        val fast = estimator()
        repeat(30) {
            fast.addGap(5.0)
            fast.addMark(5.0)
        }
        assertThat(fast.dit).isAtLeast(20.0)

        val slow = estimator()
        repeat(30) {
            slow.addGap(900.0)
            slow.addMark(900.0)
        }
        assertThat(slow.dit).isAtMost(240.0)
    }

    @Test
    fun itIsSettled_afterFiveMarks() {
        val estimator = estimator()
        estimator.hear("CQ", dit = 60.0, limit = 4)
        assertThat(estimator.settled).isFalse()
        estimator.addGap(60.0)
        estimator.addMark(60.0)
        assertThat(estimator.settled).isTrue()
    }

    @Test
    fun forget_keepsTheSpeed_butNotTheEvidence() {
        val estimator = estimator()
        estimator.hear("CQ CQ DE K1ABC", dit = 40.0)
        val heard = estimator.dit
        assertThat(heard).isWithin(3.0).of(40.0)

        estimator.forget()

        assertThat(estimator.dit).isEqualTo(heard)
        assertThat(estimator.settled).isFalse()
        // With the old station forgotten, a new one at another speed is found at once.
        estimator.hear("CQ", dit = 90.0)
        assertThat(estimator.dit / 90.0).isWithin(0.08).of(1.0)
    }

    @Test
    fun reset_goesBackToTheStart() {
        val estimator = estimator(startDit = 60.0)
        estimator.hear("CQ CQ DE K1ABC", dit = 40.0)

        estimator.reset()

        assertThat(estimator.dit).isEqualTo(60.0)
        assertThat(estimator.settled).isFalse()
    }
}
