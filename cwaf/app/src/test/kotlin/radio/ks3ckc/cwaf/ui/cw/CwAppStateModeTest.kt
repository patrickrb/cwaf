package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.cw.CwSquelchMode

/**
 * Covers how [CwAppState] loads and changes the CW settings (speed, tone, …):
 * every change must reach the live modem and the store, and the saved settings
 * arriving late from the database must not undo a change already made.
 *
 * The engine is built with no recorder and no TX backend, so nothing here
 * touches audio or the rig.
 */
class CwAppStateModeTest {

    private class FakePrefsStore(var saved: CwModePrefs = CwModePrefs()) : CwPrefsStore {
        val saves = mutableListOf<CwModePrefs>()
        private val pendingLoads = mutableListOf<(CwModePrefs) -> Unit>()

        /** When false, loads wait until [deliverLoads] — a slow database. */
        var answerImmediately = true

        override fun load(onLoaded: (CwModePrefs) -> Unit) {
            if (answerImmediately) onLoaded(saved) else pendingLoads.add(onLoaded)
        }

        override fun save(prefs: CwModePrefs) {
            saves.add(prefs)
            saved = prefs
        }

        fun deliverLoads() {
            val loads = pendingLoads.toList()
            pendingLoads.clear()
            loads.forEach { it(saved) }
        }
    }

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private fun stateWith(store: CwPrefsStore) = CwAppState(CwEngine(null), NoCallsign, store)

    @Test
    fun aNewState_runsTheDefaults() {
        val state = stateWith(FakePrefsStore())
        assertThat(state.mode).isEqualTo(CwModePrefs())
        assertThat(state.engine.config.toneHz).isEqualTo(650.0)
    }

    @Test
    fun theStatesTone_isTheToneTheModemKeys_inWholeHertz() {
        // How far above the dial the signal is: the Operate readout, a band
        // pick and the dial steppers all go by it.
        val state = stateWith(FakePrefsStore())
        assertThat(state.toneHz).isEqualTo(650)

        state.updateMode { it.copy(toneHz = 800) }

        assertThat(state.toneHz).isEqualTo(800)
        assertThat(state.engine.config.toneHz).isEqualTo(800.0)
    }

    // ---- changing a setting ----

    @Test
    fun changingTheTone_retunesTheModem_andIsSaved() {
        val store = FakePrefsStore()
        val state = stateWith(store)

        state.updateMode { it.copy(toneHz = 800) }

        assertThat(state.mode.toneHz).isEqualTo(800)
        // The decoder and the keyer both read engine.config.
        assertThat(state.engine.config.toneHz).isEqualTo(800.0)
        assertThat(store.saves).containsExactly(CwModePrefs(toneHz = 800))
    }

    @Test
    fun changingTheSpeed_reachesTheModem_andIsSaved() {
        val store = FakePrefsStore()
        val state = stateWith(store)

        state.updateMode { it.withSpeed(28) }

        assertThat(state.engine.config.charWpm).isEqualTo(28)
        assertThat(state.engine.config.farnsworthWpm).isEqualTo(28)
        assertThat(store.saved).isEqualTo(CwModePrefs(charWpm = 28, farnsworthWpm = 28))
    }

    @Test
    fun turningSquelchOff_reachesTheModem() {
        val state = stateWith(FakePrefsStore())
        state.updateMode { it.copy(squelchMode = CwSquelchMode.OFF) }
        assertThat(state.engine.config.squelchMode).isEqualTo(CwSquelchMode.OFF)
    }

    @Test
    fun theSemiAutomaticMargin_reachesTheModem_andIsSaved() {
        val store = FakePrefsStore()
        val state = stateWith(store)

        state.updateMode { it.copy(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6) }

        assertThat(state.engine.config.squelchMode).isEqualTo(CwSquelchMode.SEMI)
        assertThat(state.engine.config.squelchOpenMarginDb).isEqualTo(6.0)
        assertThat(store.saved).isEqualTo(CwModePrefs(squelchMode = CwSquelchMode.SEMI, squelchMarginDb = 6))
    }

