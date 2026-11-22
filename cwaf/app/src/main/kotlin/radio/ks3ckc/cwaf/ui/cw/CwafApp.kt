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
 */
class CwAppState(val engine: CwEngine) {
    val sidetone = CwSidetonePlayer()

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

    val myCall = "KS3CKC"
    val bandLabel = "14.060 MHz · 20m"
    val bandShort = "20m"

    /** Expand {VAR}/{PROSIGN} tokens in a macro against current entry state. */
    fun expand(text: String): String = text
        .replace("{MYCALL}", myCall)
        .replace("{CALL}", call.ifBlank { "…" })
        .replace("{RST}", rstSent)
        .replace("{AR}", "<AR>")
        .replace("{SK}", "<SK>")
        .replace("{BT}", "<BT>")
        .replace("{KN}", "<KN>")
}

enum class CwTab { OPERATE, TRAINER, MACROS, LOG, SETTINGS }

/**
 * Top-level CWAF UI: screen content + bottom nav, reusing the shared dark theme.
 * Replaces the RTTY app shell as the mode plug-in (see
 * ComposeMainActivity.setContent).
 */
@Composable
fun CwafApp(engine: CwEngine) {
    val state = remember(engine) { CwAppState(engine) }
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
