package radio.ks3ckc.cwaf.ui.cw

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.k1af.ft8af.BuildConfig
import radio.ks3ckc.cwaf.theme.Accent
import radio.ks3ckc.cwaf.theme.BgApp
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.BgSurface2
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.BorderStrong
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.StatusBad
import radio.ks3ckc.cwaf.theme.StatusWarn
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.theme.TextPrimary
import radio.ks3ckc.cwaf.ui.logbook.bandColor
import radio.ks3ckc.cwaf.ui.settings.RadioAudioSettings

@Composable
private fun ScreenTitle(title: String, subtitle: String) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(title, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

// ---------------- LOG ----------------

/** Shown on Operate and Log while a contact may not be saved; a tap tries again. */
@Composable
internal fun LogFailedBar(state: CwAppState) {
    if (!state.logFailed) return
    Text(
        "Your log is not being saved. Check the phone's free space, then tap here to try again.",
        color = StatusBad, fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().clickable { state.retryLog() }.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

internal fun qsoCount(count: Int): String = if (count == 1) "1 QSO" else "$count QSOs"

/** The Log screen's subtitle: the count, and how to change an entry once there is one. */
internal fun logSubtitle(count: Int): String {
    val qsos = qsoCount(count)
    return if (count == 0) "$qsos · CW" else "$qsos · CW · tap one to edit or delete"
}

/**
 * [entry] with the fields an operator can correct after the fact. Text is
 * trimmed and upper-cased the way Operate stores it, and a blanked RST keeps
 * the one that was logged. Returns null when the callsign is blank — a QSO
 * without one is not a QSO, so there is nothing to save.
 */
internal fun editedLogEntry(
    entry: CwLogEntry,
    call: String,
    rstSent: String,
    rstRcvd: String,
    exchRcvd: String,
): CwLogEntry? {
    val newCall = call.trim().uppercase()
    if (newCall.isEmpty()) return null
    return entry.copy(
        call = newCall,
        rstSent = rstSent.trim().uppercase().ifEmpty { entry.rstSent },
        rstRcvd = rstRcvd.trim().uppercase().ifEmpty { entry.rstRcvd },
        exchRcvd = exchRcvd.trim().uppercase(),
    )
}

/**
 * Puts [content] in front of the screen as a modal, dismissed through
 * [onDismiss]. The app uses [DialogModalHost]. UI tests pass a host that draws
 * the content in place instead, because a real dialog window never finishes
 * laying out in the JVM test environment.
 */
internal typealias ModalHost = @Composable (onDismiss: () -> Unit, content: @Composable () -> Unit) -> Unit

internal val DialogModalHost: ModalHost = { onDismiss, content ->
    Dialog(onDismissRequest = onDismiss) { content() }
}

@Composable
fun LogScreen(state: CwAppState) = LogScreen(state, DialogModalHost)

@Composable
internal fun LogScreen(state: CwAppState, modal: ModalHost) {
    // Index into state.log of the entry being edited / awaiting delete
    // confirmation. An index, not the entry: two QSOs can be equal field for
    // field, and the edit must land on the one that was tapped.
    var editing by remember { mutableStateOf<Int?>(null) }
    var deleting by remember { mutableStateOf<Int?>(null) }

    Column(Modifier.fillMaxSize().background(BgApp)) {
        ScreenTitle("Log", logSubtitle(state.log.size))
        LogFailedBar(state)
        if (state.log.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No QSOs yet — work someone on Operate.", color = TextFaint, fontSize = 13.sp)
            }
        } else {
            LogExportRow(state.log)
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(state.log) { index, e ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
                            .border(1.dp, Border, RoundedCornerShape(12.dp))
                            .clickable { editing = index }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(36.dp).background(bandColor(e.band)))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(e.call, color = Signal, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily)
                                Text("${e.band} · ${e.wpm} WPM", color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily)
                            }
                            val exch = if (e.exchRcvd.isNotBlank()) " · ${e.exchRcvd}" else ""
                            Text("${loggedWhen(e)} · S ${e.rstSent} · R ${e.rstRcvd}$exch", color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily, modifier = Modifier.padding(top = 3.dp))
                        }
                        Text("›", color = TextFaint, fontSize = 18.sp)
                    }
                }
            }
        }
    }

    // getOrNull: the list can shrink under an open dialog (it cannot today, but
    // an index is only ever a claim about a list).
    editing?.let { index ->
        state.log.getOrNull(index)?.let { entry ->
            modal({ editing = null }) {
                EditLogEntryForm(
                    entry = entry,
                    onDismiss = { editing = null },
                    onSave = { edited ->
                        state.updateLogEntry(index, edited)
                        editing = null
                    },
                    onDelete = {
                        editing = null
                        deleting = index
                    },
                )
            }
        }
    }
    deleting?.let { index ->
        state.log.getOrNull(index)?.let { entry ->
            modal({ deleting = null }) {
                DeleteLogEntryPrompt(
                    entry = entry,
                    onCancel = { deleting = null },
                    onConfirm = {
                        state.deleteLogEntry(index)
                        deleting = null
                    },
                )
            }
        }
    }
}