    @Test
    fun theManualLevel_reachesTheModem() {
        val state = stateWith(FakePrefsStore())

        state.updateMode { it.copy(squelchMode = CwSquelchMode.MANUAL, squelchLevelDb = -55) }

        assertThat(state.engine.config.squelchMode).isEqualTo(CwSquelchMode.MANUAL)
        assertThat(state.engine.config.squelchLevelDb).isEqualTo(-55.0)
    }

    @Test
    fun aChangeOutOfRange_isHeldInRange() {
        val store = FakePrefsStore()
        val state = stateWith(store)

        state.updateMode { it.copy(toneHz = 50_000) }

        assertThat(state.mode.toneHz).isEqualTo(CwModePrefs.MAX_TONE_HZ)
        assertThat(state.engine.config.toneHz).isEqualTo(CwModePrefs.MAX_TONE_HZ.toDouble())
        assertThat(store.saved.toneHz).isEqualTo(CwModePrefs.MAX_TONE_HZ)
    }

    @Test
    fun steppingPastTheToneLimit_changesNothing_andSavesNothing() {
        val store = FakePrefsStore(CwModePrefs(toneHz = CwModePrefs.MIN_TONE_HZ))
        val state = stateWith(store).apply { loadMode() }

        state.updateMode { it.copy(toneHz = it.toneHz - CwModePrefs.TONE_STEP_HZ) }

        assertThat(state.mode.toneHz).isEqualTo(CwModePrefs.MIN_TONE_HZ)
        assertThat(store.saves).isEmpty()
    }

    @Test
    fun aChangeThatChangesNothing_isNotSaved() {
        val store = FakePrefsStore()
        val state = stateWith(store)
        state.updateMode { it }
        assertThat(store.saves).isEmpty()
    }

    @Test
    fun changesBuildOnEachOther() {
        val state = stateWith(FakePrefsStore())
        repeat(3) { state.updateMode { it.copy(toneHz = it.toneHz + CwModePrefs.TONE_STEP_HZ) } }
        assertThat(state.mode.toneHz).isEqualTo(680)
        assertThat(state.engine.config.toneHz).isEqualTo(680.0)
    }

    // ---- loading what was saved ----

    @Test
    fun savedSettings_areAppliedToTheModem_onLoad() {
        val saved = CwModePrefs(charWpm = 15, farnsworthWpm = 10, toneHz = 720, squelchMode = CwSquelchMode.OFF)
        val state = stateWith(FakePrefsStore(saved)).apply { loadMode() }

        assertThat(state.mode).isEqualTo(saved)
        val config = state.engine.config
        assertThat(config.charWpm).isEqualTo(15)
        assertThat(config.farnsworthWpm).isEqualTo(10)
        assertThat(config.toneHz).isEqualTo(720.0)
        assertThat(config.squelchMode).isEqualTo(CwSquelchMode.OFF)
    }

    @Test
    fun loadingDoesNotWriteBack() {
        val store = FakePrefsStore(CwModePrefs(toneHz = 900))
        stateWith(store).loadMode()
        assertThat(store.saves).isEmpty()
    }

    @Test
    fun savedSettings_arrivingLate_stillApply() {
        val store = FakePrefsStore(CwModePrefs(toneHz = 900)).apply { answerImmediately = false }
        val state = stateWith(store).apply { loadMode() }
        assertThat(state.mode.toneHz).isEqualTo(650)

        store.deliverLoads()

        assertThat(state.mode.toneHz).isEqualTo(900)
        assertThat(state.engine.config.toneHz).isEqualTo(900.0)
    }

    @Test
    fun savedSettings_arrivingLate_doNotUndoAChangeAlreadyMade() {
        val store = FakePrefsStore(CwModePrefs(toneHz = 900)).apply { answerImmediately = false }
        val state = stateWith(store).apply { loadMode() }

        // The operator taps the waterfall before the database has answered.
        state.updateMode { it.copy(toneHz = 1200) }
        store.deliverLoads()

        assertThat(state.mode.toneHz).isEqualTo(1200)
        assertThat(state.engine.config.toneHz).isEqualTo(1200.0)
        assertThat(store.saved.toneHz).isEqualTo(1200)
    }
}
