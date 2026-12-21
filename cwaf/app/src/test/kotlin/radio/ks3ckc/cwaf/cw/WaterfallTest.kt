package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin

/**
 * The waterfall's numbers: [SimpleFft.powerDb] measures, [WaterfallScaler]
 * decides what is dark and what is bright. Pure math, no Robolectric runner.
 *
 * The tester's report was a waterfall "way too saturated": every frame used to
 * be stretched to its own loudest bin, so plain noise filled the whole
 * brightness range. These tests hold the replacement to the opposite: noise is
 * dark at any level, with or without a narrow rig filter, and a signal is not.
 */
class WaterfallTest {

    private val fft = SimpleFft(SIZE)

    private fun sine(hz: Double, amplitude: Double, n: Int = SIZE): FloatArray =
        FloatArray(n) { (amplitude * sin(2.0 * PI * hz * it / RATE)).toFloat() }

    /**
     * One frame of noise as [SimpleFft.powerDb] reports it: each bin's power
     * scattered around [meanDb] the way a noise bin's is (exponentially).
     */
    private fun noiseFrame(meanDb: Float, random: Random, bins: Int = BINS): FloatArray =
        FloatArray(bins) { meanDb + (10.0 * log10(-ln(1.0 - random.nextDouble()))).toFloat() }

    private fun FloatArray.shareAbove(level: Float): Float = count { it > level }.toFloat() / size

    // ---- SimpleFft.powerDb ----

    @Test
    fun aFullScaleToneOnABin_reads0dB_andOneATenthAsStrong_minus20() {
        val full = fft.powerDb(sine(BIN_64_HZ, 1.0), RATE, MAX_HZ)
        assertThat(full[64]).isWithin(0.1f).of(0f)
        assertThat(full.indices.maxByOrNull { full[it] }).isEqualTo(64)

        assertThat(fft.powerDb(sine(BIN_64_HZ, 0.1), RATE, MAX_HZ)[64]).isWithin(0.1f).of(-20f)
    }

    @Test
    fun aTone_isNarrow_farBinsAreFarDown() {
        val spectrum = fft.powerDb(sine(BIN_64_HZ, 1.0), RATE, MAX_HZ)
        assertThat(spectrum[64 + 10]).isLessThan(-60f)
        assertThat(spectrum[64 - 10]).isLessThan(-60f)
    }

    @Test
    fun silence_readsTheMinimum_notMinusInfinity() {
        val spectrum = fft.powerDb(FloatArray(SIZE), RATE, MAX_HZ)
        assertThat(spectrum.toList().distinct()).containsExactly(SimpleFft.MIN_DB)
    }

    @Test
    fun theSpectrum_runsFromDcToMaxHz() {
        assertThat(fft.powerDb(FloatArray(SIZE), RATE, MAX_HZ)).hasLength(BINS)
        // Never past Nyquist, never empty.
        assertThat(fft.powerDb(FloatArray(SIZE), RATE, 1e9)).hasLength(SIZE / 2)
        assertThat(fft.powerDb(FloatArray(SIZE), RATE, 0.0)).hasLength(1)
    }

    @Test
    fun aLongerBuffer_isMeasuredOverItsNewestSamples() {
        // Silence, then a tone filling the last SIZE samples.
        val audio = FloatArray(500) + sine(BIN_64_HZ, 1.0)
        assertThat(fft.powerDb(audio, RATE, MAX_HZ)[64]).isWithin(0.1f).of(0f)
    }

    @Test
    fun aSizeThatIsNotAPowerOfTwo_isRefused() {
        assertThrows(IllegalArgumentException::class.java) { SimpleFft(1000) }
    }

    // ---- WaterfallScaler ----

    @Test
    fun noise_isDark_atAnyLevel() {
        for (meanDb in floatArrayOf(-90f, -60f, -25f)) {
            val scaler = WaterfallScaler()
            val random = Random(5)
            var lit = 0f
            var bright = 0f
            repeat(FRAMES) {
                val row = scaler.scale(noiseFrame(meanDb, random))
                lit += row.shareAbove(0f)
                bright += row.shareAbove(0.3f)
            }
            // Only the noise's own peaks show, and faintly: a speckle, not a fill.
            assertWithMessage("noise at $meanDb dB: bins lit").that(lit / FRAMES).isLessThan(0.15f)
            assertWithMessage("noise at $meanDb dB: bins bright").that(bright / FRAMES).isLessThan(0.002f)
        }
    }

