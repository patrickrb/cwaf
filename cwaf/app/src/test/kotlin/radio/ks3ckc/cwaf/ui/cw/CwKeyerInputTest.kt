package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.k1af.ft8af.GeneralVariables
import org.junit.After
import org.junit.Before
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.cw.Morse

/**
 * The rules of Operate's keyer field: what [keyerText] and [keyerEdit] let
 * into it, when its × shows, and what the keyboard's Send key does. The field
 * itself is exercised by [CwOperateTextTest].
 */
class CwKeyerInputTest {

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private var savedSharedCallsign: String? = null

    @Before
    fun setUp() {
        savedSharedCallsign = GeneralVariables.myCallsign
        GeneralVariables.myCallsign = ""
    }

    @After
    fun tearDown() {
        GeneralVariables.myCallsign = savedSharedCallsign
    }

    private fun newState() = CwAppState(CwEngine(null), NoCallsign)

    // ---- what the field holds ----

    @Test
    fun text_isUpperCased() {
        assertThat(keyerText("cq de w1aw k")).isEqualTo("CQ DE W1AW K")
    }

    @Test
    fun text_keepsEverythingMorseHasACodeFor() {
        val everything = Morse.TABLE.keys.joinToString("")
        assertThat(keyerText(everything)).isEqualTo(everything)
    }

    @Test
    fun text_dropsWhatMorseHasNoCodeFor() {
        assertThat(keyerText("UR 5#9* ~TU^")).isEqualTo("UR 59 TU")
        // Accented letters and symbols from another keyboard, and the "…" a
        // macro shows where the other station's call is missing.
        assertThat(keyerText("CAFÉ … 73 ☺")).isEqualTo("CAF 73 ")
        // An upper case that is more than one letter long is not sent either.
        assertThat(keyerText("straße")).isEqualTo("STRAE")
    }

    @Test
    fun text_isAlwaysSomethingTheKeyerSendsInFull() {
        val typed = "Hello, World! <AR> {CALL} #1 100% \u00e9t\u00e9 \u2026 @home; \"quoted\" a_b $5"
        val unsendable = keyerText(typed).filter { it != ' ' && it !in "{}<>" && Morse.encode(it) == null }
        assertWithMessage("characters left in the field that the keyer would skip").that(unsendable).isEmpty()
    }

    @Test
    fun text_keepsTheBracketsOfTokensAndProsigns() {
        assertThat(keyerText("{call} de {mycall} <sk>")).isEqualTo("{CALL} DE {MYCALL} <SK>")
    }

    @Test
    fun text_isOneLine_singleSpaced_withNoSpaceInFront() {
        assertThat(keyerText("  CQ   CQ\tDE\nW1AW")).isEqualTo("CQ CQ DE W1AW")
        assertThat(keyerText("   ")).isEmpty()
    }

    @Test
    fun text_mayEndInOneSpace_soTheNextWordCanBeTyped() {
        assertThat(keyerText("CQ ")).isEqualTo("CQ ")
        assertThat(keyerText("CQ   ")).isEqualTo("CQ ")
    }

    @Test
    fun text_aDroppedCharacterDoesNotLeaveADoubleSpace() {
        assertThat(keyerText("A # B")).isEqualTo("A B")
    }

    // ---- an edit ----

    @Test
    fun edit_typingAtTheEnd_leavesTheCursorAtTheEnd() {
        assertThat(keyerEdit("CQ", "CQ d", 4)).isEqualTo(KeyerEdit("CQ D", 4))
    }

    @Test
    fun edit_typingInTheMiddle_leavesTheCursorWhereItWas() {
        assertThat(keyerEdit("CQ TEST", "CQ xTEST", 4)).isEqualTo(KeyerEdit("CQ XTEST", 4))
    }

    @Test
    fun edit_aDroppedCharacter_doesNotMoveTheCursorOn() {
        // "#" typed between A and B: gone, and the cursor is still between them.
        assertThat(keyerEdit("AB", "A#B", 2)).isEqualTo(KeyerEdit("AB", 1))
    }

    @Test
    fun edit_theCursorCountsOnlyWhatWasKeptBeforeIt() {
        // Two leading spaces and a tab collapse away ahead of the cursor.
        assertThat(keyerEdit("", "  cq\t\tde", 6)).isEqualTo(KeyerEdit("CQ DE", 3))
    }

    @Test
    fun edit_aPaste_isTidiedWhole() {
        val pasted = "  cq cq\nde   w1aw  "
        assertThat(keyerEdit("", pasted, pasted.length)).isEqualTo(KeyerEdit("CQ CQ DE W1AW ", 14))
    }

