package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

/**
 * The decoder's squelch: what keeps an empty channel from printing, in each of
 * its modes. Pure DSP — no Android types, so no Robolectric runner.
 *
 * The noise here is white Gaussian noise across the whole audio band, as an SSB
 * receiver delivers it. The numbers quoted for it come from the detector's
 * bandwidth: at 20 WPM and 12 kHz sampling its 54 ms window passes about a
 * hundredth of such noise, so noise of RMS amplitude r has a floor of about
 * 20·log10(r) − 20.3 dB on the decoder's level scale, where a full-scale tone
 * is 0 dB. RMS 0.05, used throughout, is a floor of about −46 dB.
 */
class CwSquelchTest {

    private fun noise(seconds: Double, rms: Double, cfg: CwConfig, seed: Long): FloatArray {
        val random = Random(seed)
        return FloatArray((seconds * cfg.sampleRate).toInt()) { (random.nextGaussian() * rms).toFloat() }
    }

    /** [signal] × [gain], laid over [noise] starting [atSeconds] in. The noise must be long enough to hold it. */
    private fun over(noise: FloatArray, signal: FloatArray, atSeconds: Double, cfg: CwConfig, gain: Float = 1f): FloatArray {
        val start = (atSeconds * cfg.sampleRate).toInt()
        require(start + signal.size <= noise.size) { "noise too short for the signal" }
        return noise.copyOf().also { out -> for (i in signal.indices) out[start + i] += signal[i] * gain }
    }

    /** Feeds [audio] the way the engine does, in recorder-sized chunks. */
    private fun CwDecoder.feed(audio: FloatArray, chunk: Int = 1440): String {
        val out = StringBuilder()
        var at = 0
        while (at < audio.size) {
            val end = minOf(at + chunk, audio.size)
            out.append(process(audio.copyOfRange(at, end)))
            at = end
        }
        return out.toString()
    }

    private fun tone(seconds: Double, amplitude: Double, cfg: CwConfig): FloatArray =
        FloatArray((seconds * cfg.sampleRate).toInt()) {
            (amplitude * sin(2.0 * PI * cfg.toneHz * it / cfg.sampleRate)).toFloat()
        }

    // ---- automatic ----

    @Test
    fun noiseAlone_printsNothing_whateverItsLevelOrTheSpeed() {
        // The tester's report: with the old fixed threshold, the squelch was
        // simply open on any real receiver's noise. The margin is a ratio, so
        // quiet noise and loud noise must behave alike.
        for (wpm in intArrayOf(5, 20, 40)) {
            for ((i, rms) in doubleArrayOf(0.002, 0.05, 0.3).withIndex()) {
                val cfg = CwConfig(charWpm = wpm, farnsworthWpm = wpm)
                val decoder = CwDecoder(cfg)
                val printed = decoder.feed(noise(30.0, rms, cfg, seed = 100L * wpm + i))
                assertWithMessage("$wpm WPM, noise RMS $rms").that(printed).isEmpty()
                assertWithMessage("$wpm WPM, noise RMS $rms: squelch").that(decoder.squelchOpen).isFalse()
            }
        }
    }

    @Test
    fun withTheSquelchOff_theSameNoiseIsPrinted() {
        // What the squelch is there to stop.
        val cfg = CwConfig(squelchMode = CwSquelchMode.OFF)
        assertThat(CwDecoder(cfg).feed(noise(10.0, 0.05, cfg, seed = 7)).trim()).isNotEmpty()
    }

    @Test
    fun aSignalOutOfTheNoise_isCopied_withNothingPrintedAroundIt() {
        val cfg = CwConfig()
        val text = "CQ CQ DE W1AW K"
        val keyed = CwEncoder(cfg).encode(text)
        // Three seconds of band noise, the signal about 40 dB above its floor, then noise again.
        val audio = over(noise(3.0 + keyed.size.toDouble() / cfg.sampleRate + 3.0, 0.05, cfg, seed = 11), keyed, 3.0, cfg)

        assertThat(CwDecoder(cfg).feed(audio).trim()).isEqualTo(text)
    }