    @Test
    fun aSignal_isBright_andIsAsBrightOnQuietAudioAsOnLoud() {
        fun brightnessOfASignal(noiseDb: Float): Float {
            val scaler = WaterfallScaler()
            val random = Random(6)
            var last = 0f
            repeat(FRAMES) {
                val frame = noiseFrame(noiseDb, random)
                frame[100] = noiseDb + 30f // a signal 30 dB over the noise
                last = scaler.scale(frame)[100]
            }
            return last
        }
        assertThat(brightnessOfASignal(-80f)).isGreaterThan(0.6f)
        assertThat(brightnessOfASignal(-30f)).isWithin(0.08f).of(brightnessOfASignal(-80f))
    }

    @Test
    fun aStrongerSignal_isBrighter_upToFullBrightness() {
        val scaler = WaterfallScaler()
        val random = Random(8)
        repeat(FRAMES) { scaler.scale(noiseFrame(-60f, random)) }
        val frame = noiseFrame(-60f, random)
        frame[40] = -50f
        frame[80] = -40f
        frame[120] = -20f
        frame[160] = 0f
        val row = scaler.scale(frame)

        assertThat(row[40]).isLessThan(row[80])
        assertThat(row[80]).isLessThan(row[120])
        assertThat(row[160]).isEqualTo(1f)
        assertThat(row.min()).isAtLeast(0f)
    }

    @Test
    fun aNarrowRigFilter_doesNotLightUpThePassband() {
        // A 600 Hz filter on a 3 kHz display: four fifths of the bins are
        // outside the passband, 60 dB below the noise inside it. A floor taken
        // as a quantile of all the bins lands out there, and the whole
        // passband — plain noise — draws at full brightness.
        val passband = 100 until 151
        val scaler = WaterfallScaler()
        val random = Random(9)
        var litInPassband = 0f
        var brightInPassband = 0f
        repeat(FRAMES) {
            val frame = noiseFrame(-110f, random)
            val inside = noiseFrame(-50f, random, passband.count())
            for ((i, bin) in passband.withIndex()) frame[bin] = inside[i]
            val row = scaler.scale(frame).sliceArray(passband)
            litInPassband += row.shareAbove(0f)
            brightInPassband += row.shareAbove(0.3f)
        }
        assertThat(litInPassband / FRAMES).isLessThan(0.2f)
        assertThat(brightInPassband / FRAMES).isLessThan(0.01f)
    }

    @Test
    fun aFewStrongSignals_doNotRaiseTheFloor() {
        val random = Random(10)
        val quiet = WaterfallScaler()
        val busy = WaterfallScaler()
        repeat(FRAMES) {
            val frame = noiseFrame(-70f, random)
            quiet.scale(frame)
            busy.scale(frame.copyOf().also { f -> for (bin in 20 until 240 step 20) f[bin] = -20f })
        }
        assertThat(busy.floorDb).isWithin(1.5f).of(quiet.floorDb)
    }

    @Test
    fun oneOddFrame_doesNotMoveTheFloor() {
        val scaler = WaterfallScaler()
        val random = Random(11)
        repeat(FRAMES) { scaler.scale(noiseFrame(-70f, random)) }
        val settled = scaler.floorDb

        scaler.scale(noiseFrame(-40f, random)) // a static crash

        assertThat(scaler.floorDb).isWithin(1.5f).of(settled)
    }

    @Test
    fun aCrowdOfEqualSignalsInSomeFrames_doesNotBlankTheDisplay() {
        // A pile-up: now and then a dozen stations of the same strength are
        // keyed in the same frame, and that frame alone would put the "noise"
        // at their level. Taken as the floor, it would draw them — and every
        // weaker station — as nothing.
        val scaler = WaterfallScaler()
        val random = Random(16)
        var signalLevel = 0f
        repeat(FRAMES) { frameNo ->
            val frame = noiseFrame(-70f, random)
            if (frameNo % 3 == 0) for (bin in 10 until 250 step 6) frame[bin] = -25f // 40 bins at once
            frame[5] = -40f // a station 30 dB over the noise, there throughout
            signalLevel = scaler.scale(frame)[5]
        }
        assertThat(scaler.floorDb).isLessThan(-60f)
        assertThat(signalLevel).isGreaterThan(0.6f)
    }

