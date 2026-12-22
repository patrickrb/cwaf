package radio.ks3ckc.cwaf.ui.cw

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.GeneralVariables
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * Renders Operate (JVM, via Robolectric) to check the two text controls are
 * wired up: CLEAR empties the RX pane, and the keyer is a field whose text is
 * what TX sends — typed, or loaded by a macro and changed. The rules for what
 * the field accepts are covered by [CwKeyerInputTest]; these cover the taps
 * and the typing.
 *
 * The test clock is frozen, as in [CwScreensWiringTest]: Operate's UTC ticker
 * and a focused field's blinking cursor would otherwise keep the test from
 * going idle.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class CwOperateTextTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private fun newState(myCall: String = "") =
        CwAppState(CwEngine(null), NoCallsign).apply { if (myCall.isNotEmpty()) updateMyCall(myCall) }

    private var savedSharedCallsign: String? = null

    private companion object {
        const val SETTLE_FRAMES = 30
        const val RX_HINT_START = "Listening for CW"
    }

    @Before
    fun setUp() {
        savedSharedCallsign = GeneralVariables.myCallsign
        GeneralVariables.myCallsign = ""
        composeRule.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() {
        GeneralVariables.myCallsign = savedSharedCallsign
    }

    /** Step the frozen clock and let each frame lay out; see [CwScreensWiringTest]. */
    private fun settle() = repeat(SETTLE_FRAMES) {
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }

    private fun keyerField() = composeRule.onNodeWithContentDescription(KEYER_FIELD_DESCRIPTION)

    // ---- RX pane: CLEAR ----

    @Test
    fun rx_withNothingReceived_offersNothingToClear() {
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithText(RX_HINT_START, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText(RX_PANE_LABEL).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(RX_CLEAR_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun rx_clear_emptiesThePane_andThenGoesAway() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        state.engine.injectLoopbackTest("CQ TEST")
        settle()
        assertThat(state.engine.rxText).isNotEmpty()
        composeRule.onNodeWithText(RX_HINT_START, substring = true).assertDoesNotExist()

        composeRule.onNodeWithContentDescription(RX_CLEAR_DESCRIPTION).assertIsDisplayed().performClick()
        settle()

        assertThat(state.engine.rxText).isEmpty()
        composeRule.onNodeWithText(RX_HINT_START, substring = true).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(RX_CLEAR_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun rx_clear_leavesTheKeyerAlone() {
        val state = newState().apply { txPreview = "CQ TEST" }
        composeRule.setContent { OperateScreen(state) }
        state.engine.injectLoopbackTest("CQ TEST")
        settle()

        composeRule.onNodeWithContentDescription(RX_CLEAR_DESCRIPTION).performClick()
        settle()

        assertThat(state.txPreview).isEqualTo("CQ TEST")
    }

    // ---- keyer: typing ----

    @Test
    fun keyer_empty_saysWhatItIsFor() {
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithText(KEYER_PLACEHOLDER).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(KEYER_CLEAR_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun keyer_typing_putsTheMessageInTheBuffer_inUpperCase() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        keyerField().performTextInput("cq test")
        settle()

        assertThat(state.txPreview).isEqualTo("CQ TEST")
        composeRule.onNodeWithText("CQ TEST").assertIsDisplayed()
        composeRule.onNodeWithText(KEYER_PLACEHOLDER).assertDoesNotExist()
    }

    @Test
    fun keyer_typingGoesOnFromWhereItLeftOff() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        keyerField().performTextInput("ur ")
        settle()
        keyerField().performTextInput("599")
        settle()

        assertThat(state.txPreview).isEqualTo("UR 599")
    }

    @Test
    fun keyer_dropsWhatCannotBeKeyed_asItIsTyped() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        keyerField().performTextReplacement("ur 5#9 ~tu")
        settle()

        assertThat(state.txPreview).isEqualTo("UR 59 TU")
        composeRule.onNodeWithText("UR 59 TU").assertIsDisplayed()
    }

    @Test
    fun keyer_aMacroLoadsIntoTheField_whereItCanBeChanged() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithText("QRZ").performClick()
        settle()
        composeRule.onNodeWithText("QRZ DE {MYCALL} K").assertIsDisplayed()

        // Typing carries on from the end of what the macro loaded.
        keyerField().performTextInput(" k")
        settle()
        assertThat(state.txPreview).isEqualTo("QRZ DE {MYCALL} K K")

        keyerField().performTextReplacement("qrz? de {mycall}")
        settle()
        assertThat(state.txPreview).isEqualTo("QRZ? DE {MYCALL}")
    }

    @Test
    fun keyer_theCross_emptiesTheField() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }
        keyerField().performTextInput("cq test")
        settle()

        composeRule.onNodeWithContentDescription(KEYER_CLEAR_DESCRIPTION).assertIsDisplayed().performClick()
        settle()

        assertThat(state.txPreview).isEmpty()
        composeRule.onNodeWithText(KEYER_PLACEHOLDER).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(KEYER_CLEAR_DESCRIPTION).assertDoesNotExist()

        // And the field starts afresh, not from the message that was cleared.
        keyerField().performTextInput("73")
        settle()
        assertThat(state.txPreview).isEqualTo("73")
    }

    // ---- keyer: sending ----

    @Test
    fun keyer_theTxButton_sendsWhatWasTyped() {
        val state = newState(myCall = "KS3CKC")
        composeRule.setContent { OperateScreen(state) }
        keyerField().performTextInput("{mycall} test")
        settle()

        composeRule.onNodeWithText("TX").performClick()
        settle()

        // Sending fills the variables in, in the field too: it shows what was keyed.
        assertThat(state.txPreview).isEqualTo("KS3CKC TEST")
        composeRule.onNodeWithText("KS3CKC TEST").assertIsDisplayed()
    }

    @Test
    fun keyer_theKeyboardsSendKey_sendsLikeTheTxButton() {
        val state = newState(myCall = "KS3CKC")
        composeRule.setContent { OperateScreen(state) }
        keyerField().performTextInput("{mycall} test")
        settle()

        keyerField().performImeAction()
        settle()

        assertThat(state.txPreview).isEqualTo("KS3CKC TEST")
    }

    @Test
    fun keyer_theKeyboardsSendKey_isBlockedWithoutACallsign_likeTheTxButton() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }
        keyerField().performTextInput("{mycall} test")
        settle()

        keyerField().performImeAction()
        settle()

        assertThat(state.txPreview).isEqualTo("{MYCALL} TEST")
        composeRule.onNodeWithText(SET_CALLSIGN_HINT).assertIsDisplayed()
    }

    // ---- keyer: during an over ----

    @Test
    fun keyer_duringAnOver_showsWhatIsBeingKeyed_andCannotBeChanged() {
        val state = newState().apply { txPreview = "CQ CQ DE KS3CKC K" }
        composeRule.setContent { KeyerRow(state, transmitting = true) }

        composeRule.onNodeWithText("TX").assertIsDisplayed()
        composeRule.onNodeWithText("CQ CQ DE KS3CKC K").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
        composeRule.onNodeWithContentDescription(KEYER_CLEAR_DESCRIPTION).assertDoesNotExist()
    }

    @Test
    fun keyer_betweenOvers_isLabelledKeyer_andCanBeChanged() {
        val state = newState().apply { txPreview = "CQ CQ DE KS3CKC K" }
        composeRule.setContent { KeyerRow(state, transmitting = false) }

        composeRule.onNodeWithText("KEYER").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(KEYER_CLEAR_DESCRIPTION).assertIsDisplayed()
    }
}
