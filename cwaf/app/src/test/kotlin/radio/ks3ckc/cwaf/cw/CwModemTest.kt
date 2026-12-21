package radio.ks3ckc.cwaf.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

/**
 * Pure DSP/math — no Android types, so no Robolectric runner.
 *
 * Mirrors the former RTTY modem test: Morse-table unit checks plus encoder →
 * decoder round-trips at several speeds, streamed in odd chunks, under light
 * noise, and with the squelch exercised. Round-trips use standard (non-Farnsworth)
 * spacing, where the decoder's gap thresholds are calibrated; Farnsworth *timing*
 * is checked separately on the encoder.
 */
class CwModemTest {

    // --- Morse tables -------------------------------------------------------

    @Test
    fun morse_table_known_mappings() {
        assertThat(Morse.encode('A')).isEqualTo(".-")
        assertThat(Morse.encode('N')).isEqualTo("-.")
        assertThat(Morse.encode('0')).isEqualTo("-----")
        assertThat(Morse.encode('5')).isEqualTo(".....")
        assertThat(Morse.encode('?')).isEqualTo("..--..")
        assertThat(Morse.encode('a')).isEqualTo(".-") // lower-cased before lookup
        assertThat(Morse.encode('~')).isNull()         // unsupported
    }

    @Test
    fun morse_round_trips_every_table_entry() {
        for ((ch, pattern) in Morse.TABLE) {
            assertThat(Morse.decode(pattern)).isEqualTo(ch)
        }
    }

    @Test
    fun morse_prosign_lookup() {
        assertThat(Morse.prosign("SK")).isEqualTo("...-.-")
        assertThat(Morse.prosign("ar")).isEqualTo(".-.-.")
        assertThat(Morse.prosign("nope")).isNull()
    }

    // --- Config timing ------------------------------------------------------

    @Test
    fun config_dit_length_follows_paris() {
        // 20 WPM → dit = 1200/20 = 60 ms → 720 samples at 12 kHz.
        val cfg = CwConfig(charWpm = 20, farnsworthWpm = 20, sampleRate = 12000)
        assertThat(cfg.ditMs).isWithin(1e-9).of(60.0)
        assertThat(cfg.ditSamples).isWithin(1e-6).of(720.0)
        assertThat(cfg.gapUnitSamples).isWithin(1e-6).of(720.0)
    }

    @Test
    fun farnsworth_stretches_gaps_only() {
        val std = CwConfig(charWpm = 20, farnsworthWpm = 20)
        val farns = CwConfig(charWpm = 20, farnsworthWpm = 10)
        // Elements (dits/dahs) stay at char speed...
        assertThat(farns.ditSamples).isEqualTo(std.ditSamples)
        // ...but the gap unit doubles at half the overall speed.
        assertThat(farns.gapUnitSamples).isWithin(1e-6).of(std.gapUnitSamples * 2.0)
        // A two-word message is therefore longer under Farnsworth (wider gaps).
        val stdLen = CwEncoder(std).encode("E E").size
        val farnsLen = CwEncoder(farns).encode("E E").size
        assertThat(farnsLen).isGreaterThan(stdLen)
    }

    // --- Round-trips --------------------------------------------------------

    private fun roundTrip(text: String, cfg: CwConfig): String =
        CwDecoder(cfg).process(CwEncoder(cfg).encode(text))

    @Test
    fun round_trip_recovers_callsign_at_several_speeds() {
        val msg = "CQ DE KS3CKC"
        for (wpm in intArrayOf(15, 20, 25, 30)) {
            val cfg = CwConfig(charWpm = wpm, farnsworthWpm = wpm)
            assertThat(roundTrip(msg, cfg).trim()).isEqualTo(msg)
        }
    }