    @Test
    fun theFloor_followsALastingChange() {
        // The band opens, or the rig's volume is turned up: within a few seconds
        // the new noise is dark again.
        val scaler = WaterfallScaler()
        val random = Random(12)
        repeat(FRAMES) { scaler.scale(noiseFrame(-70f, random)) }
        repeat(FRAMES) { scaler.scale(noiseFrame(-45f, random)) }
        assertThat(scaler.scale(noiseFrame(-45f, random)).shareAbove(0f)).isLessThan(0.2f)
    }

    @Test
    fun anUntrackedFrame_isDrawnAgainstTheFloorAlreadyTracked_andLeavesItAlone() {
        // The loopback self-test: a clean synthetic tone, no noise at all.
        val scaler = WaterfallScaler()
        val random = Random(13)
        repeat(FRAMES) { scaler.scale(noiseFrame(-70f, random)) }
        val floor = scaler.floorDb

        val clean = FloatArray(BINS) { SimpleFft.MIN_DB }.also { it[55] = -6f }
        val row = scaler.scale(clean, track = false)

        assertThat(scaler.floorDb).isEqualTo(floor)
        assertThat(row[55]).isEqualTo(1f)
        assertThat(row.count { it > 0f }).isEqualTo(1)
    }

    @Test
    fun anUntrackedFrame_withNothingTrackedYet_showsItsOwnTopRange() {
        val scaler = WaterfallScaler(rangeDb = 36f, floorOffsetDb = 2f)
        val clean = FloatArray(BINS) { SimpleFft.MIN_DB }.also {
            it[55] = -6f
            it[56] = -24f // 18 dB down: half way up the range
            it[57] = -60f // out of the range
        }
        val row = scaler.scale(clean, track = false)

        assertThat(row[55]).isEqualTo(1f)
        assertThat(row[56]).isWithin(0.01f).of(0.5f)
        assertThat(row[57]).isEqualTo(0f)
        assertThat(scaler.floorDb.isNaN()).isTrue()
    }

    @Test
    fun digitalSilence_isAllDark() {
        val row = WaterfallScaler().scale(FloatArray(BINS) { SimpleFft.MIN_DB })
        assertThat(row.max()).isEqualTo(0f)
    }

    @Test
    fun anEmptyFrame_isReturnedAsItIs() {
        assertThat(WaterfallScaler().scale(FloatArray(0))).isEmpty()
    }

    @Test
    fun levelsWithNoCrowdAnywhere_fallBackToTheMedian() {
        // A smooth 100 dB slope: no 9 dB band holds 15% of the bins.
        val slope = FloatArray(200) { -100f + it * 0.5f }
        assertThat(WaterfallScaler().noiseFloorOf(slope)).isWithin(0.5f).of(-50f)
    }

    @Test
    fun badParameters_areRefused() {
        assertThrows(IllegalArgumentException::class.java) { WaterfallScaler(rangeDb = 0f) }
        assertThrows(IllegalArgumentException::class.java) { WaterfallScaler(clusterShare = 0f) }
        assertThrows(IllegalArgumentException::class.java) { WaterfallScaler(historyFrames = 0) }
    }

    // ---- the two together, on real samples ----

    @Test
    fun whiteNoiseThroughTheFft_isDark_andAToneInItIsNot() {
        val scaler = WaterfallScaler()
        val random = Random(15)
        var lit = 0f
        var toneLevel = 0f
        repeat(FRAMES) {
            val audio = FloatArray(SIZE) { (random.nextGaussian() * 0.05).toFloat() }
            lit += scaler.scale(fft.powerDb(audio, RATE, MAX_HZ)).shareAbove(0f)
            // A tone of twice the noise's RMS amplitude: about 28 dB over the noise in its bin.
            val tone = sine(BIN_64_HZ, 0.1)
            val withTone = FloatArray(SIZE) { i -> audio[i] + tone[i] }
            toneLevel = scaler.scale(fft.powerDb(withTone, RATE, MAX_HZ), track = false)[64]
        }
        assertThat(lit / FRAMES).isLessThan(0.15f)
        assertThat(toneLevel).isGreaterThan(0.5f)
    }

    private companion object {
        const val SIZE = 1024
        const val RATE = 12000
        const val MAX_HZ = 3000.0

        /** 3000 Hz of a 12 kHz, 1024-point transform. */
        const val BINS = 256

        /** The centre of bin 64. */
        const val BIN_64_HZ = 64.0 * RATE / SIZE
        const val FRAMES = 60
    }
}
