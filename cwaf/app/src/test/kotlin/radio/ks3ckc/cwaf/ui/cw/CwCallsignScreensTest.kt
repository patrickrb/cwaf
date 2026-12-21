package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.BuildConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * Renders the two screens the callsign touches (JVM, via Robolectric) to check
 * the wiring the pure-logic tests cannot: the Settings field shows, edits and
 * saves the callsign, and Operate blocks TX — and says why — until one is set.
 *
 * The test clock is frozen (autoAdvance = false): Operate runs a once-a-second
 * UTC ticker and a focused text field blinks its cursor, either of which would
 * keep waitForIdle spinning.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class CwCallsignScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class MemoryStore(var saved: String = "") : CallsignStore {
        val saves = mutableListOf<String>()

        override fun load(onLoaded: (String) -> Unit) = onLoaded(saved)

        override fun save(callsign: String) {
            saves.add(callsign)
            saved = callsign
        }
    }

    private fun stateWith(store: CallsignStore) =
        CwAppState(CwEngine(null), store).apply { loadMyCall() }

    private val version = "CWAF ${BuildConfig.VERSION_NAME}"

    // ---- Settings ----

    @Test
    fun settings_showsCallsignAsUnset_andNoCallsignInSubtitle() {
        val state = stateWith(MemoryStore())
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { CwSettingsScreen(state) }

        composeRule.onNodeWithText("My callsign").assertIsDisplayed()
        composeRule.onNodeWithText("Not set").assertIsDisplayed()
        composeRule.onNodeWithText(callsignHelp(CallsignStatus.UNSET)).assertIsDisplayed()
        // The subtitle is the version alone — the real one, not a hard-coded "1.0".
        composeRule.onNodeWithText(version).assertIsDisplayed()
    }

    @Test
    fun settings_showsSavedCallsign_inFieldAndSubtitle() {
        val state = stateWith(MemoryStore(saved = "KS3CKC"))
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { CwSettingsScreen(state) }

        composeRule.onNodeWithText("KS3CKC").assertIsDisplayed()
        composeRule.onNodeWithText("KS3CKC · $version").assertIsDisplayed()
        composeRule.onNodeWithText("Not set").assertDoesNotExist()
    }

    @Test
    fun settings_typingACallsign_normalisesAndSavesIt() {
        val store = MemoryStore()
        val state = stateWith(store)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { CwSettingsScreen(state) }

        composeRule.onNode(hasSetTextAction()).performTextInput("ks3ckc")
        composeRule.mainClock.advanceTimeByFrame()

        assertThat(state.myCall).isEqualTo("KS3CKC")
        assertThat(store.saved).isEqualTo("KS3CKC")
        composeRule.onNodeWithText("KS3CKC · $version").assertIsDisplayed()
    }

    // ---- Operate ----

    @Test
    fun operate_withoutCallsign_disablesTxAndShowsTheHint() {
        val state = stateWith(MemoryStore())
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithText(SET_CALLSIGN_HINT).assertIsDisplayed()
        composeRule.onNodeWithText("TX").assertIsNotEnabled()
    }

    @Test
    fun operate_withCallsign_enablesTxAndHidesTheHint() {
        val state = stateWith(MemoryStore(saved = "KS3CKC"))
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithText(SET_CALLSIGN_HINT).assertDoesNotExist()
        composeRule.onNodeWithText("TX").assertIsEnabled()
    }
}
