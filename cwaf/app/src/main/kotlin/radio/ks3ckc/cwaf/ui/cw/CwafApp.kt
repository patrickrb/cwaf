package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.k1af.ft8af.MainViewModel
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.cw.CwSidetonePlayer
import radio.ks3ckc.cwaf.theme.BgApp
import java.util.UUID
import kotlin.math.roundToInt

/** A logged CW contact, saved by [CwLogStore]. */
data class CwLogEntry(
    val call: String,
    val band: String,
    val timeUtc: String,
    val rstSent: String,
    val rstRcvd: String,
    /** Exchange we received from the worked station (name/QTH/state/serial). */
    val exchRcvd: String = "",
    val wpm: Int = 20,
    val synced: Boolean = false,
    /** Identifies the saved contact; given by [CwAppState.addLogEntry]. */
    val id: String = "",
    /** When the contact was made, in Unix milliseconds. */
    val timeMs: Long = 0,
    /** The frequency the signal was on, in Hz. */
    val freqHz: Long = 0,
    /** The callsign we were using; "" when none was set, or not recorded (0.5.0). */
    val myCall: String = "",
)

/** One programmable CW macro (function-key text with {VAR} substitutions). */
data class CwMacro(val name: String, val key: String, val text: String)

/**
 * Shared, screen-spanning state for the CW app: the live [engine] plus the
 * operator entry, macro set, contact log, and the local [sidetone] used by the
 * trainer. Held once by [CwafApp] and handed to each screen.
 *
 * The operator's own callsign is persisted in [callsignStore] (the app's
 * config table); [myCall] mirrors it as observable state. The CW settings
 * (speed, Farnsworth, tone, squelch) are persisted in [prefsStore] and mirrored
 * by [mode]. The macros are persisted in [macroStore] and mirrored by [macros],
 * and the contacts in [logStore], mirrored by [log].
 *
 * [mainViewModel] is the chassis view model the inherited Radio & Audio
 * settings screen and the band picker drive the rig through. It is null in
 * tests and previews, where both are hidden.
 *
 * [dial] is the Operate screen's dial steppers; null (and the steppers
 * disabled) when there is no chassis to tune.
 */
