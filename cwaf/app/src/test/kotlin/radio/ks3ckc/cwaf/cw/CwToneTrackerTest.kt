package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * The tone tracker on its own: fed baseband samples the way the decoder feeds
 * it — blocks of 64 at 1000 samples a second, each overlapping the last by half.
 * Pure DSP, no Android types.
 */
class CwToneTrackerTest {

    private val rate = 1000.0
    private val block = 64
    private val hop = 32
    private val range = 100.0

    /** Noise of this size in each of I and Q: 2·sigma² in a baseband sample. */
    private val sigma = 0.01
    private val noisePower = 2.0 * sigma * sigma

    private fun tracker() = CwToneTracker(rate, block, range, rate / hop, freshSeconds = 0.25)

    /** A stretch of baseband: built up from tones and noise, then fed to a tracker. */
    private inner class Baseband(seconds: Double, seed: Long = 1, noise: Double = sigma) {
        val re = DoubleArray((seconds * rate).toInt())
        val im = DoubleArray(re.size)

        init {
            val random = Random(seed)
            for (i in re.indices) {
                re[i] = random.nextGaussian() * noise
                im[i] = random.nextGaussian() * noise
            }
        }

        /**
         * A tone [offsetHz] from nominal, [snrDb] over the noise in one sample,
         * on while [keyed] says so. Its edges take [riseMs] to rise and fall, as
         * a transmitter's do; 0 is hard keying, which clicks.
         */
        fun tone(
            offsetHz: Double,
            snrDb: Double,
            driftHzPerSecond: Double = 0.0,
            riseMs: Int = 0,
            keyed: (seconds: Double) -> Boolean = { true },
        ): Baseband {
            val amplitude = Math.sqrt(noisePower * Math.pow(10.0, snrDb / 10.0))
            // A raised-cosine edge is the keying averaged through a Hann window.
            val shape = DoubleArray(riseMs + 1) { if (riseMs == 0) 1.0 else 0.5 - 0.5 * cos(2.0 * PI * (it + 0.5) / (riseMs + 1)) }
            val shapeSum = shape.sum()
            var phase = 0.0
            for (i in re.indices) {
                phase += 2.0 * PI * (offsetHz + driftHzPerSecond * i / rate) / rate
                var envelope = 0.0
                for (k in shape.indices) if (keyed((i + k - riseMs / 2) / rate)) envelope += shape[k]
                envelope /= shapeSum
                re[i] += amplitude * envelope * cos(phase)
                im[i] += amplitude * envelope * sin(phase)
            }
            return this
        }

        /** Feed samples [from] until [to] (seconds), calling [each] after every block. */
        fun feed(tracker: CwToneTracker, from: Double = 0.0, to: Double = re.size / rate, each: (seconds: Double) -> Unit = {}) {
            val blockRe = DoubleArray(block)
            val blockIm = DoubleArray(block)
            var end = (from * rate).toInt() + block
            val last = minOf((to * rate).toInt(), re.size)
            while (end <= last) {
                System.arraycopy(re, end - block, blockRe, 0, block)
                System.arraycopy(im, end - block, blockIm, 0, block)
                tracker.update(blockRe, blockIm)
                each(end / rate)
                end += hop
            }
        }
    }

    /** Dits at 20 WPM: 60 ms on, 60 ms off. */
    private val dits: (Double) -> Boolean = { t -> (t * 1000).toInt() / 60 % 2 == 0 }

    /** [text] at 20 WPM, over and over: whether the key is down at a time. */
    private fun sending(text: String): (Double) -> Boolean {
        val down = ArrayList<Boolean>()
        for (word in text.split(' ')) {
            for (ch in word) {
                for (element in Morse.encode(ch).orEmpty()) {
                    repeat(if (element == '-') 3 else 1) { down += true }
                    down += false
                }
                repeat(2) { down += false }
            }
            repeat(4) { down += false }
        }
        return { t -> t >= 0.0 && down[((t * 1000).toInt() / 60) % down.size] }
    }

    private fun decibels(ratio: Double) = 10.0 * log10(ratio)

    // ---- finding and following ----

    @Test
    fun itFindsAStation_whereverInTheWindowItIs() {
        for (offset in doubleArrayOf(-95.0, -33.3, 0.0, 47.0, 80.0)) {
            val tracker = tracker()
            Baseband(2.0).tone(offset, snrDb = 20.0, keyed = dits).feed(tracker)
            assertWithMessage("offset $offset: locked").that(tracker.locked).isTrue()
            assertWithMessage("offset $offset").that(tracker.offsetHz).isWithin(2.0).of(offset)
        }
    }

