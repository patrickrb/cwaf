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
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.cw.CwSidetonePlayer
import radio.ks3ckc.cwaf.theme.BgApp

/** A logged CW contact, kept in memory for the Log screen (DB logging is phase 2). */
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
)

/** One programmable CW macro (function-key text with {VAR} substitutions). */
data class CwMacro(val name: String, val key: String, val text: String)

/**
 * Shared, screen-spanning state for the CW app: the live [engine] plus the
 * operator entry, macro set, in-memory log, and the local [sidetone] used by the
 * trainer. Held once by [CwafApp] and handed to each screen.
 *
 * The operator's own callsign is persisted in [callsignStore] (the app's
 * config table); [myCall] mirrors it as observable state.
 */
class CwAppState(val engine: CwEngine, private val callsignStore: CallsignStore) {
    val sidetone = CwSidetonePlayer()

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

    // CW macros. {AR}/{SK}/{BT} expand to the run-together prosigns the keyer
    // sends as a single character. CW convention uses "73", "TU", "GM/GA/GE".
    val macros = mutableStateListOf(
        CwMacro("CQ", "F1", "CQ CQ CQ DE {MYCALL} {MYCALL} {MYCALL} K"),
        CwMacro("ANS", "F2", "{CALL} DE {MYCALL} {MYCALL} K"),
        CwMacro("RST", "F3", "{CALL} DE {MYCALL} UR {RST} {RST} = HW CPY? {CALL} DE {MYCALL} K"),
        CwMacro("TU", "F4", "{CALL} TU 73 DE {MYCALL} {SK}"),
        CwMacro("AGN", "F5", "{CALL} AGN AGN DE {MYCALL} K"),
        CwMacro("MY", "F6", "DE {MYCALL} {MYCALL}"),
        CwMacro("QRZ", "F7", "QRZ DE {MYCALL} K"),
        CwMacro("73", "F8", "{CALL} TU GL 73 {SK}"),
    )

    val log = mutableStateListOf<CwLogEntry>()

    val bandLabel = "14.060 MHz · 20m"
    val bandShort = "20m"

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
 * if that is after the first composition.
 */
@Composable
fun CwafApp(engine: CwEngine, callsignStore: CallsignStore) {
    val state = remember(engine, callsignStore) { CwAppState(engine, callsignStore) }
    LaunchedEffect(state) { state.loadMyCall() }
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
    }
}