    @Test
    fun theSquelch_staysOpenThroughAWordGap_andShutsOnceTheSignalHasGone() {
        val cfg = CwConfig()
        val decoder = CwDecoder(cfg)
        val dit = cfg.ditSamples.toInt()
        val quiet = noise(10.0, 0.05, cfg, seed = 13)

        decoder.feed(over(noise(4.0, 0.05, cfg, seed = 12), CwEncoder(cfg).encode("TEST"), 2.0, cfg).copyOf((3.4 * cfg.sampleRate).toInt()))
        // "TEST" at 20 WPM lasts well under 1.4 s, so by now the signal has
        // ended, less than a word gap (7 dits) ago.
        decoder.feed(quiet.copyOfRange(0, 2 * dit))
        assertThat(decoder.squelchOpen).isTrue()

        decoder.feed(quiet.copyOfRange(2 * dit, 40 * dit))
        assertThat(decoder.squelchOpen).isFalse()
    }

    @Test
    fun aFreshDecoder_startsShut_unlessTheSquelchIsOff() {
        assertThat(CwDecoder(CwConfig()).squelchOpen).isFalse()
        assertThat(CwDecoder(CwConfig(squelchMode = CwSquelchMode.SEMI)).squelchOpen).isFalse()
        assertThat(CwDecoder(CwConfig(squelchMode = CwSquelchMode.MANUAL)).squelchOpen).isFalse()
        assertThat(CwDecoder(CwConfig(squelchMode = CwSquelchMode.OFF)).squelchOpen).isTrue()
    }

    @Test
    fun reset_shutsTheSquelchAgain() {
        val cfg = CwConfig()
        val decoder = CwDecoder(cfg)
        decoder.feed(tone(0.5, 0.5, cfg).let { carrier -> FloatArray(2400) + carrier })
        assertThat(decoder.squelchOpen).isTrue()

        decoder.reset()

        assertThat(decoder.squelchOpen).isFalse()
        assertThat(decoder.levelDb).isEqualTo(CwDecoder.MIN_LEVEL_DB)
        assertThat(decoder.noiseFloorDb).isEqualTo(CwDecoder.MIN_LEVEL_DB)
    }

    // ---- semi-automatic ----

    @Test
    fun semiAutomatic_opensAtTheOperatorsMargin_notTheAutomaticOne() {
        // The encoder keys at −6 dB; a tenth of that is −26 dB, about 20 dB
        // over the noise floor: clear of the automatic 10 dB, short of a 30 dB
        // margin.
        val base = CwConfig()
        val keyed = CwEncoder(base).encode("CQ CQ CQ")
        val seconds = 2.0 + keyed.size.toDouble() / base.sampleRate + 2.0
        val audio = over(noise(seconds, 0.05, base, seed = 21), keyed, 2.0, base, gain = 0.1f)

        val automatic = CwDecoder(base)
        assertThat(automatic.feed(audio).trim()).isNotEmpty()

        val strict = CwDecoder(base.copy(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 30.0))
        assertThat(strict.feed(audio)).isEmpty()

        val lenient = CwDecoder(base.copy(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 12.0))
        assertThat(lenient.feed(audio).trim()).isNotEmpty()
    }

    @Test
    fun theMarginInForce_dependsOnTheMode() {
        assertThat(CwConfig().squelchOpenMarginDb).isEqualTo(CwConfig.AUTO_SQUELCH_MARGIN_DB)
        // The automatic mode ignores a margin left over from semi-automatic.
        assertThat(CwConfig(squelchMode = CwSquelchMode.AUTO, squelchMarginDb = 3.0).squelchOpenMarginDb)
            .isEqualTo(CwConfig.AUTO_SQUELCH_MARGIN_DB)
        assertThat(CwConfig(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 3.0).squelchOpenMarginDb).isEqualTo(3.0)
        assertThat(CwConfig(squelchMode = CwSquelchMode.MANUAL).squelchOpenMarginDb).isNull()
        assertThat(CwConfig(squelchMode = CwSquelchMode.OFF).squelchOpenMarginDb).isNull()
    }

    // ---- manual ----

    @Test
    fun manual_opensAboveTheChosenLevel_andStaysShutBelowIt() {
        val cfg = CwConfig(squelchMode = CwSquelchMode.MANUAL, squelchLevelDb = -20.0)
        val keyed = CwEncoder(cfg).encode("CQ TEST") // the encoder keys at −6 dB

        assertThat(CwDecoder(cfg).feed(keyed).trim()).isEqualTo("CQ TEST")
        // The same signal 26 dB down, at −32 dB: under the level.
        assertThat(CwDecoder(cfg).feed(FloatArray(keyed.size) { keyed[it] * 0.05f })).isEmpty()
    }