    @Test
    fun round_trip_recovers_digits_and_punctuation() {
        val cfg = CwConfig(charWpm = 22, farnsworthWpm = 22)
        assertThat(roundTrip("599 5NN", cfg)).contains("599 5NN")
        assertThat(roundTrip("W1AW/4", cfg)).contains("W1AW/4")
    }

    @Test
    fun chunked_streaming_matches_one_shot() {
        val cfg = CwConfig(charWpm = 20, farnsworthWpm = 20)
        val pcm = CwEncoder(cfg).encode("TEST DE KS3CKC")
        val oneShot = CwDecoder(cfg).process(pcm)

        val streamed = StringBuilder()
        val dec = CwDecoder(cfg)
        var i = 0
        while (i < pcm.size) {
            val end = minOf(i + 137, pcm.size) // deliberately odd, unaligned chunks
            streamed.append(dec.process(pcm.copyOfRange(i, end)))
            i = end
        }
        assertThat(streamed.toString()).isEqualTo(oneShot)
        assertThat(oneShot).contains("TEST DE KS3CKC")
    }

    @Test
    fun decodes_through_light_noise() {
        val cfg = CwConfig(charWpm = 18, farnsworthWpm = 18)
        val pcm = CwEncoder(cfg).encode("CQ KS3CKC")
        val rng = Random(42)
        val noisy = FloatArray(pcm.size) { (pcm[it] + 0.01f * (rng.nextFloat() * 2f - 1f)) }
        assertThat(CwDecoder(cfg).process(noisy)).contains("CQ KS3CKC")
    }

    @Test
    fun adaptive_timing_copies_slightly_off_speed_sender() {
        // Sender keys a touch faster than the decoder's nominal WPM; the adaptive
        // dit estimate should still lock on.
        val send = CwConfig(charWpm = 24, farnsworthWpm = 24)
        val recv = CwConfig(charWpm = 20, farnsworthWpm = 20)
        val decoded = CwDecoder(recv).process(CwEncoder(send).encode("DE KS3CKC"))
        assertThat(decoded).contains("DE KS3CKC")
    }

    // --- Squelch ------------------------------------------------------------

    // The squelch itself — noise, weak signals, the modes — is CwSquelchTest's.

    @Test
    fun squelch_suppresses_idle_channel() {
        val cfg = CwConfig(charWpm = 20) // automatic squelch, the default
        // Pure silence must not print anything.
        val silence = FloatArray(cfg.sampleRate) // 1 s of zeros
        assertThat(CwDecoder(cfg).process(silence)).isEmpty()
    }

    @Test
    fun squelch_disabled_still_decodes_a_clean_signal() {
        val cfg = CwConfig(charWpm = 20, farnsworthWpm = 20, squelchMode = CwSquelchMode.OFF)
        assertThat(roundTrip("DE KS3CKC", cfg)).contains("DE KS3CKC")
    }

    // --- TX helpers ---------------------------------------------------------

    @Test
    fun cwTxMessage_trims_and_collapses_whitespace() {
        assertThat(cwTxMessage("  cq   de   ks3ckc  ")).isEqualTo("cq de ks3ckc")
        assertThat(cwTxMessage("\n\t")).isEmpty()
    }

    @Test
    fun cwTxSampleRate_prefers_audio_rate_but_guards_implausible_values() {
        assertThat(cwTxSampleRate(48000, 12000)).isEqualTo(48000)
        assertThat(cwTxSampleRate(0, 12000)).isEqualTo(12000)   // misreported → fallback
        assertThat(cwTxSampleRate(8000, 12000)).isEqualTo(8000) // exactly the floor
    }

    @Test
    fun waveform_encoded_at_sound_card_rate_still_decodes() {
        // TX builds the waveform at the sound-card rate (e.g. 48 kHz), not the RX rate.
        val cfg = CwConfig(charWpm = 20, farnsworthWpm = 20, sampleRate = 48000)
        assertThat(roundTrip("CQ KS3CKC", cfg)).contains("CQ KS3CKC")
    }
}