    @Test
    fun itIsOnTheStation_withinATenthOfASecond() {
        // The decoder runs 96 ms behind the tracker: by then the tracker has to
        // know where the station is, or the first dit of an over is lost.
        val tracker = tracker()
        val start = 1.0
        var offsetSoonAfter = Double.NaN
        Baseband(2.0).tone(60.0, snrDb = 25.0, keyed = { it >= start }).feed(tracker) { t ->
            if (offsetSoonAfter.isNaN() && t >= start + 0.096) offsetSoonAfter = tracker.offsetHz
        }
        assertThat(offsetSoonAfter).isWithin(4.0).of(60.0)
    }

    @Test
    fun itFollowsAStationThatDrifts() {
        val tracker = tracker()
        Baseband(20.0).tone(-20.0, snrDb = 20.0, driftHzPerSecond = 2.0, keyed = dits).feed(tracker)
        // 2 Hz/s for 20 s: from −20 Hz to +20 Hz.
        assertThat(tracker.offsetHz).isWithin(3.0).of(20.0)
        assertThat(tracker.lockCount).isEqualTo(1)
    }

    @Test
    fun withNothingThere_itReportsNoOffset() {
        val tracker = tracker()
        assertThat(tracker.locked).isFalse()
        assertThat(tracker.offsetHz).isEqualTo(0.0)
        assertThat(tracker.fresh).isFalse()
    }

    // ---- what is not a station ----

    @Test
    fun noiseAlone_isNeverTakenForAStation() {
        val tracker = tracker()
        var fresh = 0
        Baseband(120.0, seed = 5).feed(tracker) { if (tracker.fresh) fresh++ }
        assertThat(fresh).isEqualTo(0)
    }

    @Test
    fun aStationOutsideTheWindow_isNotFollowed_howeverStrong() {
        // Its skirt and the clicks of its keying reach well into the window,
        // but they only slope towards it: they have no peak of their own.
        for (offset in doubleArrayOf(135.0, 180.0, -250.0)) {
            val tracker = tracker()
            var fresh = 0
            Baseband(10.0, seed = 9).tone(offset, snrDb = 45.0, keyed = dits).feed(tracker) { if (tracker.fresh) fresh++ }
            assertWithMessage("neighbour at $offset Hz").that(fresh).isEqualTo(0)
        }
    }

    @Test
    fun aSingleBurst_isForgottenInHalfASecond() {
        // One block's worth of tone, then nothing: a lock nothing confirms.
        val tracker = tracker()
        val audio = Baseband(3.0).tone(40.0, snrDb = 25.0, keyed = { it in 1.0..1.04 })
        audio.feed(tracker, to = 1.1)
        assertThat(tracker.locked).isTrue()
        assertThat(tracker.fresh).isFalse()
        audio.feed(tracker, from = 1.1, to = 1.9)
        assertThat(tracker.locked).isFalse()
        assertThat(tracker.offsetHz).isEqualTo(0.0)
    }

    // ---- holding on ----

    @Test
    fun aConfirmedStation_isHeldThroughAPause_thenLetGo() {
        val tracker = tracker()
        val audio = Baseband(10.0).tone(-45.0, snrDb = 20.0, keyed = { it < 2.0 && dits(it) })
        audio.feed(tracker, to = 2.0)
        assertThat(tracker.fresh).isTrue()

        // Three seconds of silence: still held, but no longer "there now".
        audio.feed(tracker, from = 2.0, to = 5.0)
        assertThat(tracker.locked).isTrue()
        assertThat(tracker.offsetHz).isWithin(2.0).of(-45.0)
        assertThat(tracker.fresh).isFalse()

        // Past five seconds: let go.
        audio.feed(tracker, from = 5.0, to = 8.0)
        assertThat(tracker.locked).isFalse()
    }

    @Test
    fun itMovesToAClearlyStrongerStation_butNotToAnEqualOne() {
        val first = Baseband(8.0).tone(-50.0, snrDb = 15.0, keyed = dits)

        val equal = tracker()
        Baseband(8.0).tone(-50.0, snrDb = 15.0, keyed = dits).tone(40.0, snrDb = 15.0, keyed = { it >= 3.0 && dits(it + 0.03) }).feed(equal)
        assertThat(equal.offsetHz).isWithin(3.0).of(-50.0)
        assertThat(equal.lockCount).isEqualTo(1)

        val stronger = tracker()
        first.tone(40.0, snrDb = 30.0, keyed = { it >= 3.0 && dits(it + 0.03) }).feed(stronger)
        assertThat(stronger.offsetHz).isWithin(3.0).of(40.0)
        assertThat(stronger.lockCount).isEqualTo(2)
    }