    @Test
    fun edit_deleting_isAlwaysAllowed() {
        assertThat(keyerEdit("CQ TEST", "CQ TES", 6)).isEqualTo(KeyerEdit("CQ TES", 6))
        assertThat(keyerEdit("CQ", "", 0)).isEqualTo(KeyerEdit("", 0))
    }

    @Test
    fun edit_aCursorOutsideTheText_isBroughtInside() {
        assertThat(keyerEdit("", "CQ", 99)).isEqualTo(KeyerEdit("CQ", 2))
        assertThat(keyerEdit("", "CQ", -1)).isEqualTo(KeyerEdit("CQ", 0))
    }

    // ---- the length limit ----

    @Test
    fun edit_theFieldFillsExactlyToTheLimit() {
        val almost = "E".repeat(KEYER_TEXT_MAX - 1)
        val full = almost + "E"
        assertThat(keyerEdit(almost, full, full.length)).isEqualTo(KeyerEdit(full, KEYER_TEXT_MAX))
    }

    @Test
    fun edit_typingPastTheLimit_addsNothing() {
        val full = "E".repeat(KEYER_TEXT_MAX)
        assertThat(keyerEdit(full, full + "T", full.length + 1)).isEqualTo(KeyerEdit(full, KEYER_TEXT_MAX))
    }

    @Test
    fun edit_aLongPaste_isCutToTheLimit() {
        val page = "CQ ".repeat(500)
        val edit = keyerEdit("", page, page.length)!!
        assertThat(edit.text).hasLength(KEYER_TEXT_MAX)
        assertThat(edit.text).isEqualTo(keyerText(page).take(KEYER_TEXT_MAX))
        assertThat(edit.cursor).isEqualTo(KEYER_TEXT_MAX)
    }

    @Test
    fun edit_insertingIntoAFullField_isRefused_ratherThanLosingItsEnd() {
        val full = "E".repeat(KEYER_TEXT_MAX - 1) + "K"
        assertThat(keyerEdit(full, "T$full", 1)).isNull()
    }

    @Test
    fun edit_aLongerMessageLoadedByAMacro_canBeChangedButNotGrown() {
        val long = "W".repeat(KEYER_TEXT_MAX + 30)
        // Shorter, or the same length: fine.
        assertThat(keyerEdit(long, long.dropLast(1), long.length - 1)?.text).hasLength(long.length - 1)
        assertThat(keyerEdit(long, "K" + long.drop(1), 1)?.text).isEqualTo("K" + long.drop(1))
        // Longer: nothing is added at the end, and nothing may be inserted.
        assertThat(keyerEdit(long, long + "K", long.length + 1)).isEqualTo(KeyerEdit(long, long.length))
        assertThat(keyerEdit(long, "K$long", 1)).isNull()
    }

    // ---- the × ----

    @Test
    fun clear_showsWhenThereIsAMessage_andNoOverIsOnTheAir() {
        assertThat(keyerClearShown("CQ", transmitting = false)).isTrue()
        assertThat(keyerClearShown("", transmitting = false)).isFalse()
        assertThat(keyerClearShown("CQ", transmitting = true)).isFalse()
    }

    // ---- the keyboard's Send key ----

    @Test
    fun keyboardSend_isBlockedWithoutACallsign_likeTheTxButton() {
        val state = newState().apply { txPreview = "CQ TEST DE {MYCALL} K" }

        assertThat(state.pressKeyboardSend(transmitting = false)).isEqualTo(TxButtonAction.BLOCKED)
        assertThat(state.txPreview).isEqualTo("CQ TEST DE {MYCALL} K")
    }

    @Test
    fun keyboardSend_sendsWhatTheTxButtonWould_variablesFilledIn() {
        val state = newState().apply {
            updateMyCall("KS3CKC")
            call = "W1AW"
            txPreview = "{CALL} DE {MYCALL} UR {RST} K"
        }

        assertThat(state.pressKeyboardSend(transmitting = false)).isEqualTo(TxButtonAction.SEND)
        assertThat(state.txPreview).isEqualTo("W1AW DE KS3CKC UR 599 K")
    }

    @Test
    fun keyboardSend_neverStopsAnOver() {
        val state = newState().apply {
            updateMyCall("KS3CKC")
            txPreview = "{MYCALL} TEST"
        }

        // The TX button would answer STOP here.
        assertThat(state.pressKeyboardSend(transmitting = true)).isNull()
        assertThat(state.txPreview).isEqualTo("{MYCALL} TEST")
    }
}
