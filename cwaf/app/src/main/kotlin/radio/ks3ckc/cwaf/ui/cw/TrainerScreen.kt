package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import radio.ks3ckc.cwaf.cw.CwEncoder
import radio.ks3ckc.cwaf.cw.Morse
import radio.ks3ckc.cwaf.theme.Accent
import radio.ks3ckc.cwaf.theme.BgApp
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.BgSurface2
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.StatusBad
import radio.ks3ckc.cwaf.theme.StatusConfirmed
import radio.ks3ckc.cwaf.theme.TextDim
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.theme.TextPrimary

/**
 * The CW trainer: a Koch-method "listen & copy" drill plus a text→Morse encoder,
 * so someone who doesn't know code can both learn to copy it and spell things
 * out. All CW audio here is a local *sidetone* ([CwAppState.sidetone]) — nothing
 * is keyed on the air. Decode/score logic lives in [CwTrainer].
 */
@Composable
fun TrainerScreen(state: CwAppState) {
    val cfg = state.engine.config
    val scroll = rememberScrollState()

    var lesson by remember { mutableStateOf(2) }
    var sent by remember { mutableStateOf("") }
    var typed by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    var encodeText by remember { mutableStateOf("") }

    val pool = CwTrainer.kochPool(lesson)

    fun playGroup(newGroup: Boolean) {
        if (newGroup || sent.isEmpty()) {
            sent = CwTrainer.randomGroup(pool, GROUP_SIZE)
            typed = ""
            revealed = false
        }
        val pcm = CwEncoder(cfg).encode(sent)
        state.sidetone.play(pcm, cfg.sampleRate)
    }

    Column(
        Modifier.fillMaxSize().background(BgApp).verticalScroll(scroll)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            Text("Trainer", color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Text("Koch listen-and-copy · no code knowledge needed", color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
        }

        // ---- Lesson + speed controls ----
        Card {
            StepperRow("Lesson", "$lesson · ${pool.joinToString("")}", onMinus = { if (lesson > 1) lesson = lesson - 1 }, onPlus = { if (lesson < CwTrainer.MAX_LESSON) lesson = lesson + 1 })
            StepperRow("Char speed", "${cfg.charWpm} WPM", onMinus = { setChar(state, -1) }, onPlus = { setChar(state, +1) })
            StepperRow("Overall", "${cfg.farnsworthWpm} WPM", onMinus = { setFarns(state, -1) }, onPlus = { setFarns(state, +1) })
        }

        // ---- Listen & copy ----
        Card {
            Text("Listen & copy", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Tap PLAY, type the characters you hear, then CHECK.",
                color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("PLAY", Accent, Modifier.weight(1f)) { playGroup(newGroup = true) }
                ActionButton("REPLAY", BgSurface2, Modifier.weight(1f), fg = Signal) { playGroup(newGroup = false) }
            }
            Box(
                Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).background(BgSurface2)
                    .border(1.dp, Border, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (typed.isEmpty()) Text("type what you hear…", color = TextDim, fontSize = 16.sp, fontFamily = GeistMonoFamily)
                BasicTextField(
                    value = typed,
                    onValueChange = { typed = it.uppercase() },
                    singleLine = true,
                    textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily),
                    cursorBrush = SolidColor(Signal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("CHECK", Signal, Modifier.weight(1f), enabled = sent.isNotEmpty()) { revealed = true }
            }
            if (revealed && sent.isNotEmpty()) {
                val correct = CwTrainer.scoreCopy(sent, typed)
                val ok = correct == sent.length
                Column(Modifier.padding(top = 8.dp)) {
                    Text("Sent:  $sent", color = TextPrimary, fontSize = 15.sp, fontFamily = GeistMonoFamily)
                    Text(
                        "Score: $correct / ${sent.length}",
                        color = if (ok) StatusConfirmed else StatusBad,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }

        // ---- Text → Morse encoder ----
        Card {
            Text("Text → Morse", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("Type anything to see and hear its code.", color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 8.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(BgSurface2)
                    .border(1.dp, Border, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                if (encodeText.isEmpty()) Text("e.g. HELLO", color = TextDim, fontSize = 16.sp, fontFamily = GeistMonoFamily)
                BasicTextField(
                    value = encodeText,
                    onValueChange = { encodeText = it.uppercase() },
                    singleLine = true,
                    textStyle = TextStyle(color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily),
                    cursorBrush = SolidColor(Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val morse = morseOf(encodeText)
            if (morse.isNotEmpty()) {
                Text(morse, color = Signal, fontSize = 18.sp, fontFamily = GeistMonoFamily, modifier = Modifier.padding(top = 8.dp))
            }
            Row(Modifier.padding(top = 8.dp)) {
                ActionButton("HEAR", Accent, Modifier.weight(1f), enabled = encodeText.isNotBlank()) {
                    state.sidetone.play(CwEncoder(cfg).encode(encodeText), cfg.sampleRate)
                }
            }
        }
    }
}

/** Render [text] as space-separated dit/dah patterns (unknown chars shown as ·). */
private fun morseOf(text: String): String =
    text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString("   ") { word ->
        word.map { ch -> Morse.encode(ch) ?: "·" }.joinToString(" ")
    }

private fun setChar(state: CwAppState, delta: Int) {
    val cur = state.engine.config
    val wpm = (cur.charWpm + delta).coerceIn(5, 60)
    state.engine.applyConfig(cur.copy(charWpm = wpm, farnsworthWpm = cur.farnsworthWpm.coerceAtMost(wpm)))
}

private fun setFarns(state: CwAppState, delta: Int) {
    val cur = state.engine.config
    val fw = (cur.farnsworthWpm + delta).coerceIn(5, cur.charWpm)
    state.engine.applyConfig(cur.copy(farnsworthWpm = fw))
}

@Composable
private fun Card(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(BgSurface)
            .border(1.dp, Border, RoundedCornerShape(14.dp)).padding(14.dp),
        content = content,
    )
}

@Composable
private fun StepperRow(label: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, color = TextMuted, fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StepBtn("–", onMinus)
            Text(value, color = TextPrimary, fontSize = 13.sp, fontFamily = GeistMonoFamily)
            StepBtn("+", onPlus)
        }
    }
}

@Composable
private fun StepBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(28.dp).clip(RoundedCornerShape(8.dp)).background(BgSurface2)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Signal, fontSize = 15.sp, fontWeight = FontWeight.Bold) }
}

@Composable
private fun ActionButton(label: String, bg: Color, modifier: Modifier, enabled: Boolean = true, fg: Color = BgApp, onClick: () -> Unit) {
    Box(
        modifier.height(44.dp).clip(RoundedCornerShape(12.dp))
            .background(if (enabled) bg else BgSurface2)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (enabled) fg else TextFaint, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

private const val GROUP_SIZE = 5
