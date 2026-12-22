package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import java.util.Random

/**
 * The decoder against signals as a receiver delivers them: off the tone it was
 * set to, at a speed it was not told, in noise, fading, next to other stations
 * and through a receiver's AGC. [CwModemTest] covers clean round-trips and
 * [CwSquelchTest] the squelch; this is the copy in between.
 *
 * Every signal here comes from [CwChannelSim] with a fixed seed, so the audio —
 * and the copy — is the same on every run. Signal-to-noise ratios are in a
 * 2.5 kHz bandwidth over white noise of RMS 0.05; a CW signal at 0 dB on that
 * scale is weak but plainly audible. Pure DSP, no Android types.
 */
class CwOffAirTest {

    private val rate = 12000
    private val tone = 700.0
    private val noiseRms = 0.05

    /** A fictional call: nobody's on the air. */
    private val message = "CQ CQ DE K1ABC K1ABC PSE K"

    private fun config(wpm: Int = 20, squelch: CwSquelchMode = CwSquelchMode.AUTO) =
        CwConfig(charWpm = wpm, farnsworthWpm = wpm, toneHz = tone, sampleRate = rate, squelchMode = squelch)

    /** [text] as [fist] keys it: a tone [offsetHz] off the decoder's, at [snrDb]. No noise yet. */
    private fun station(text: String, fist: Fist = Fist(20.0), snrDb: Double = 20.0, offsetHz: Double = 0.0, seed: Long = 1): FloatArray =
        CwChannelSim.tone(
            CwChannelSim.keying(text, fist, rate, Random(seed)),
            tone + offsetHz, CwChannelSim.amplitudeForSnr(snrDb, noiseRms, rate), rate,
        )

    /** [signal] in band noise: two seconds of noise first (a decoder never starts on a signal), [tailSeconds] after. */
    private fun inNoise(signal: FloatArray, seed: Long = 1, tailSeconds: Double = 0.0): FloatArray {
        val total = 2 * rate + signal.size + (tailSeconds * rate).toInt()
        return CwChannelSim.mix(CwChannelSim.noise(total, noiseRms, Random(seed + 1000)), signal, 2 * rate)
    }

    private fun copy(audio: FloatArray, config: CwConfig = config()): String =
        CwChannelSim.decode(CwDecoder(config), audio).trim()

    // ---- off the tone ----

    @Test
    fun aStationOffTheTone_isCopied() {
        // Nobody tunes to the hertz. The old detector heard about 65 Hz either
        // side and lost sensitivity all the way out; this one goes to the station.
        for (offset in doubleArrayOf(-80.0, -35.0, 20.0, 60.0)) {
            val audio = inNoise(station(message, offsetHz = offset))
            assertWithMessage("$offset Hz off").that(copy(audio)).isEqualTo(message)
        }
    }

    @Test
    fun theDecoderSaysWhereTheStationIs_andHowFast() {
        val decoder = CwDecoder(config())
        assertThat(decoder.toneLocked).isFalse()
        assertThat(decoder.toneHz).isEqualTo(tone)
        assertThat(decoder.speedWpm).isNull()

        CwChannelSim.decode(decoder, inNoise(station(message, fist = Fist(26.0), offsetHz = 45.0)))

        assertThat(decoder.toneLocked).isTrue()
        assertThat(decoder.toneHz).isWithin(3.0).of(tone + 45.0)
        assertThat(decoder.speedWpm).isWithin(1.5).of(26.0)
    }

    @Test
    fun aStationOutsideTheWindow_isLeftAlone() {
        // 180 Hz away is another station. Its keying throws clicks across the
        // decoder's passband — which is all the old decoder needed to print a
        // stream of E and T — but there is no signal on this frequency.
        val decoder = CwDecoder(config())
        val printed = CwChannelSim.decode(decoder, inNoise(station(message, snrDb = 30.0, offsetHz = 180.0)))
        assertThat(printed).isEmpty()
        assertThat(decoder.toneLocked).isFalse()
    }

    @Test
    fun aStrongerStationNextDoor_doesNotSpoilTheCopy() {
        val wanted = station(message)
        val neighbour = station("TEST DE N0CALL N0CALL 5NN TU QRZ?", fist = Fist(27.0), snrDb = 30.0, offsetHz = 250.0, seed = 2)
        val audio = inNoise(CwChannelSim.mix(wanted, neighbour.copyOf(minOf(neighbour.size, wanted.size))))
        assertThat(copy(audio)).isEqualTo(message)
    }

    // ---- at a speed it was not told ----

    @Test
    fun aSenderAtAnotherSpeed_isCopied_whateverSpeedIsSet() {
        // The speed setting is where the decoder starts, not a limit on it.
        for ((sender, set) in listOf(35.0 to 20, 13.0 to 20, 30.0 to 12, 12.0 to 30, 45.0 to 20)) {
            val audio = inNoise(station(message, fist = Fist(sender)))
            assertWithMessage("sender $sender WPM, set to $set").that(copy(audio, config(wpm = set))).isEqualTo(message)
        }
    }

