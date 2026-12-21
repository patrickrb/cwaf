package radio.ks3ckc.cwaf.ui.cw

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.MutableLiveData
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
 * Renders the Operate, Settings and Log screens (JVM, via Robolectric) to check
 * that their controls are wired to something: the tone can be changed from
 * Operate, the band readout follows the dial, Settings opens its sub-screens,
 * and a logged QSO can be edited and deleted. The rules behind each are covered
 * by the pure-logic tests; these cover the taps.
 *
 * Not covered here: the number-entry dialogs on the CW Mode screen. They are
 * the settings screens' shared dialog, which opens its own window (see
 * [inPlace]); what they save goes through the same [CwAppState.updateMode]
 * calls that [CwAppStateModeTest] covers.
 *
 * The test clock is frozen (autoAdvance = false), as in
 * [CwCallsignScreensTest]: Operate's once-a-second UTC ticker and a focused
 * field's blinking cursor would otherwise keep the test from going idle.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class CwScreensWiringTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private val prefs = InMemoryCwPrefsStore()

    /** No chassis view model: the state every screen gets in a test or preview. */
    private fun newState() = CwAppState(CwEngine(null), NoCallsign, prefs)

    private val logged = CwLogEntry(
        call = "W1AW", band = "20m", timeUtc = "14:05:10",
        rstSent = "599", rstRcvd = "579", exchRcvd = "HIRAM", wpm = 22,
    )

    /**
     * Draws a modal's content in place. A real dialog window never finishes
     * laying out in this environment, which leaves the test waiting forever.
     */
    private val inPlace: ModalHost = { _, content -> content() }

    private var savedBand = 0L

    private companion object {
        const val SETTLE_FRAMES = 30
    }

    @Before
    fun setUp() {
        savedBand = GeneralVariables.band
        composeRule.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() {
        GeneralVariables.band = savedBand
    }

    /**
     * Let a change's effects land. The clock is frozen, so the frames are
     * stepped by hand, and each is followed by an idle pass: composition
     * happens on a frame, layout on the idle pass after it, and only content
     * that has been through both (and a dialog needs several rounds to open or
     * close) is reported as displayed. One long jump of the clock is not
     * enough — it gives the frames but not the layout passes between them.
     */
    private fun settle() = repeat(SETTLE_FRAMES) {
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
    }

    private fun savedPrefs(): CwModePrefs {
        var saved: CwModePrefs? = null
        prefs.load { saved = it }
        return saved!!
    }

    // ---- Operate: tone ----

    @Test
    fun operate_toneSteppers_retuneTheModem() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }
        composeRule.onNodeWithText("TONE 650 Hz").assertIsDisplayed()

        // The tone's steppers come before the speed's in the row.
        composeRule.onAllNodesWithText("+")[0].performClick()
        settle()

        composeRule.onNodeWithText("TONE 660 Hz").assertIsDisplayed()
        assertThat(state.engine.config.toneHz).isEqualTo(660.0)
        assertThat(savedPrefs().toneHz).isEqualTo(660)

        composeRule.onAllNodesWithText("–")[0].performClick()
        composeRule.onAllNodesWithText("–")[0].performClick()
        settle()

        composeRule.onNodeWithText("TONE 640 Hz").assertIsDisplayed()
        assertThat(state.engine.config.toneHz).isEqualTo(640.0)
    }

    @Test
    fun operate_tappingTheWaterfall_tunesToTheFrequencyUnderTheTap() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        // Halfway across a 0..3000 Hz waterfall.
        composeRule.onNodeWithTag(WATERFALL_TEST_TAG)
            .performTouchInput { click(Offset(width * 0.5f, height * 0.5f)) }
        settle()

        composeRule.onNodeWithText("TONE 1500 Hz").assertIsDisplayed()
        assertThat(state.engine.config.toneHz).isEqualTo(1500.0)
        assertThat(savedPrefs().toneHz).isEqualTo(1500)
    }

    @Test
    fun operate_speedSteppers_stillWork_andAreSaved() {
        val state = newState()
        composeRule.setContent { OperateScreen(state) }

        composeRule.onAllNodesWithText("+")[1].performClick()
        settle()

        // Shown twice: the header chip and the stepper's own readout.
        composeRule.onAllNodesWithText("21 WPM").assertCountEquals(2)
        assertThat(state.engine.config.charWpm).isEqualTo(21)
        assertThat(savedPrefs().charWpm).isEqualTo(21)
    }

    // ---- Operate: band ----

    @Test
    fun operate_bandReadout_isTheDialFrequency_notAFixedLabel() {
        GeneralVariables.band = 7_030_000
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithText("7.030 MHz · 40m").assertIsDisplayed()
    }

    @Test
    fun operate_bandReadout_followsABandChange() {
        GeneralVariables.band = 7_030_000
        composeRule.setContent { OperateScreen(newState()) }
        composeRule.onNodeWithText("7.030 MHz · 40m").assertIsDisplayed()

        // What the band picker and the rig's VFO both do: move the dial, then
        // announce it. The announced index is beside the point here.
        GeneralVariables.band = 21_060_000
        GeneralVariables.mutableBandChange.value = GeneralVariables.bandListIndex
        settle()

        composeRule.onNodeWithText("21.060 MHz · 15m").assertIsDisplayed()
    }

    @Test
    fun bandReadout_picksUpTheSavedBand_whenItLoadsAfterTheScreenDrew() {
        val configLoaded = MutableLiveData(false)
        composeRule.setContent { Text(cwBandLabel(rememberDialHz(configLoaded))) }
        composeRule.onNodeWithText(cwBandLabel(savedBand)).assertIsDisplayed()

        // The startup read writes the saved band without announcing a band
        // change; all the chassis says is that the config has loaded.
        GeneralVariables.band = 3_560_000
        configLoaded.value = true
        settle()

        composeRule.onNodeWithText("3.560 MHz · 80m").assertIsDisplayed()
    }

    // ---- Settings ----

    @Test
    fun settings_listsCwMode_withTheCurrentSpeedAndTone() {
        val state = newState().apply { updateMode { it.copy(toneHz = 800) } }
        composeRule.setContent { CwSettingsScreen(state) }

        composeRule.onNodeWithText("CW Mode").assertIsDisplayed()
        composeRule.onNodeWithText("20 WPM · 800 Hz tone").assertIsDisplayed()
        // Radio & Audio drives the rig through the chassis, which this state lacks.
        composeRule.onNodeWithText("Radio & Audio").assertDoesNotExist()
    }

    @Test
    fun settings_tappingCwMode_opensIt_andBackReturnsToTheList() {
        val state = newState()
        composeRule.setContent { CwSettingsScreen(state) }

        composeRule.onNodeWithText("CW Mode").performClick()
        settle()

        composeRule.onNodeWithText("Speed").assertIsDisplayed()
        composeRule.onNodeWithText("Farnsworth spacing").assertIsDisplayed()
        composeRule.onNodeWithText("Tone").assertIsDisplayed()
        composeRule.onNodeWithText("Squelch").assertIsDisplayed()
        composeRule.onNodeWithText("My callsign").assertDoesNotExist()

        // System back must return to the list, not fall through and leave the app.
        composeRule.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()

        composeRule.onNodeWithText("My callsign").assertIsDisplayed()
        composeRule.onNodeWithText("Speed").assertDoesNotExist()
    }

    @Test
    fun cwMode_reset_returnsToTheStandardSettings() {
        val state = newState().apply {
            updateMode { CwModePrefs(charWpm = 30, farnsworthWpm = 12, toneHz = 900, squelch = false) }
        }
        composeRule.setContent { CwModeSettings(state, onBack = {}) }
        composeRule.onNodeWithText("900 Hz").assertIsDisplayed()

        composeRule.onNodeWithText("Reset to standard").performClick()
        settle()

        assertThat(state.mode).isEqualTo(CwModePrefs())
        assertThat(savedPrefs()).isEqualTo(CwModePrefs())
        composeRule.onNodeWithText("650 Hz").assertIsDisplayed()
    }

    // ---- Log ----

    @Test
    fun log_tappingAnEntry_letsItsCallsignBeCorrected() {
        val state = newState().apply { log.add(logged) }
        composeRule.setContent { LogScreen(state, inPlace) }

        composeRule.onNodeWithText("W1AW").performClick()
        settle()
        composeRule.onNodeWithText("Edit QSO").assertIsDisplayed()

        composeRule.onNode(hasSetTextAction() and hasText("W1AW")).performTextReplacement("w1ax")
        settle()
        composeRule.onNodeWithText("Save").performClick()
        settle()

        assertThat(state.log).containsExactly(logged.copy(call = "W1AX"))
        composeRule.onNodeWithText("Edit QSO").assertDoesNotExist()
        composeRule.onNodeWithText("W1AX").assertIsDisplayed()
    }

    @Test
    fun log_cancellingAnEdit_changesNothing() {
        val state = newState().apply { log.add(logged) }
        composeRule.setContent { LogScreen(state, inPlace) }

        composeRule.onNodeWithText("W1AW").performClick()
        settle()
        composeRule.onNode(hasSetTextAction() and hasText("W1AW")).performTextReplacement("K1AF")
        settle()
        composeRule.onNodeWithText("Cancel").performClick()
        settle()

        assertThat(state.log).containsExactly(logged)
    }

    @Test
    fun log_deletingAnEntry_asksFirst_thenRemovesIt() {
        val state = newState().apply { log.addAll(listOf(logged, logged.copy(call = "K1AF"))) }
        composeRule.setContent { LogScreen(state, inPlace) }

        composeRule.onNodeWithText("W1AW").performClick()
        settle()
        composeRule.onNodeWithText("Delete").performClick()
        settle()

        // Nothing is gone until the confirmation is answered.
        composeRule.onNodeWithText("Delete this QSO?").assertIsDisplayed()
        assertThat(state.log).hasSize(2)

        composeRule.onNodeWithText("Delete").performClick()
        settle()

        assertThat(state.log).containsExactly(logged.copy(call = "K1AF"))
        composeRule.onNodeWithText("Delete this QSO?").assertDoesNotExist()
    }

    @Test
    fun log_backingOutOfTheDeleteConfirmation_keepsTheEntry() {
        val state = newState().apply { log.add(logged) }
        composeRule.setContent { LogScreen(state, inPlace) }

        composeRule.onNodeWithText("W1AW").performClick()
        settle()
        composeRule.onNodeWithText("Delete").performClick()
        settle()
        composeRule.onNodeWithText("Cancel").performClick()
        settle()

        assertThat(state.log).containsExactly(logged)
        composeRule.onNodeWithText("Delete this QSO?").assertDoesNotExist()
    }
}
