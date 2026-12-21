package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * The pure callsign rules behind the Settings field, macro expansion and the
 * Operate TX button. The thread running through all of them: there is no
 * default callsign, and nothing may invent one.
 */
class CwCallsignTest {

    // ---- normalizeCallsign ----

    @Test
    fun normalize_trims_and_uppercases() {
        assertThat(normalizeCallsign("  ks3ckc \n")).isEqualTo("KS3CKC")
    }

    @Test
    fun normalize_keeps_letters_digits_and_slash() {
        assertThat(normalizeCallsign("vp2e/w1aw/p")).isEqualTo("VP2E/W1AW/P")
    }

    @Test
    fun normalize_drops_everything_else() {
        assertThat(normalizeCallsign("w1-aw. (qrp)!")).isEqualTo("W1AWQRP")
        assertThat(normalizeCallsign("W1 AW")).isEqualTo("W1AW")
        // Non-ASCII letters are dropped, not transliterated ("ß" must not become "SS").
        assertThat(normalizeCallsign("dß1ü")).isEqualTo("D1")
    }

    @Test
    fun normalize_caps_the_length() {
        val long = "A1" + "B".repeat(40)
        assertThat(normalizeCallsign(long)).hasLength(MAX_CALLSIGN_LENGTH)
        assertThat(normalizeCallsign(long)).isEqualTo(long.take(MAX_CALLSIGN_LENGTH))
    }

    @Test
    fun normalize_of_null_or_blank_is_empty() {
        assertThat(normalizeCallsign(null)).isEmpty()
        assertThat(normalizeCallsign("")).isEmpty()
        assertThat(normalizeCallsign("   ")).isEmpty()
    }

    @Test
    fun normalize_is_idempotent() {
        val once = normalizeCallsign(" ks3ckc/p ")
        assertThat(normalizeCallsign(once)).isEqualTo(once)
    }

    // ---- isValidCallsign / callsignStatus ----

    @Test
    fun ordinary_and_portable_callsigns_are_valid() {
        for (call in listOf("KS3CKC", "W1AW", "K1A", "JY1", "3DA0RU", "4U1UN", "W1AW/7", "KH6/W1AW", "VP2E/W1AW/P")) {
            assertWithMessage(call).that(isValidCallsign(call)).isTrue()
        }
    }

    @Test
    fun validity_is_judged_on_the_normalised_form() {
        assertThat(isValidCallsign(" ks3ckc ")).isTrue()
    }

    @Test
    fun blank_is_never_valid() {
        assertThat(isValidCallsign(null)).isFalse()
        assertThat(isValidCallsign("")).isFalse()
        assertThat(isValidCallsign("   ")).isFalse()
    }

    @Test
    fun half_typed_or_malformed_callsigns_are_not_valid() {
        val bad = listOf(
            "K", "KS", // too short
            "ABC", "KSCKC", // no digit
            "123", // no letter
            "/W1AW", "W1AW/", "W1AW//P", "/", // empty part around a slash
            "A/1", "W/7/P", // no part is a base call
        )
        for (call in bad) {
            assertWithMessage(call).that(isValidCallsign(call)).isFalse()
        }
    }

    @Test
    fun status_distinguishes_unset_incomplete_and_set() {
        assertThat(callsignStatus(null)).isEqualTo(CallsignStatus.UNSET)
        assertThat(callsignStatus("  ")).isEqualTo(CallsignStatus.UNSET)
        assertThat(callsignStatus("KS")).isEqualTo(CallsignStatus.INCOMPLETE)
        assertThat(callsignStatus("KS3CKC")).isEqualTo(CallsignStatus.SET)
    }

    @Test
    fun help_text_only_warns_while_the_callsign_is_not_set() {
        assertThat(callsignHelp(CallsignStatus.UNSET)).contains("transmit")
        assertThat(callsignHelp(CallsignStatus.INCOMPLETE)).contains("not a complete callsign")
        assertThat(callsignHelp(CallsignStatus.SET)).contains(MYCALL_TOKEN)
    }

    // ---- expandCwMacro ----

    @Test
    fun expand_fills_in_the_operators_callsign() {
        val out = expandCwMacro("CQ CQ CQ DE {MYCALL} {MYCALL} K", "ks3ckc", call = "", rstSent = "599")

        assertThat(out).isEqualTo("CQ CQ CQ DE KS3CKC KS3CKC K")
    }