    @Test
    fun aSteadyHandSentFist_isCopied() {
        val fist = Fist(22.0, dahDits = 3.3, elementJitter = 0.1, gapJitter = 0.1)
        for (seed in 1L..3L) {
            val audio = inNoise(station(message, fist = fist, seed = seed), seed = seed)
            assertWithMessage("seed $seed").that(copy(audio)).isEqualTo(message)
        }
    }

    @Test
    fun wideCharacterSpacing_stopsBeingReadAsWordSpaces() {
        // Farnsworth timing: characters at 20 WPM, spaced as for 10 — six dits
        // between characters, fourteen between words. The first few characters
        // come out spaced apart; then the decoder has the measure of it.
        val text = "CQ CQ CQ DE K1ABC K1ABC K1ABC PSE K"
        val audio = inNoise(station(text, fist = Fist(20.0, charGapDits = 6.0, wordGapDits = 14.0)))
        assertThat(copy(audio)).endsWith("DE K1ABC K1ABC K1ABC PSE K")
    }

    // ---- weak, fading, and through a receiver ----

    @Test
    fun aWeakSignal_isCopied() {
        // 5 dB printed nothing but noise from the old decoder; 0 dB is weaker still.
        for (seed in 1L..3L) {
            assertWithMessage("5 dB, seed $seed")
                .that(copy(inNoise(station(message, snrDb = 5.0, seed = seed), seed = seed))).isEqualTo(message)
            val weak = copy(inNoise(station(message, snrDb = 0.0, seed = seed), seed = seed))
            assertWithMessage("0 dB, seed $seed: '$weak'").that(CwChannelSim.errorRate(message, weak)).isAtMost(0.08)
        }
    }

    @Test
    fun aFadingSignal_isFollowed() {
        // QSB: 20 dB down and back every four seconds, and — harder — every
        // second and a half, when the level changes within a single dah.
        val text = "CQ CQ CQ DE K1ABC K1ABC K1ABC PSE K"
        for (period in doubleArrayOf(4.0, 1.5)) {
            val audio = inNoise(CwChannelSim.fade(station(text), depthDb = 20.0, periodSeconds = period, sampleRate = rate))
            val got = copy(audio)
            assertWithMessage("period $period s: '$got'").that(CwChannelSim.errorRate(text, got)).isAtMost(0.06)
        }
    }

    @Test
    fun throughAReceiversAgc_theCopyIsClean_andNothingFollowsIt() {
        // AGC turns the gain up between elements and after the over, so the
        // noise comes up to meet the signal's level. That must not print.
        for (snr in doubleArrayOf(20.0, 5.0)) {
            val audio = CwChannelSim.receiverAgc(inNoise(station(message, snrDb = snr), tailSeconds = 4.0), rate)
            assertWithMessage("$snr dB").that(copy(audio)).isEqualTo(message)
        }
    }

    @Test
    fun nothingIsPrinted_afterTheStationStops() {
        for (seed in 1L..4L) {
            val audio = inNoise(station(message, snrDb = 10.0, seed = seed), seed = seed, tailSeconds = 8.0)
            assertWithMessage("seed $seed").that(copy(audio)).isEqualTo(message)
        }
    }

    @Test
    fun withTheSquelchOffOrManual_theStationIsStillFoundAndCopied() {
        val audio = inNoise(station(message, offsetHz = 50.0, fist = Fist(28.0)))
        assertThat(copy(audio, config(squelch = CwSquelchMode.OFF))).contains(message)
        val manual = config(squelch = CwSquelchMode.MANUAL).copy(squelchLevelDb = -35.0)
        assertThat(copy(audio, manual)).isEqualTo(message)
    }

    // ---- the decoder's delay ----

    @Test
    fun finish_bringsOutWhatIsStillInside() {
        // The decoder runs about a fifth of a second behind its input. At
        // 40 WPM the encoder's closing silence is shorter than that, so the
        // last character is still inside when the audio ends.
        val fast = CwConfig(charWpm = 40, farnsworthWpm = 40, toneHz = tone, sampleRate = rate)
        val decoder = CwDecoder(fast)
        val printed = decoder.process(CwEncoder(fast).encode("TEST DE K1ABC")) + decoder.finish()
        assertThat(printed.trim()).isEqualTo("TEST DE K1ABC")
    }

    @Test
    fun finish_addsNothing_whenThereIsNothingInside() {
        val decoder = CwDecoder(config())
        CwChannelSim.decode(decoder, inNoise(station(message), tailSeconds = 3.0))
        assertThat(decoder.finish().trim()).isEmpty()
    }

    @Test
    fun reset_forgetsTheStation() {
        val decoder = CwDecoder(config())
        val audio = inNoise(station(message, fist = Fist(30.0), offsetHz = -40.0))
        val first = CwChannelSim.decode(decoder, audio).trim()
        assertThat(decoder.toneLocked).isTrue()

        decoder.reset()

        assertThat(decoder.toneLocked).isFalse()
        assertThat(decoder.toneHz).isEqualTo(tone)
        assertThat(decoder.speedWpm).isNull()
        // ... and decodes the same audio the same way again.
        assertThat(CwChannelSim.decode(decoder, audio).trim()).isEqualTo(first)
    }
}