    // ---- the noise reading ----

    @Test
    fun theNoiseReading_isTheNoise() {
        for (noise in doubleArrayOf(0.001, 0.01, 0.2)) {
            val tracker = tracker()
            Baseband(10.0, seed = 3, noise = noise).feed(tracker)
            assertWithMessage("noise $noise").that(decibels(tracker.noisePower / (2.0 * noise * noise))).isWithin(2.0).of(0.0)
        }
    }

    @Test
    fun aKeyingStation_barelyMovesTheNoiseReading() {
        // 40 dB over the noise, and every keying edge throws energy across the
        // whole window; the reading must still be the noise between.
        val tracker = tracker()
        val keying = sending("CQ DE K1ABC")
        var highest = Double.NEGATIVE_INFINITY
        var lowest = Double.POSITIVE_INFINITY
        Baseband(20.0, seed = 4).tone(10.0, snrDb = 40.0, riseMs = 5, keyed = { it >= 2.0 && keying(it - 2.0) }).feed(tracker) { t ->
            if (t > 3.0) {
                highest = maxOf(highest, decibels(tracker.noisePower / noisePower))
                lowest = minOf(lowest, decibels(tracker.noisePower / noisePower))
            }
        }
        assertWithMessage("highest reading over the noise, dB").that(highest).isLessThan(6.0)
        assertWithMessage("lowest reading over the noise, dB").that(lowest).isGreaterThan(-4.0)
    }

    @Test
    fun evenHardKeying_withNoPauseInIt_barelyMovesTheNoiseReading() {
        // The worst case: unshaped edges, and never a block without one.
        val tracker = tracker()
        var highest = Double.NEGATIVE_INFINITY
        Baseband(20.0, seed = 4).tone(10.0, snrDb = 40.0, keyed = { it >= 2.0 && dits(it) }).feed(tracker) { t ->
            if (t > 3.0) highest = maxOf(highest, decibels(tracker.noisePower / noisePower))
        }
        assertWithMessage("highest reading over the noise, dB").that(highest).isLessThan(6.0)
    }

    @Test
    fun aNeighboursSplatter_raisesTheReading_andItComesBackWhenTheyStop() {
        // The clicks of a strong station just outside the window are
        // interference on this frequency, and the reading is right to rise with
        // them. It must not stay up afterwards and hold the squelch shut.
        val tracker = tracker()
        val audio = Baseband(8.0, seed = 4).tone(180.0, snrDb = 45.0, keyed = { it in 1.0..5.0 && dits(it) })
        audio.feed(tracker, to = 5.0)
        assertThat(decibels(tracker.noisePower / noisePower)).isGreaterThan(6.0)
        audio.feed(tracker, from = 5.0, to = 6.5)
        assertThat(decibels(tracker.noisePower / noisePower)).isWithin(3.0).of(0.0)
    }

    @Test
    fun whenTheNoiseItselfRises_theReadingFollowsQuickly() {
        // A receiver's AGC letting go after a strong station stops: no signal,
        // just more noise. Ten times the amplitude is 20 dB.
        val tracker = tracker()
        val quiet = Baseband(3.0, seed = 6)
        val loud = Baseband(1.0, seed = 7, noise = 10 * sigma)
        quiet.feed(tracker)
        loud.feed(tracker, to = 0.5)
        assertThat(decibels(tracker.noisePower / noisePower)).isWithin(3.0).of(20.0)
    }

    @Test
    fun digitalSilence_tellsItNothing() {
        val tracker = tracker()
        val silence = Baseband(1.0, noise = 0.0)
        silence.feed(tracker)
        assertThat(tracker.noisePower).isEqualTo(0.0)

        Baseband(3.0, seed = 8).feed(tracker)
        silence.feed(tracker, to = 0.1) // each reading is taken a block late: this brings in the last of the noise
        val heard = tracker.noisePower
        assertThat(decibels(heard / noisePower)).isWithin(2.0).of(0.0)

        // Silence again — a gap in the audio — leaves the reading where it was.
        silence.feed(tracker)
        assertThat(tracker.noisePower).isEqualTo(heard)
    }

    // ---- reset ----

    @Test
    fun reset_forgetsTheStationAndTheNoise() {
        val tracker = tracker()
        Baseband(2.0).tone(30.0, snrDb = 20.0, keyed = dits).feed(tracker)
        assertThat(tracker.locked).isTrue()

        tracker.reset()

        assertThat(tracker.locked).isFalse()
        assertThat(tracker.offsetHz).isEqualTo(0.0)
        assertThat(tracker.lockCount).isEqualTo(0)
        assertThat(tracker.noisePower).isEqualTo(0.0)
    }
}