    @Test
    fun manual_doesNotFollowTheNoise() {
        // Noise of RMS 0.05 has a floor of about −46 dB and peaks to about −40.
        // A level above that keeps the squelch shut; a level below it lets the
        // noise through — that is what sets manual apart, and why the settings
        // screen shows the live level.
        val base = CwConfig(squelchMode = CwSquelchMode.MANUAL)
        val hiss = noise(10.0, 0.05, base, seed = 31)

        assertThat(CwDecoder(base.copy(squelchLevelDb = -25.0)).feed(hiss)).isEmpty()
        assertThat(CwDecoder(base.copy(squelchLevelDb = -60.0)).feed(hiss).trim()).isNotEmpty()
    }

    // ---- the readings the settings screen shows ----

    @Test
    fun level_isRelativeToAFullScaleTone() {
        val cfg = CwConfig()
        val full = CwDecoder(cfg).apply { feed(tone(0.5, 1.0, cfg)) }
        assertThat(full.levelDb).isWithin(0.3).of(0.0)

        val tenth = CwDecoder(cfg).apply { feed(tone(0.5, 0.1, cfg)) }
        assertThat(tenth.levelDb).isWithin(0.3).of(-20.0)
    }

    @Test
    fun level_ofSilence_isTheMinimum() {
        val cfg = CwConfig()
        val decoder = CwDecoder(cfg).apply { feed(FloatArray(cfg.sampleRate)) }
        assertThat(decoder.levelDb).isEqualTo(CwDecoder.MIN_LEVEL_DB)
        assertThat(decoder.noiseFloorDb).isEqualTo(CwDecoder.MIN_LEVEL_DB)
    }

    @Test
    fun noiseFloor_isTheNoiseTheDetectorPasses() {
        val cfg = CwConfig()
        fun floorOf(rms: Double) = CwDecoder(cfg).apply { feed(noise(8.0, rms, cfg, seed = 41)) }.noiseFloorDb

        // RMS 0.05 is −26 dB across the audio band, and −46.4 dB in the detector.
        assertThat(floorOf(0.05)).isWithin(1.5).of(-46.4)
        // Ten times the noise, 20 dB more floor.
        assertThat(floorOf(0.5) - floorOf(0.05)).isWithin(1.5).of(20.0)
    }

    @Test
    fun level_ofNoise_peaksAFewDecibelsOverItsFloor_andUnderTheAutomaticMargin() {
        // What the automatic margin rests on: the level the squelch judges by
        // never gets 10 dB over the floor on noise alone.
        val cfg = CwConfig()
        val decoder = CwDecoder(cfg)
        decoder.feed(noise(3.0, 0.05, cfg, seed = 44))
        var highest = Double.NEGATIVE_INFINITY
        val hiss = noise(60.0, 0.05, cfg, seed = 45)
        var at = 0
        while (at < hiss.size) {
            decoder.process(hiss.copyOfRange(at, minOf(at + 1440, hiss.size)))
            highest = maxOf(highest, decoder.levelDb - decoder.noiseFloorDb)
            at += 1440
        }
        assertThat(highest).isGreaterThan(3.0)
        assertThat(highest).isLessThan(CwConfig.AUTO_SQUELCH_MARGIN_DB - 1.0)
    }

    @Test
    fun noiseFloor_isTrackedInManualModeToo_forTheReadout() {
        val cfg = CwConfig(squelchMode = CwSquelchMode.MANUAL)
        val decoder = CwDecoder(cfg).apply { feed(noise(5.0, 0.05, cfg, seed = 43)) }
        assertThat(decoder.noiseFloorDb).isWithin(1.5).of(-46.4)
    }

    @Test
    fun noiseFloor_barelyMovesDuringKeying() {
        // A signal 40 dB over the noise floor must not drag the floor up
        // towards itself, or the squelch would shut mid-over.
        val cfg = CwConfig()
        val decoder = CwDecoder(cfg)
        decoder.feed(noise(3.0, 0.05, cfg, seed = 51))
        val before = decoder.noiseFloorDb

        val keyed = CwEncoder(cfg).encode("CQ CQ CQ DE W1AW W1AW K")
        decoder.feed(over(noise(keyed.size.toDouble() / cfg.sampleRate, 0.05, cfg, seed = 52), keyed, 0.0, cfg))

        assertThat(decoder.noiseFloorDb - before).isLessThan(6.0)
    }

    // ---- config ----

    @Test
    fun config_rejectsANegativeMargin_andALevelAboveFullScale() {
        assertThrows(IllegalArgumentException::class.java) { CwConfig(squelchMarginDb = -1.0) }
        assertThrows(IllegalArgumentException::class.java) { CwConfig(squelchLevelDb = 3.0) }
    }

}