/** The body of the edit modal: the fields of [entry] an operator can correct. */
@Composable
private fun EditLogEntryForm(
    entry: CwLogEntry,
    onDismiss: () -> Unit,
    onSave: (CwLogEntry) -> Unit,
    onDelete: () -> Unit,
) {
    var call by remember { mutableStateOf(entry.call) }
    var rstSent by remember { mutableStateOf(entry.rstSent) }
    var rstRcvd by remember { mutableStateOf(entry.rstRcvd) }
    var exch by remember { mutableStateOf(entry.exchRcvd) }
    val edited = editedLogEntry(entry, call, rstSent, rstRcvd, exch)

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        cursorColor = Accent,
        focusedBorderColor = Accent,
        unfocusedBorderColor = BorderStrong,
        focusedLabelColor = Accent,
        unfocusedLabelColor = TextMuted,
    )
    val fieldStyle = TextStyle(fontFamily = GeistMonoFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    val caps = KeyboardOptions(
        capitalization = KeyboardCapitalization.Characters,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Ascii,
    )

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BgSurface2).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Edit QSO", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text(
            "${entry.band} · ${entry.timeUtc}z · ${entry.wpm} WPM",
            color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily,
        )
        OutlinedTextField(
            value = call, onValueChange = { call = it.uppercase() },
            label = { Text("Callsign") }, singleLine = true, isError = edited == null,
            colors = fieldColors, textStyle = fieldStyle, keyboardOptions = caps,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = rstSent, onValueChange = { rstSent = it.uppercase() },
                label = { Text("RST sent") }, singleLine = true,
                colors = fieldColors, textStyle = fieldStyle, keyboardOptions = caps,
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = rstRcvd, onValueChange = { rstRcvd = it.uppercase() },
                label = { Text("RST rcvd") }, singleLine = true,
                colors = fieldColors, textStyle = fieldStyle, keyboardOptions = caps,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedTextField(
            value = exch, onValueChange = { exch = it.uppercase() },
            label = { Text("Exchange received") }, singleLine = true,
            colors = fieldColors, textStyle = fieldStyle, keyboardOptions = caps,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onDelete) {
                Text("Delete", color = StatusBad, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextMuted) }
            TextButton(onClick = { edited?.let(onSave) }, enabled = edited != null) {
                Text("Save", color = if (edited != null) Accent else TextFaint, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** The body of the delete confirmation for [entry]. */
@Composable
private fun DeleteLogEntryPrompt(entry: CwLogEntry, onCancel: () -> Unit, onConfirm: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BgSurface2).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Delete this QSO?", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text(
            "${entry.call} · ${entry.band} · ${entry.timeUtc}z will be removed from the log. This cannot be undone.",
            color = TextMuted, fontSize = 13.sp, lineHeight = 18.sp,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text("Cancel", color = TextMuted) }
            TextButton(onClick = onConfirm) {
                Text("Delete", color = StatusBad, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------------- MACROS ----------------

/**
 * The macro list. A tap loads a macro into the keyer; holding one opens it in
 * the editor ([MacroEditor], hosted by [CwafApp]) — the same two gestures as
 * the macro buttons on Operate.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MacrosScreen(state: CwAppState) {
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxSize().background(BgApp)) {
        ScreenTitle("Macros", MACROS_SUBTITLE)
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(state.macros) { slot, m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
                        .border(1.dp, Border, RoundedCornerShape(12.dp))
                        .combinedClickable(
                            onClick = { state.txPreview = state.expand(m.text) },
                            onLongClickLabel = "Edit macro",
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                state.editingMacro = slot
                            },
                        ).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.width(34.dp).height(34.dp).clip(RoundedCornerShape(8.dp)).background(BgApp),
                        contentAlignment = Alignment.Center,
                    ) { Text(m.key, color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, fontFamily = GeistMonoFamily) }
                    Column(Modifier.weight(1f)) {
                        Text(m.name, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(m.text, color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily, maxLines = 1, modifier = Modifier.padding(top = 3.dp))
                    }
                }
            }
        }
    }
}

/**
 * The macro editor: a modal over whichever screen a macro was held on, open
 * while [CwAppState.editingMacro] names a slot. [modal] is how it is put in
 * front of the screen (see [ModalHost]).
 */
@Composable
internal fun MacroEditor(state: CwAppState, modal: ModalHost = DialogModalHost) {
    val slot = state.editingMacro ?: return
    val macro = state.macros.getOrNull(slot) ?: return
    val close = { state.editingMacro = null }
    modal(close) {
        EditMacroForm(
            macro = macro,
            default = DEFAULT_CW_MACROS.getOrNull(slot),
            preview = { text -> state.expand(text) },
            onDismiss = close,
            onSave = { edited ->
                state.updateMacro(slot, edited)
                close()
            },
        )
    }
}

/**
 * The body of the macro editor: the name on the button and the text it sends.
 * [preview] turns the text into what would go out right now, shown under the
 * field. "Default" puts the slot's original macro back in the fields; nothing
 * is saved until Save.
 */
@Composable
private fun EditMacroForm(
    macro: CwMacro,
    default: CwMacro?,
    preview: (String) -> String,
    onDismiss: () -> Unit,
    onSave: (CwMacro) -> Unit,
) {
    var name by remember { mutableStateOf(macro.name) }
    var text by remember { mutableStateOf(macro.text) }
    val edited = editedMacro(macro, name, text)

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        cursorColor = Accent,
        focusedBorderColor = Accent,
        unfocusedBorderColor = BorderStrong,
        focusedLabelColor = Accent,
        unfocusedLabelColor = TextMuted,
    )
    val caps = KeyboardOptions(
        capitalization = KeyboardCapitalization.Characters,
        autoCorrectEnabled = false,
        keyboardType = KeyboardType.Ascii,
    )

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(BgSurface2).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Edit macro ${macro.key}", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        OutlinedTextField(
            value = name, onValueChange = { name = it.uppercase().take(MACRO_NAME_MAX) },
            label = { Text("Name") }, singleLine = true, isError = name.isBlank(),
            colors = fieldColors, keyboardOptions = caps,
            textStyle = TextStyle(fontFamily = GeistMonoFamily, fontSize = 16.sp, fontWeight = FontWeight.Bold),
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = text, onValueChange = { text = it.uppercase().replace('\n', ' ').take(MACRO_TEXT_MAX) },
            label = { Text("Text") }, isError = text.isBlank(), minLines = 2, maxLines = 4,
            colors = fieldColors, keyboardOptions = caps,
            textStyle = TextStyle(fontFamily = GeistMonoFamily, fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(MACRO_TOKEN_HELP, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
        if (edited != null) {
            Text(
                "Sends: ${preview(edited.text)}",
                color = TextFaint, fontSize = 12.sp, lineHeight = 17.sp, fontFamily = GeistMonoFamily,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (default != null) {
                TextButton(
                    onClick = {
                        name = default.name
                        text = default.text
                    },
                ) { Text("Default", color = TextMuted) }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextMuted) }
            TextButton(onClick = { edited?.let(onSave) }, enabled = edited != null) {
                Text("Save", color = if (edited != null) Accent else TextFaint, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

// ---------------- SETTINGS ----------------

/** The sub-screens the Settings tab can open. */
internal enum class CwSettingsPage { RADIO_AUDIO, CW_MODE }

/**
 * Which sub-screens can be opened. CW Mode always can. Radio & Audio is the
 * chassis' own screen and drives the rig through the chassis view model, so it
 * needs one ([hasChassis]); without it (tests, previews) its row is left out.
 */
internal fun availableSettingsPages(hasChassis: Boolean): List<CwSettingsPage> =
    if (hasChassis) listOf(CwSettingsPage.RADIO_AUDIO, CwSettingsPage.CW_MODE) else listOf(CwSettingsPage.CW_MODE)

/**
 * Settings tab: the operator's callsign and a list of sub-screens. Radio &
 * Audio is the screen the rest of the AF family uses (rig model, connection,
 * audio devices, levels), less its FT8-only rows; CW Mode is this app's own.
 *
 * There is no Logging & Sync row. The CW log has its own table (see
 * [SqliteCwLogStore]), not the one Cloudlog / QRZ upload reads from, so a
 * screen for configuring those uploads would configure nothing.
 */
@Composable
fun CwSettingsScreen(state: CwAppState) {
    val vm = state.mainViewModel
    val available = availableSettingsPages(hasChassis = vm != null)
    // Plain remember, like the chassis' own settings: leaving the tab and
    // coming back returns to the list.
    var page by remember { mutableStateOf<CwSettingsPage?>(null) }
    val back = { page = null }
    // Hardware back returns from a sub-screen to the list. On the list the
    // handler is off, so back falls through to the app's exit prompt as before.
    BackHandler(enabled = page != null, onBack = back)

    Box(Modifier.fillMaxSize().background(BgApp)) {
        when (page?.takeIf { it in available }) {
            // Without the rows that only the FT8 screens read: here the band is
            // picked on Operate and the tone is set in CW Mode.
            CwSettingsPage.RADIO_AUDIO -> vm?.let { RadioAudioSettings(it, onBack = back, showFt8Rows = false) }
            CwSettingsPage.CW_MODE -> CwModeSettings(state, onBack = back)
            null -> CwSettingsLanding(state, available, onOpen = { page = it })
        }
    }
}

/** Google Play requires this link inside the app as well as on the store page. */
internal const val PRIVACY_POLICY_URL = "https://cwaf.app/privacy"

@Composable
private fun CwSettingsLanding(
    state: CwAppState,
    available: List<CwSettingsPage>,
    onOpen: (CwSettingsPage) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    Column(Modifier.fillMaxSize()) {
        ScreenTitle("Settings", settingsSubtitle(state.myCall, BuildConfig.VERSION_NAME))
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CallsignRow(state.myCall, onChange = state::updateMyCall)
            available.forEach { page ->
                when (page) {
                    CwSettingsPage.RADIO_AUDIO ->
                        SettingRow("Radio & Audio", "Rig model and connection, audio devices, levels") { onOpen(page) }
                    CwSettingsPage.CW_MODE ->
                        SettingRow("CW Mode", cwModeSummary(state.mode)) { onOpen(page) }
                }
            }
            // A device with no browser must not crash here.
            SettingRow("Privacy policy", "What CWAF does with your information") {
                runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) }
            }
        }
    }
}

/**
 * The operator's own callsign: an editable field in the same card style as
 * [SettingRow]. Every change goes straight to [onChange], which normalises and
 * persists it, so there is no separate save step. The wording and warning
 * colour come from [callsignStatus].
 */
@Composable
private fun CallsignRow(callsign: String, onChange: (String) -> Unit) {
    val status = callsignStatus(callsign)
    val isSet = status == CallsignStatus.SET
    val focusManager = LocalFocusManager.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
            .border(1.dp, Border, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("My callsign", color = TextPrimary, fontSize = 14.sp)
        val valueStyle = TextStyle(
            color = Signal, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily,
        )
        BasicTextField(
            value = callsign,
            onValueChange = onChange,
            singleLine = true,
            textStyle = valueStyle,
            cursorBrush = SolidColor(Signal),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(BgApp)
                .border(1.dp, if (isSet) Border else StatusWarn, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            decorationBox = { field ->
                Box {
                    if (callsign.isEmpty()) Text("Not set", style = valueStyle, color = TextFaint)
                    field()
                }
            },
        )
        Text(callsignHelp(status), color = if (isSet) TextMuted else StatusWarn, fontSize = 12.sp)
    }
}

/** A row on the Settings list that opens a sub-screen. */
@Composable
private fun SettingRow(label: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
            .border(1.dp, Border, RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, color = TextPrimary, fontSize = 14.sp)
            Text(desc, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Text("›", color = TextFaint, fontSize = 18.sp)
    }
}