    @Test
    fun expand_without_a_callsign_leaves_the_token_and_invents_nothing() {
        for (unset in listOf(null, "", "  ", "KS")) {
            val out = expandCwMacro("{CALL} DE {MYCALL} {MYCALL} K", unset, call = "W1AW", rstSent = "599")

            assertWithMessage("myCall=$unset").that(out).isEqualTo("W1AW DE {MYCALL} {MYCALL} K")
        }
    }

    @Test
    fun expand_fills_the_other_tokens_either_way() {
        val text = "{CALL} UR {RST} {AR} {BT} {KN} {SK}"

        assertThat(expandCwMacro(text, "KS3CKC", call = "W1AW", rstSent = "579"))
            .isEqualTo("W1AW UR 579 <AR> <BT> <KN> <SK>")
        assertThat(expandCwMacro(text, "", call = "", rstSent = "579"))
            .isEqualTo("… UR 579 <AR> <BT> <KN> <SK>")
    }

    @Test
    fun expanding_again_once_a_callsign_is_set_completes_a_macro_staged_without_one() {
        val staged = expandCwMacro("QRZ DE {MYCALL} K", "", call = "", rstSent = "599")
        assertThat(staged).contains(MYCALL_TOKEN)

        val sent = expandCwMacro(staged, "KS3CKC", call = "", rstSent = "599")

        assertThat(sent).isEqualTo("QRZ DE KS3CKC K")
        // Already-expanded text is left alone.
        assertThat(expandCwMacro(sent, "KS3CKC", call = "", rstSent = "599")).isEqualTo(sent)
    }

    // ---- canTransmit / txButtonAction ----

    @Test
    fun transmit_needs_a_valid_callsign() {
        assertThat(canTransmit("KS3CKC")).isTrue()

        assertThat(canTransmit(null)).isFalse()
        assertThat(canTransmit("")).isFalse()
        assertThat(canTransmit("   ")).isFalse()
        assertThat(canTransmit("KS")).isFalse()
    }

    @Test
    fun tx_button_sends_only_with_a_callsign() {
        assertThat(txButtonAction(transmitting = false, myCall = "KS3CKC")).isEqualTo(TxButtonAction.SEND)
        assertThat(txButtonAction(transmitting = false, myCall = "")).isEqualTo(TxButtonAction.BLOCKED)
        assertThat(txButtonAction(transmitting = false, myCall = "KS")).isEqualTo(TxButtonAction.BLOCKED)
    }

    @Test
    fun tx_button_always_stops_an_over_in_progress() {
        assertThat(txButtonAction(transmitting = true, myCall = "KS3CKC")).isEqualTo(TxButtonAction.STOP)
        assertThat(txButtonAction(transmitting = true, myCall = "")).isEqualTo(TxButtonAction.STOP)
    }

    @Test
    fun the_blocked_hint_points_at_settings() {
        assertThat(SET_CALLSIGN_HINT).isEqualTo("Set your callsign in Settings")
    }

    // ---- settingsSubtitle ----

    @Test
    fun subtitle_shows_the_callsign_and_the_real_version() {
        assertThat(settingsSubtitle("ks3ckc", "0.1.0")).isEqualTo("KS3CKC · CWAF 0.1.0")
    }

    @Test
    fun subtitle_shows_no_callsign_when_none_is_set() {
        assertThat(settingsSubtitle("", "0.1.0")).isEqualTo("CWAF 0.1.0")
        assertThat(settingsSubtitle(null, "0.1.0")).isEqualTo("CWAF 0.1.0")
        assertThat(settingsSubtitle("KS", "0.1.0")).isEqualTo("CWAF 0.1.0")
    }

    // ---- loopbackTestText ----

    @Test
    fun loopback_test_is_signed_with_the_operators_callsign_when_set() {
        assertThat(loopbackTestText("ks3ckc")).isEqualTo("CQ CQ DE KS3CKC K")
    }

    @Test
    fun loopback_test_carries_no_callsign_when_none_is_set() {
        assertThat(loopbackTestText("")).isEqualTo(CwEngine.LOOPBACK_TEST_TEXT)
        assertThat(loopbackTestText(null)).isEqualTo(CwEngine.LOOPBACK_TEST_TEXT)
        // The default must not look like a callsign to our own rules.
        assertThat(CwEngine.LOOPBACK_TEST_TEXT.split(' ').none { isValidCallsign(it) }).isTrue()
    }
}