class CwAppState(
    val engine: CwEngine,
    private val callsignStore: CallsignStore,
    private val prefsStore: CwPrefsStore = InMemoryCwPrefsStore(),
    val mainViewModel: MainViewModel? = null,
    private val macroStore: CwMacroStore = InMemoryCwMacroStore(),
    val dial: DialStepper? = mainViewModel?.let(::chassisDialStepper),
    private val logStore: CwLogStore = InMemoryCwLogStore(),
) {
    val sidetone = CwSidetonePlayer()

    /**
     * The audio tone the modem keys and listens for, in whole Hz: how far above
     * the rig's dial the signal is (see [onAirHz]). Read from the modem, so it
     * is the tone actually keyed.
     */
    val toneHz: Int get() = engine.config.toneHz.roundToInt()

    /**
     * The CW settings in force. Starts at the defaults, which are also the
     * engine's own, and is replaced by the saved settings once [loadMode]'s
     * read completes.
     */
    var mode by mutableStateOf(CwModePrefs())
        private set

    // Same shape as the callsign below: the saved settings arrive
    // asynchronously, and must not undo a change the operator has already made.
    private val modeLock = Any()
    private var modeEdited = false

    /** Ask the store for the saved CW settings and apply them to the modem when they arrive. */
    fun loadMode() {
        prefsStore.load { saved ->
            synchronized(modeLock) {
                if (!modeEdited) applyMode(saved.normalized())
            }
        }
    }

    /**
     * Change the CW settings — from an Operate stepper, a tap on the waterfall,
     * the Trainer, or Settings → CW Mode. The result is forced into range,
     * applied to the live modem (decoder and keyer both), and saved.
     */
    fun updateMode(transform: (CwModePrefs) -> CwModePrefs) {
        val next = synchronized(modeLock) {
            val changed = transform(mode).normalized()
            if (changed == mode) return
            modeEdited = true
            applyMode(changed)
            changed
        }
        prefsStore.save(next)
    }

    /** Callers hold [modeLock]. */
    private fun applyMode(next: CwModePrefs) {
        mode = next
        val config = next.applyTo(engine.config)
        if (config != engine.config) engine.applyConfig(config)
    }

    /**
     * The operator's own callsign, normalised; "" until one is loaded or set.
     * There is no default — an unset callsign blocks TX rather than putting a
     * made-up call on the air.
     */
    var myCall by mutableStateOf("")
        private set

    // The store answers a load asynchronously, possibly on another thread and
    // possibly after the operator has started typing. The lock keeps a late
    // answer from overwriting what was typed.
    private val myCallLock = Any()
    private var myCallEdited = false

    /**
     * Ask the store for the saved callsign. The answer is applied whenever it
     * arrives — before or after the first frame — so a saved callsign shows up
     * after a cold start however long the database read takes.
     */
    fun loadMyCall() {
        callsignStore.load { saved ->
            synchronized(myCallLock) {
                if (!myCallEdited) myCall = normalizeCallsign(saved)
            }
        }
    }

    /** Take typed input from Settings: normalise it, show it, and persist it. */
    fun updateMyCall(input: String) {
        val next = normalizeCallsign(input)
        synchronized(myCallLock) {
            if (next == myCall) return
            myCallEdited = true
            myCall = next
        }
        callsignStore.save(next)
    }

    var call by mutableStateOf("")
    var rstSent by mutableStateOf("599")
    var rstRcvd by mutableStateOf("599")
    /** The worked station's exchange (name/QTH/state), stored with the QSO. */
    var rcvdExchange by mutableStateOf("")
    var txPreview by mutableStateOf("")

    /**
     * The macros, one per slot. Starts as [DEFAULT_CW_MACROS] and is replaced
     * by the saved set once [loadMacros]' read completes.
     */
    var macros by mutableStateOf(DEFAULT_CW_MACROS)
        private set

    // Same shape as the settings and the callsign: a late answer from the
    // store must not undo an edit made in the meantime.
    private val macrosLock = Any()
    private var macrosEdited = false

    /** Ask the store for the saved macros and show them when they arrive. */
    fun loadMacros() {
        macroStore.load { saved ->
            synchronized(macrosLock) {
                if (!macrosEdited) macros = saved
            }
        }
    }

    /** Replace the macro in slot [index] with [edited] and save the set. */
    fun updateMacro(index: Int, edited: CwMacro) {
        val next = synchronized(macrosLock) {
            if (index !in macros.indices || macros[index] == edited) return
            macrosEdited = true
            macros.toMutableList().also { it[index] = edited }.also { macros = it }
        }
        macroStore.save(next)
    }

    /**
     * The slot of the macro open in the editor, or null. Set by holding a macro
     * on Operate or on the Macros screen; the editor is hosted by [CwafApp].
     */
    var editingMacro by mutableStateOf<Int?>(null)

    val log = mutableStateListOf<CwLogEntry>()

    /** Whether the log could not be read or written, so what is on screen may not be saved. */
    var logFailed by mutableStateOf(false)
        private set

    private val onLogError = { logFailed = true }

    @Volatile private var logLoaded = false

    /** What was deleted this session, so a retry can finish a delete that failed. */
    private val deletedLogIds = mutableSetOf<String>()

    /**
     * Ask the store for the saved contacts. They go below anything logged while
     * the read was running, so the position of an entry being edited holds.
     */
    fun loadLog() {
        logStore.load(onLogError) { saved ->
            logLoaded = true
            val shown = log.mapTo(HashSet()) { it.id }
            log.addAll(saved.filter { it.id !in shown })
        }
    }

    /**
     * Try again after [logFailed]: read the log if that never worked, and write
     * everything on screen. Rows that were already saved are unchanged by it.
     */
    fun retryLog() {
        logFailed = false
        val onScreen = log.toList()
        if (!logLoaded) loadLog()
        deletedLogIds.forEach { logStore.delete(it, onLogError) }
        onScreen.forEach { logStore.save(it, onLogError) }
    }

    /** Log a contact: newest first on screen, and saved. */
    fun addLogEntry(entry: CwLogEntry) {
        val added = entry.copy(id = UUID.randomUUID().toString())
        log.add(0, added)
        logStore.save(added, onLogError)
    }

    /** Replace the log entry at [index] with [edited] (Log screen → edit). */
    fun updateLogEntry(index: Int, edited: CwLogEntry) {
        if (index !in log.indices) return
        log[index] = edited
        logStore.save(edited, onLogError)
    }

    /** Remove the log entry at [index] (Log screen → delete). */
    fun deleteLogEntry(index: Int) {
        if (index !in log.indices) return
        val id = log.removeAt(index).id
        deletedLogIds += id
        logStore.delete(id, onLogError)
    }

    /** Whether the band picker is open. Opened from Operate's band bar, hosted by [CwafApp]. */
    var bandSheetOpen by mutableStateOf(false)

    /**
     * Expand {VAR}/{PROSIGN} tokens in a macro against current entry state.
     * Without a callsign {MYCALL} stays as it is — see [expandCwMacro].
     */
    fun expand(text: String): String = expandCwMacro(text, myCall, call, rstSent)

    /**
     * Act on a press of the Operate TX button and report what it did (see
     * [txButtonAction]): stop the over on the air, send the staged buffer, or —
     * with no callsign set — do nothing.
     *
     * Sending re-expands the buffer first, so a macro staged before the
     * callsign was set goes out with it filled in and the pane shows exactly
     * what is keyed.
     */
    internal fun pressTx(transmitting: Boolean): TxButtonAction {
        val action = txButtonAction(transmitting, myCall)
        when (action) {
            TxButtonAction.STOP -> engine.stopTx()
            TxButtonAction.SEND -> {
                txPreview = expand(txPreview)
                engine.transmit(txPreview)
            }
            TxButtonAction.BLOCKED -> Unit
        }
        return action
    }
}

