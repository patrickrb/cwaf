package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import com.k1af.ft8af.GeneralVariables
import radio.ks3ckc.cwaf.cw.CwConfig
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.theme.Accent
import radio.ks3ckc.cwaf.theme.BgApp
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.BgSurface2
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.SignalSoft
import radio.ks3ckc.cwaf.theme.StatusBad
import radio.ks3ckc.cwaf.theme.StatusConfirmed
import radio.ks3ckc.cwaf.theme.StatusWarn
import radio.ks3ckc.cwaf.theme.TextDim
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.theme.TextPrimary
import kotlinx.coroutines.flow.collectLatest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
fun OperateScreen(state: CwAppState) {
    val engine = state.engine
    // What the chassis reports — a band pick, or the rig's VFO — except just
    // after a stepper press, when the frequency asked for is shown instead
    // (see DialStepper).
    val reportedHz = rememberDialHz(state.mainViewModel?.mutableConfigLoaded)
    val dialHz = state.dial?.dialHz(reportedHz) ?: reportedHz
    // Real transmit state from the engine's TX backend (true while an over is on
    // the air), so the TX pane, banner and TX/STOP button reflect the actual rig
    // keying rather than a UI-only toggle.
    val txOn by engine.transmittingLive.observeAsState(false)

    var utc by remember { mutableStateOf(utcNow()) }
    LaunchedEffect(Unit) {
        while (true) {
            utc = utcNow()
            kotlinx.coroutines.delay(1000)
        }
    }

    Column(Modifier.fillMaxSize().background(BgApp)) {
        // ---- Header ----
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("CW", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
                Text("UTC $utc", color = TextMuted, fontSize = 13.sp, fontFamily = GeistMonoFamily)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // RX while the decoder is printing; SQL while the squelch holds
                // it shut, so an empty RX pane has a visible reason.
                val chip = rxChip(engine.listening, engine.squelchOpen, state.mode.squelchMode)
                Chip(
                    text = chip.label,
                    dot = if (chip == RxChip.RX) StatusConfirmed else TextFaint,
                    bg = BgSurface, fg = TextMuted, border = true,
                )
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(SignalSoft)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        speedLabel(state.mode),
                        color = Signal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        fontFamily = GeistMonoFamily,
                    )
                }
            }
        }

        // ---- Waterfall card ----
        Column(
            Modifier.padding(horizontal = 16.dp).clip(RoundedCornerShape(12.dp))
                .background(BgSurface).border(1.dp, Border, RoundedCornerShape(12.dp))
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Tone steppers for fine tuning; a tap on the waterfall below
                // jumps straight to a signal. The decoder follows a station
                // anywhere in the bracket around the tone, so near is enough to
                // copy it; TX keys the tone itself, so tuning onto a station
                // also puts the reply on its frequency.
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    MiniButton("–") { state.updateMode { it.copy(toneHz = it.toneHz - CwModePrefs.TONE_STEP_HZ) } }
                    Text("TONE ${state.mode.toneHz} Hz", color = Signal, fontSize = 11.sp, fontFamily = GeistMonoFamily)
                    MiniButton("+") { state.updateMode { it.copy(toneHz = it.toneHz + CwModePrefs.TONE_STEP_HZ) } }
                }
                // WPM steppers — handy while copying a station whose speed drifts.
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    MiniButton("–") { state.updateMode { it.withSpeed(it.charWpm - 1) } }
                    Text("${state.mode.charWpm} WPM", color = TextMuted, fontSize = 11.sp, fontFamily = GeistMonoFamily)
                    MiniButton("+") { state.updateMode { it.withSpeed(it.charWpm + 1) } }
                }
            }
            Waterfall(
                engine,
                Modifier.fillMaxWidth().height(108.dp),
                onTune = { fraction ->
                    state.updateMode { it.copy(toneHz = toneForWaterfallTap(fraction, CwEngine.DISPLAY_MAX_HZ)) }
                },
            )
        }

        // ---- RX + TX panes ----
        Column(Modifier.weight(1f).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RxPane(engine, Modifier.weight(1f).fillMaxWidth())
            // TX (keyer) buffer
            Row(
                Modifier.height(46.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (txOn) SignalSoft else BgSurface)
                    .border(1.dp, if (txOn) Signal else Border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(if (txOn) "TX" else "KEYER", color = if (txOn) Signal else TextFaint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    state.txPreview.ifEmpty { "—" },
                    color = if (state.txPreview.isEmpty()) TextDim else Color(0xFFFFD7A0),
                    fontSize = 13.sp, fontFamily = GeistMonoFamily, maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // ---- Entry row ----
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isDupe = state.log.any { it.call.equals(state.call, ignoreCase = true) && state.call.isNotBlank() }
            EntryField("CALL", state.call, Signal, Modifier.weight(1.4f), isDupe) { state.call = it.uppercase() }
            EntryField("RST S", state.rstSent, Accent, Modifier.weight(1f)) { state.rstSent = it }
            EntryField("EXCH R", state.rcvdExchange, Accent, Modifier.weight(1f)) { state.rcvdExchange = it.uppercase() }
            Box(
                Modifier.width(58.dp).height(52.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (state.call.isNotBlank()) Signal else BgSurface2)
                    .clickable(enabled = state.call.isNotBlank()) { logQso(state) },
                contentAlignment = Alignment.Center,
            ) {
                Text("LOG", color = if (state.call.isNotBlank()) BgApp else TextFaint, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }

        // ---- Macro grid (4 x 2) ----
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // A tap loads the macro into the keyer; holding one opens it in the
            // editor. Hold, not a second tap or a button, so an over is never
            // interrupted by an editor opened by accident.
            state.macros.withIndex().chunked(4).forEach { rowMacros ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    rowMacros.forEach { (slot, m) ->
                        MacroButton(
                            m, Modifier.weight(1f),
                            onClick = { state.txPreview = state.expand(m.text) },
                            onHold = { state.editingMacro = slot },
                        )
                    }
                }
            }
        }

        // No callsign, no over: TX stays blocked (and says why) until the
        // operator sets one in Settings. STOP is never blocked.
        val txAction = txButtonAction(txOn, state.myCall)
        if (txAction == TxButtonAction.BLOCKED) {
            Text(
                SET_CALLSIGN_HINT,
                color = StatusWarn, fontSize = 12.sp, textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            )
        }

        // ---- Band bar + TX toggle ----
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The dial frequency, live from the chassis: it follows a pick in
            // the band sheet and the rig's VFO. Tapping the readout opens the
            // sheet; the – and + either side move the dial 1 kHz at a time and
            // repeat while held, for working along a band's CW segment without
            // reaching for the rig. None of it while keyed: it would move the
            // rig mid-over.
            val dial = state.dial
            Row(
                Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(BgSurface).border(1.dp, Border, RoundedCornerShape(12.dp)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DialStepButton("–", DIAL_DOWN_DESCRIPTION, enabled = dial != null && !txOn) {
                    dial?.step(-1, reportedHz)
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .clickable(enabled = state.mainViewModel != null && !txOn) { state.bandSheetOpen = true }
                        .semantics(mergeDescendants = true) { contentDescription = "Band, ${cwBandLabel(dialHz)}" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        dialMhzLabel(dialHz), color = TextPrimary, fontSize = 14.sp, fontFamily = GeistMonoFamily,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                    )
                    Text(
                        dialBandCaption(dialHz), color = TextFaint, fontSize = 9.sp, fontFamily = GeistMonoFamily,
                        maxLines = 1, softWrap = false,
                    )
                }
                DialStepButton("+", DIAL_UP_DESCRIPTION, enabled = dial != null && !txOn) {
                    dial?.step(1, reportedHz)
                }
            }
            // Dev self-test button so decode is visible without a rig
            Box(
                Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(BgSurface2)
                    .border(1.dp, Border, RoundedCornerShape(12.dp))
                    .clickable { engine.injectLoopbackTest(loopbackTestText(state.myCall)) }
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Text("TEST", color = Signal, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
            val txBlocked = txAction == TxButtonAction.BLOCKED
            Box(
                Modifier.width(84.dp).height(44.dp).clip(RoundedCornerShape(12.dp))
                    .background(
                        when (txAction) {
                            TxButtonAction.STOP -> StatusBad
                            TxButtonAction.SEND -> Accent
                            TxButtonAction.BLOCKED -> BgSurface2
                        },
                    )
                    // TX keys the staged buffer (key → send → unkey);
                    // STOP aborts an over in progress.
                    .clickable(enabled = !txBlocked) { state.pressTx(txOn) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (txOn) "STOP" else "TX",
                    color = if (txBlocked) TextFaint else BgApp, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * RX text pane. Isolated so decoded-text updates recompose only this subtree,
 * not the whole Operate screen, and so the auto-scroll follows layout.
 */
@Composable
private fun RxPane(engine: CwEngine, modifier: Modifier) {
    val rxScroll = rememberScrollState()
    LaunchedEffect(rxScroll) {
        snapshotFlow { rxScroll.maxValue }.collectLatest { rxScroll.scrollTo(it) }
    }
    Box(
        modifier.clip(RoundedCornerShape(12.dp))
            .background(BgSurface).border(1.dp, Border, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .verticalScroll(rxScroll)
    ) {
        val rx = engine.rxText
        val body = rx.ifEmpty { "Listening for CW…  tap a signal on the waterfall to tune to it, or TEST to self-decode a loopback signal." }
        Text(
            body + "▮",
            color = if (rx.isEmpty()) TextDim else TextPrimary,
            fontSize = 13.sp, fontFamily = GeistMonoFamily, lineHeight = 20.sp,
        )
    }
}

/** Finds the waterfall in UI tests; it has no text of its own to find it by. */
internal const val WATERFALL_TEST_TAG = "cw-waterfall"

/**
 * The waterfall, spanning 0..[CwEngine.DISPLAY_MAX_HZ]. A tap reports its
 * position to [onTune] as a 0..1 fraction of the width, which the caller turns
 * into the new tone (see [toneForWaterfallTap]).
 *
 * The tune marker is a bracket, not a line through the tone: an amber band as
 * wide as the window the decoder looks for a station in, with an edge either
 * side and a pointer on top. The signal being copied shows between the edges
 * instead of hiding under the marker. The pointer sits on the tone until the
 * decoder finds a station in the window, then moves onto that station, and the
 * corner of the waterfall says where it is and how fast it is sending.
 */
@Composable
private fun Waterfall(engine: CwEngine, modifier: Modifier, onTune: (fraction: Float) -> Unit) {
    val currentOnTune by rememberUpdatedState(onTune)
    val history = remember { mutableStateListOf<FloatArray>() }
    LaunchedEffect(engine.spectrum) {
        val col = engine.spectrum
        if (col.isNotEmpty()) {
            history.add(col)
            while (history.size > MAX_ROWS) history.removeAt(0)
        }
    }
    Box(
        modifier.testTag(WATERFALL_TEST_TAG).pointerInput(Unit) {
            detectTapGestures { tap -> if (size.width > 0) currentOnTune(tap.x / size.width) }
        },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(WaterfallBackground)
            val rows = history.toList()
            if (rows.isNotEmpty()) {
                val rowH = size.height / MAX_ROWS
                rows.forEachIndexed { idx, col ->
                    val y = size.height - (rows.size - idx) * rowH
                    val bins = col.size
                    val cellW = size.width / bins
                    for (b in 0 until bins) {
                        val level = col[b]
                        if (level > WATERFALL_MIN_LEVEL) {
                            drawRect(waterfallColor(level), Offset(b * cellW, y), Size(cellW + 0.5f, rowH + 0.5f))
                        }
                    }
                }
            }

            val config = engine.config
            val marker = tuneMarker(
                config.toneHz, CwConfig.CAPTURE_RANGE_HZ, CwEngine.DISPLAY_MAX_HZ, size.width,
                listeningHz = engine.copy?.toneHz?.toDouble() ?: config.toneHz,
            )
            val edge = TUNE_MARKER_EDGE.toPx()
            drawRect(
                TuneMarkerColor.copy(alpha = 0.16f),
                Offset(marker.passbandLeft, 0f), Size(marker.passbandRight - marker.passbandLeft, size.height),
            )
            drawRect(TuneMarkerColor, Offset(marker.passbandLeft - edge, 0f), Size(edge, size.height))
            drawRect(TuneMarkerColor, Offset(marker.passbandRight, 0f), Size(edge, size.height))
            // The pointer: a filled triangle on the top edge, its tip on the tone.
            val half = TUNE_MARKER_POINTER.toPx() / 2f
            drawPath(
                Path().apply {
                    moveTo(marker.centerX - half, 0f)
                    lineTo(marker.centerX + half, 0f)
                    lineTo(marker.centerX, half * 1.6f)
                    close()
                },
                TuneMarkerColor,
            )
        }
        copyLabel(engine.copy)?.let { label ->
            Text(
                label, color = TuneMarkerColor, fontSize = 9.sp, fontFamily = GeistMonoFamily,
                modifier = Modifier.align(Alignment.TopEnd).padding(horizontal = 6.dp, vertical = 3.dp),
            )
        }
        Row(
            Modifier.fillMaxWidth().align(Alignment.BottomCenter).padding(horizontal = 6.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Evenly spaced from the left edge (0 Hz) to the right (3000 Hz), so
            // each label sits over the frequency it names.
            listOf("0", "500", "1000", "1500", "2000", "2500", "3000").forEach {
                Text(it, color = WaterfallLabel, fontSize = 9.sp, fontFamily = GeistMonoFamily)
            }
        }
    }
}

@Composable
private fun Chip(text: String, dot: Color, bg: Color, fg: Color, border: Boolean) {
    Row(
        Modifier.clip(RoundedCornerShape(999.dp)).background(bg)
            .then(if (border) Modifier.border(1.dp, Border, RoundedCornerShape(999.dp)) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.width(7.dp).height(7.dp).clip(RoundedCornerShape(999.dp)).background(dot))
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MiniButton(label: String, onClick: () -> Unit) {
    Box(
        Modifier.width(26.dp).height(22.dp).clip(RoundedCornerShape(6.dp))
            .background(BgSurface2).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Signal, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun EntryField(label: String, value: String, valueColor: Color, modifier: Modifier, dupe: Boolean = false, onChange: (String) -> Unit) {
    Box(
        modifier.clip(RoundedCornerShape(10.dp)).background(BgSurface2)
            .border(1.dp, if (dupe) StatusBad else Border, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Column {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label, color = TextFaint, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                if (dupe) Text("DUPE", color = StatusBad, fontSize = 9.sp, fontWeight = FontWeight.Bold)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = valueColor, fontSize = 18.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily),
                cursorBrush = SolidColor(valueColor),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MacroButton(m: CwMacro, modifier: Modifier, onClick: () -> Unit, onHold: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        modifier.height(44.dp).clip(RoundedCornerShape(10.dp)).background(BgSurface2)
            .border(1.dp, Border, RoundedCornerShape(10.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClickLabel = "Edit macro",
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onHold()
                },
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(m.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(m.key, color = TextFaint, fontSize = 9.sp, fontFamily = GeistMonoFamily)
    }
}

/** What a screen reader calls the dial steppers; UI tests find them by it too. */
internal const val DIAL_DOWN_DESCRIPTION = "Dial down 1 kHz"
internal const val DIAL_UP_DESCRIPTION = "Dial up 1 kHz"

/**
 * One end of the dial readout: a press calls [onStep] once, and holding it
 * calls [onStep] again after [DIAL_REPEAT_DELAY_MS] and then every
 * [DIAL_REPEAT_INTERVAL_MS] until it is let go.
 */
@Composable
private fun DialStepButton(label: String, description: String, enabled: Boolean, onStep: () -> Unit) {
    val currentOnStep by rememberUpdatedState(onStep)
    Box(
        Modifier.width(36.dp).fillMaxHeight()
            // One button to a screen reader, named for what it does, not "+".
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { currentOnStep(); true }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    currentOnStep()
                    var wait = DIAL_REPEAT_DELAY_MS
                    // waitForUpOrCancellation answers when the finger lifts or
                    // the gesture is taken away; the timeout means still held.
                    while (withTimeoutOrNull(wait) { waitForUpOrCancellation(); true } == null) {
                        currentOnStep()
                        wait = DIAL_REPEAT_INTERVAL_MS
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) Signal else TextDim, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

private fun logQso(state: CwAppState) {
    if (state.call.isBlank()) return
    state.log.add(
        0,
        CwLogEntry(
            call = state.call.uppercase(), band = bandNameOf(GeneralVariables.band), timeUtc = utcNow(),
            rstSent = state.rstSent, rstRcvd = state.rstRcvd,
            exchRcvd = state.rcvdExchange, wpm = state.engine.config.charWpm, synced = false,
        ),
    )
    state.call = ""
    state.rcvdExchange = ""
}

private fun utcNow(): String {
    val f = SimpleDateFormat("HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
    return f.format(Date())
}

private const val MAX_ROWS = 44

/** The tune marker's passband edges, and the pointer above the tone. */
private val TUNE_MARKER_EDGE = 1.5.dp
private val TUNE_MARKER_POINTER = 11.dp
