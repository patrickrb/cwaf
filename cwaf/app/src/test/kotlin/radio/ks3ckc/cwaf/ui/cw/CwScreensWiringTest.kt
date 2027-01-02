package radio.ks3ckc.cwaf.ui.cw

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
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
import radio.ks3ckc.cwaf.cw.CwSquelchMode

/**
 * Renders the Operate, Macros, Settings and Log screens (JVM, via Robolectric)
 * to check that their controls are wired to something: the tone can be changed
 * from Operate, the band readout follows the dial and its steppers move it,
 * holding a macro opens its editor, Settings opens its sub-screens, and a
 * logged QSO can be edited and deleted. The rules behind each are covered by
 * the pure-logic tests; these cover the taps.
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

    /** One of the caption's forms for this dial and tone is on screen (which one depends on the width). */
    private fun assertADialCaptionIsShown(dialHz: Long, toneHz: Int) {
        val shown = dialCaptions(dialHz, toneHz).filter {
            composeRule.onAllNodesWithText(it).fetchSemanticsNodes().isNotEmpty()
        }
        assertThat(shown).hasSize(1)
    }

    @Test
    fun operate_bandReadout_isTheSignalsFrequency_overTheDial() {
        // The dial is on 7.030.00 and the tone is 650 Hz: the signal is on 7.030.65.
        GeneralVariables.band = 7_030_000
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithText("7.030.65").assertIsDisplayed()
        assertADialCaptionIsShown(7_030_000, 650)
        // One thing to a screen reader: band, signal and dial together.
        composeRule.onNodeWithContentDescription("Band, 40m, signal on 7.030.65 MHz, USB dial 7.030.00 MHz")
            .assertIsDisplayed()
    }

    @Test
    fun operate_bandReadout_followsABandChange() {
        GeneralVariables.band = 7_030_000
        composeRule.setContent { OperateScreen(newState()) }
        composeRule.onNodeWithText("7.030.65").assertIsDisplayed()

        // What the band picker and the rig's VFO both do: move the dial, then
        // announce it. The announced index is beside the point here.
        GeneralVariables.band = 21_060_000
        GeneralVariables.mutableBandChange.value = GeneralVariables.bandListIndex
        settle()

        composeRule.onNodeWithText("21.060.65").assertIsDisplayed()
        assertADialCaptionIsShown(21_060_000, 650)
        composeRule.onNodeWithContentDescription("Band, 15m, signal on 21.060.65 MHz, USB dial 21.060.00 MHz")
            .assertIsDisplayed()
    }

    @Test
    fun operate_changingTheTone_movesTheReadout_notTheDial() {
        GeneralVariables.band = 14_060_000
        val tuned = mutableListOf<Long>()
        val state = stateWithDial(tuned)
        composeRule.setContent { OperateScreen(state) }
        composeRule.onNodeWithText("14.060.65").assertIsDisplayed()

        // The tone's steppers come before the speed's in the row: 650 to 660 Hz.
        composeRule.onAllNodesWithText("+")[0].performClick()
        settle()

        composeRule.onNodeWithText("14.060.66").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Band, 20m, signal on 14.060.66 MHz, USB dial 14.060.00 MHz")
            .assertIsDisplayed()
        // Nothing was sent to the rig, and the chassis' dial is where it was.
        assertThat(tuned).isEmpty()
        assertThat(GeneralVariables.band).isEqualTo(14_060_000L)
    }

    @Test
    fun onAirReadout_withRoom_showsTheFullCaption_andWithNone_theShortest() {
        var widthDp by mutableStateOf(300)
        composeRule.setContent { Box(Modifier.width(widthDp.dp)) { OnAirReadout(14_059_350, 650) } }

        composeRule.onNodeWithText("14.060.00").assertIsDisplayed()
        composeRule.onNodeWithText("20m · USB dial 14.059.35").assertIsDisplayed()

        // No form fits in this: the shortest is shown rather than nothing.
        widthDp = 4
        settle()

        composeRule.onAllNodesWithText("20m · USB dial 14.059.35").assertCountEquals(0)
        composeRule.onAllNodesWithText("dial 14.059.35").assertCountEquals(1)
    }

    // ---- Operate: dial steppers ----

    /**
     * A state whose dial steppers tune [tuned] instead of a rig. With
     * [chassisFollows] the tuner also does what the chassis does on a step —
     * move its record of the dial and announce it; without, it is a rig that
     * has not answered yet.
     */
    private fun stateWithDial(tuned: MutableList<Long>, chassisFollows: Boolean = true): CwAppState {
        val stepper = DialStepper(
            tune = { hz ->
                tuned += hz
                if (chassisFollows) {
                    GeneralVariables.band = hz
                    GeneralVariables.mutableBandChange.value = GeneralVariables.bandListIndex
                }
            },
        )
        return CwAppState(CwEngine(null), NoCallsign, prefs, dial = stepper)
    }

    @Test
    fun operate_dialSteppers_moveTheSignalAKilohertzAtATime() {
        // Dial 14.060.00, tone 650 Hz: the signal starts on 14.060.65.
        GeneralVariables.band = 14_060_000
        val tuned = mutableListOf<Long>()
        val state = stateWithDial(tuned)
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performClick()
        settle()

        // The signal goes to the next whole kilohertz; what is tuned is the dial for it.
        assertThat(tuned).containsExactly(14_060_350L)
        composeRule.onNodeWithText("14.061.00").assertIsDisplayed()

        composeRule.onNodeWithContentDescription(DIAL_DOWN_DESCRIPTION).performClick()
        settle()
        composeRule.onNodeWithContentDescription(DIAL_DOWN_DESCRIPTION).performClick()
        settle()

        assertThat(tuned).containsExactly(14_060_350L, 14_059_350L, 14_058_350L).inOrder()
        composeRule.onNodeWithText("14.059.00").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Band, 20m, signal on 14.059.00 MHz, USB dial 14.058.35 MHz")
            .assertIsDisplayed()
    }

    @Test
    fun operate_theSteppers_areNamedForTheFrequency_notTheDial() {
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithContentDescription("Frequency up 1 kHz").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Frequency down 1 kHz").assertIsDisplayed()
    }

    @Test
    fun operate_holdingADialStepper_keepsStepping() {
        GeneralVariables.band = 14_060_000
        val tuned = mutableListOf<Long>()
        val state = stateWithDial(tuned)
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performTouchInput { down(center) }
        // The press itself, the first repeat after the delay, then three more.
        composeRule.mainClock.advanceTimeBy(DIAL_REPEAT_DELAY_MS + 3 * DIAL_REPEAT_INTERVAL_MS + DIAL_REPEAT_INTERVAL_MS / 2)
        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performTouchInput { up() }
        settle()

        assertThat(tuned).containsExactly(14_060_350L, 14_061_350L, 14_062_350L, 14_063_350L, 14_064_350L).inOrder()

        // Letting go stops it.
        composeRule.mainClock.advanceTimeBy(2_000)
        assertThat(tuned).hasSize(5)
    }

    @Test
    fun operate_afterAStep_theReadoutShowsWhatWasAskedFor_untilItSettles() {
        GeneralVariables.band = 14_060_000
        val tuned = mutableListOf<Long>()
        // A rig that has not caught up: the chassis still reports 14.060.
        val state = stateWithDial(tuned, chassisFollows = false)
        composeRule.setContent { OperateScreen(state) }

        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performClick()
        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performClick()
        settle()

        // The second press counted from the first, not from the stale 14.060.
        assertThat(tuned).containsExactly(14_060_350L, 14_061_350L).inOrder()
        composeRule.onNodeWithText("14.062.00").assertIsDisplayed()

        // The hold ends (CwafApp does this on a timer): back to what is reported.
        state.dial!!.settle()
        settle()
        composeRule.onNodeWithText("14.060.65").assertIsDisplayed()
    }

    @Test
    fun operate_withNoChassis_theDialSteppersDoNothing() {
        GeneralVariables.band = 14_060_000
        composeRule.setContent { OperateScreen(newState()) }

        composeRule.onNodeWithContentDescription(DIAL_UP_DESCRIPTION).performClick()
        settle()

        assertThat(GeneralVariables.band).isEqualTo(14_060_000L)
        composeRule.onNodeWithText("14.060.65").assertIsDisplayed()
    }

    @Test
    fun dialHold_settlesTheStepper_afterTheHoldTime() {
        val saved = mutableListOf<Long>()
        val stepper = DialStepper(tune = {}, persist = { saved += it })
        composeRule.setContent { DialHoldEffect(stepper) }
        settle()

        stepper.step(+1, reportedHz = 14_060_000, toneHz = 650)
        settle()
        composeRule.mainClock.advanceTimeBy(DIAL_HOLD_MS - 600)
        assertThat(stepper.commandedHz).isEqualTo(14_060_350L)

        // Another press restarts the hold.
        stepper.step(+1, reportedHz = 14_060_000, toneHz = 650)
        settle()
        composeRule.mainClock.advanceTimeBy(DIAL_HOLD_MS - 600)
        assertThat(stepper.commandedHz).isEqualTo(14_061_350L)
        assertThat(saved).isEmpty()

        composeRule.mainClock.advanceTimeBy(1_000)
        composeRule.waitForIdle()

        assertThat(stepper.commandedHz).isNull()
        // What is saved is the dial, as the chassis reads it back at startup.
        assertThat(saved).containsExactly(14_061_350L)
    }

    // ---- Operate: receive chip ----

    @Test
    fun operate_whenNotListening_theChipSaysIdle() {
        composeRule.setContent { OperateScreen(newState()) }
        composeRule.onNodeWithText("IDLE").assertIsDisplayed()
    }

    // ---- Macros: hold to edit ----

    /** A macro store that shows what was saved. */
    private class RecordingMacroStore : CwMacroStore {
        var saved: List<CwMacro>? = null

        override fun load(onLoaded: (List<CwMacro>) -> Unit) = onLoaded(DEFAULT_CW_MACROS)

        override fun save(macros: List<CwMacro>) {
            saved = macros
        }
    }

    private val cqText = DEFAULT_CW_MACROS[0].text

    @Test
    fun operate_tappingAMacro_loadsIt_andOpensNoEditor() {
        val state = newState()
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("QRZ").performClick()
        settle()

        assertThat(state.txPreview).isEqualTo("QRZ DE {MYCALL} K")
        assertThat(state.editingMacro).isNull()
        composeRule.onNodeWithText("Edit macro F7").assertDoesNotExist()
    }

    @Test
    fun operate_holdingAMacro_opensItsEditor_andTheEditIsSavedAndUsed() {
        val store = RecordingMacroStore()
        val state = CwAppState(CwEngine(null), NoCallsign, prefs, macroStore = store)
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("CQ").performTouchInput { longClick() }
        settle()

        composeRule.onNodeWithText("Edit macro F1").assertIsDisplayed()
        // Holding edits; it does not also load the macro into the keyer.
        assertThat(state.txPreview).isEmpty()

        composeRule.onNode(hasSetTextAction() and hasText(cqText)).performTextReplacement("cq test de {MYCALL} k")
        settle()
        composeRule.onNodeWithText("Save").performClick()
        settle()

        val edited = CwMacro("CQ", "F1", "CQ TEST DE {MYCALL} K")
        assertThat(state.macros[0]).isEqualTo(edited)
        assertThat(store.saved?.get(0)).isEqualTo(edited)
        composeRule.onNodeWithText("Edit macro F1").assertDoesNotExist()

        composeRule.onNodeWithText("CQ").performClick()
        settle()
        assertThat(state.txPreview).isEqualTo("CQ TEST DE {MYCALL} K")
    }

    @Test
    fun macroEditor_renamingAMacro_renamesItsButton() {
        val state = newState()
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("AGN").performTouchInput { longClick() }
        settle()
        composeRule.onNode(hasSetTextAction() and hasText("AGN")).performTextReplacement("rpt")
        settle()
        composeRule.onNodeWithText("Save").performClick()
        settle()

        composeRule.onNodeWithText("RPT").assertIsDisplayed()
        composeRule.onNodeWithText("AGN").assertDoesNotExist()
    }

    @Test
    fun macroEditor_cancel_changesNothing() {
        val store = RecordingMacroStore()
        val state = CwAppState(CwEngine(null), NoCallsign, prefs, macroStore = store)
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("CQ").performTouchInput { longClick() }
        settle()
        composeRule.onNode(hasSetTextAction() and hasText(cqText)).performTextReplacement("SOMETHING ELSE")
        settle()
        composeRule.onNodeWithText("Cancel").performClick()
        settle()

        assertThat(state.macros).isEqualTo(DEFAULT_CW_MACROS)
        assertThat(store.saved).isNull()
        composeRule.onNodeWithText("Edit macro F1").assertDoesNotExist()
    }

    @Test
    fun macroEditor_anEmptyMacro_cannotBeSaved() {
        val state = newState()
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("CQ").performTouchInput { longClick() }
        settle()
        composeRule.onNode(hasSetTextAction() and hasText(cqText)).performTextReplacement("   ")
        settle()
        composeRule.onNodeWithText("Save").performClick()
        settle()

        // Still open, nothing changed.
        composeRule.onNodeWithText("Edit macro F1").assertIsDisplayed()
        assertThat(state.macros).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun macroEditor_default_putsTheOriginalBack_onceSaved() {
        val state = newState().apply { updateMacro(0, CwMacro("MINE", "F1", "MY OWN CQ")) }
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("MINE").performTouchInput { longClick() }
        settle()
        composeRule.onNodeWithText("Default").performClick()
        settle()

        // Only the fields have changed so far.
        assertThat(state.macros[0].name).isEqualTo("MINE")
        composeRule.onNode(hasSetTextAction() and hasText(cqText)).assertIsDisplayed()

        composeRule.onNodeWithText("Save").performClick()
        settle()
        assertThat(state.macros).isEqualTo(DEFAULT_CW_MACROS)
    }

    @Test
    fun macroEditor_showsWhatTheMacroWouldSendNow() {
        val state = newState().apply { call = "K1ABC" }
        composeRule.setContent {
            OperateScreen(state)
            MacroEditor(state, inPlace)
        }

        composeRule.onNodeWithText("73").performTouchInput { longClick() }
        settle()

        composeRule.onNodeWithText("Sends: K1ABC TU GL 73 <SK>").assertIsDisplayed()
    }

    @Test
    fun macrosScreen_tappingARow_loadsIt_andHoldingOneOpensTheEditor() {
        val state = newState()
        composeRule.setContent {
            MacrosScreen(state)
            MacroEditor(state, inPlace)
        }
        composeRule.onNodeWithText(MACROS_SUBTITLE).assertIsDisplayed()

        composeRule.onNodeWithText("ANS").performClick()
        settle()
        assertThat(state.txPreview).isEqualTo("… DE {MYCALL} {MYCALL} K")
        assertThat(state.editingMacro).isNull()

        composeRule.onNodeWithText("ANS").performTouchInput { longClick() }
        settle()
        assertThat(state.editingMacro).isEqualTo(1)
        composeRule.onNodeWithText("Edit macro F2").assertIsDisplayed()
    }

    @Test
    fun bandReadout_picksUpTheSavedBand_whenItLoadsAfterTheScreenDrew() {
        val configLoaded = MutableLiveData(false)
        composeRule.setContent { Text(radioFrequencyLabel(rememberDialHz(configLoaded))) }
        composeRule.onNodeWithText(radioFrequencyLabel(savedBand)).assertIsDisplayed()

        // The startup read writes the saved band without announcing a band
        // change; all the chassis says is that the config has loaded.
        GeneralVariables.band = 3_560_000
        configLoaded.value = true
        settle()

        composeRule.onNodeWithText("3.560.00").assertIsDisplayed()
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
    fun settings_privacyPolicy_opensThePolicyPage() {
        val opened = mutableListOf<String>()
        val handler = object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) {
                opened += uri
                throw IllegalArgumentException("no browser") // must not crash the screen
            }
        }
        val state = newState()
        composeRule.setContent {
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.compose.ui.platform.LocalUriHandler provides handler,
            ) { CwSettingsScreen(state) }
        }

        composeRule.onNodeWithText("Privacy policy").performClick()
        settle()

        assertThat(opened).containsExactly("https://cwaf.app/privacy")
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
            updateMode {
                CwModePrefs(charWpm = 30, farnsworthWpm = 12, toneHz = 900, squelchMode = CwSquelchMode.MANUAL)
            }
        }
        composeRule.setContent { CwModeSettings(state, onBack = {}) }
        composeRule.onNodeWithText("900 Hz").assertIsDisplayed()

        composeRule.onNodeWithText("Reset to standard").performClick()
        settle()

        assertThat(state.mode).isEqualTo(CwModePrefs())
        assertThat(savedPrefs()).isEqualTo(CwModePrefs())
        composeRule.onNodeWithText("650 Hz").assertIsDisplayed()
        composeRule.onNodeWithText("Automatic").assertIsDisplayed()
    }

    @Test
    fun cwMode_automaticSquelch_hasNothingToAdjust() {
        composeRule.setContent { CwModeSettings(newState(), onBack = {}) }

        composeRule.onNodeWithText("Automatic").assertIsDisplayed()
        composeRule.onNodeWithText(squelchModeDescription(CwSquelchMode.AUTO)).assertExists()
        composeRule.onNodeWithText("Open above noise").assertDoesNotExist()
        composeRule.onNodeWithText("Open above level").assertDoesNotExist()
        // The engine in a test is not listening, so there is no live reading.
        composeRule.onNodeWithText("Not listening").assertExists()
    }

    @Test
    fun cwMode_semiAutomaticSquelch_showsItsMargin() {
        val state = newState().apply {
            updateMode { it.copy(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6) }
        }
        composeRule.setContent { CwModeSettings(state, onBack = {}) }

        composeRule.onNodeWithText("Semi-automatic").assertExists()
        composeRule.onNodeWithText("Open above noise").assertExists()
        composeRule.onNodeWithText("+6 dB").assertExists()
        composeRule.onNodeWithText("Open above level").assertDoesNotExist()
    }

    @Test
    fun cwMode_manualSquelch_showsItsLevel() {
        val state = newState().apply {
            updateMode { it.copy(squelchMode = CwSquelchMode.MANUAL, squelchLevelDb = -55) }
        }
        composeRule.setContent { CwModeSettings(state, onBack = {}) }

        composeRule.onNodeWithText("Manual").assertExists()
        composeRule.onNodeWithText("Open above level").assertExists()
        composeRule.onNodeWithText("−55 dB").assertExists()
        composeRule.onNodeWithText("Open above noise").assertDoesNotExist()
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
    fun log_offersTheExport_onlyOnceThereIsSomethingInIt() {
        val state = newState()
        composeRule.setContent { LogScreen(state, inPlace) }
        composeRule.onNodeWithText("Save ADIF file").assertDoesNotExist()

        state.addLogEntry(logged)
        settle()

        composeRule.onNodeWithText("Save ADIF file").assertIsDisplayed()
        composeRule.onNodeWithText("Share").assertIsDisplayed()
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