enum class CwTab { OPERATE, TRAINER, MACROS, LOG, SETTINGS }

/**
 * Top-level CWAF UI: screen content + bottom nav, reusing the shared dark theme.
 * Replaces the RTTY app shell as the mode plug-in (see
 * ComposeMainActivity.setContent).
 *
 * [callsignStore] persists the operator's callsign. It is read here rather than
 * handed in as a value because the read is asynchronous: [CwAppState.myCall] is
 * observable state, so the saved callsign appears when the read completes, even
 * if that is after the first composition. [prefsStore] persists the CW settings
 * and [macroStore] the macros the same way, and [logStore] the contacts. [mainViewModel] gives the Radio &
 * Audio settings, the band picker and the dial steppers the chassis they drive
 * (see [CwAppState.mainViewModel]).
 */
@Composable
fun CwafApp(
    engine: CwEngine,
    callsignStore: CallsignStore,
    prefsStore: CwPrefsStore = InMemoryCwPrefsStore(),
    mainViewModel: MainViewModel? = null,
    macroStore: CwMacroStore = InMemoryCwMacroStore(),
    logStore: CwLogStore = remember { InMemoryCwLogStore() },
) {
    val state = remember(engine, callsignStore, prefsStore, mainViewModel, macroStore, logStore) {
        CwAppState(engine, callsignStore, prefsStore, mainViewModel, macroStore, logStore = logStore)
    }
    LaunchedEffect(state) {
        state.loadMyCall()
        state.loadMode()
        state.loadMacros()
        state.loadLog()
    }
    DialHoldEffect(state.dial)
    var tab by rememberSaveable { mutableStateOf(CwTab.OPERATE) }
    val insets = WindowInsets.systemBars.asPaddingValues()

    Box(Modifier.fillMaxSize().background(BgApp)) {
        Column(Modifier.fillMaxSize().padding(top = insets.calculateTopPadding())) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    CwTab.OPERATE -> OperateScreen(state)
                    CwTab.TRAINER -> TrainerScreen(state)
                    CwTab.MACROS -> MacrosScreen(state)
                    CwTab.LOG -> LogScreen(state)
                    CwTab.SETTINGS -> CwSettingsScreen(state)
                }
            }
            CwNavBar(
                active = tab,
                onSelect = { tab = it },
                bottomInset = insets.calculateBottomPadding(),
            )
        }
        // Last in the root Box, so the sheet and its scrim cover the whole
        // screen, nav bar included. A band change goes through the chassis, so
        // without one (tests, previews) there is no picker.
        if (mainViewModel != null) {
            val context = LocalContext.current
            CwBandSheet(
                visible = state.bandSheetOpen,
                currentOnAirHz = onAirHz(rememberDialHz(mainViewModel.mutableConfigLoaded), state.toneHz),
                onDismiss = { state.bandSheetOpen = false },
                onSelect = { band ->
                    // A pick replaces whatever a stepper press was still holding.
                    state.dial?.settle()
                    // The signal goes on the band's frequency: the dial, one tone below it.
                    selectCwBand(mainViewModel, context, band, state.toneHz)
                    state.bandSheetOpen = false
                },
            )
        }
        // Opened by holding a macro on Operate or on the Macros screen.
        MacroEditor(state)
    }
}
