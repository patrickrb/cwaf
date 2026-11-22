package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.SignalSoft
import radio.ks3ckc.cwaf.theme.TextFaint

@Composable
fun CwNavBar(
    active: CwTab,
    onSelect: (CwTab) -> Unit,
    bottomInset: androidx.compose.ui.unit.Dp,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(BgSurface)
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Border))
        Row(
            Modifier
                .fillMaxWidth()
                .height(64.dp)
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (t in CwTab.entries) {
                NavItem(
                    tab = t,
                    active = t == active,
                    onClick = { onSelect(t) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Box(Modifier.height(bottomInset).fillMaxWidth().background(BgSurface))
    }
}

@Composable
private fun NavItem(tab: CwTab, active: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val color by animateColorAsState(if (active) Signal else TextFaint, label = "nav-color")
    val interaction = androidx.compose.runtime.remember { MutableInteractionSource() }
    Column(
        modifier
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(26.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(if (active) SignalSoft else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            NavIcon(tab, color)
        }
        Text(
            text = tab.label(),
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 3.dp),
        )
    }
}

private fun CwTab.label(): String = when (this) {
    CwTab.OPERATE -> "Operate"
    CwTab.TRAINER -> "Trainer"
    CwTab.MACROS -> "Macros"
    CwTab.LOG -> "Log"
    CwTab.SETTINGS -> "Settings"
}

@Composable
private fun NavIcon(tab: CwTab, color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val sw = 1.8.dp.toPx()
        val stroke = Stroke(width = sw, cap = StrokeCap.Round)
        when (tab) {
            CwTab.OPERATE -> {
                // spectrum bars
                val n = 4
                val gap = w / (n * 2f)
                val heights = floatArrayOf(0.45f, 0.85f, 0.6f, 0.95f)
                for (i in 0 until n) {
                    val x = gap + i * 2 * gap
                    val bh = h * heights[i]
                    drawLine(color, Offset(x, h - bh), Offset(x, h), strokeWidth = sw, cap = StrokeCap.Round)
                }
            }
            CwTab.TRAINER -> {
                // Morse motif: a dit (dot) and a dah (bar) on the key line
                val cy = h / 2f
                drawCircle(color, sw * 0.9f, Offset(w * 0.3f, cy))
                drawLine(color, Offset(w * 0.5f, cy), Offset(w * 0.82f, cy), sw * 1.6f, cap = StrokeCap.Round)
            }
            CwTab.MACROS -> {
                // command prompt: ">" and "_"
                drawLine(color, Offset(w * 0.22f, h * 0.32f), Offset(w * 0.45f, h * 0.5f), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.45f, h * 0.5f), Offset(w * 0.22f, h * 0.68f), sw, cap = StrokeCap.Round)
                drawLine(color, Offset(w * 0.55f, h * 0.72f), Offset(w * 0.82f, h * 0.72f), sw, cap = StrokeCap.Round)
            }
            CwTab.LOG -> {
                // book: two pages
                val top = h * 0.2f; val bot = h * 0.8f; val cx = w / 2f
                drawLine(color, Offset(cx, top), Offset(cx, bot), sw, cap = StrokeCap.Round)
                drawArcSpine(color, w * 0.16f, top, cx, bot, sw)
                drawArcSpine(color, cx, top, w * 0.84f, bot, sw)
            }
            CwTab.SETTINGS -> {
                // gear: circle + 8 teeth
                val cx = w / 2f; val cy = h / 2f; val r = w * 0.24f
                drawCircle(color, r, Offset(cx, cy), style = stroke)
                for (k in 0 until 8) {
                    rotate(k * 45f, Offset(cx, cy)) {
                        drawLine(color, Offset(cx, cy - r - sw), Offset(cx, cy - r - w * 0.14f), sw, cap = StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawArcSpine(color: Color, x0: Float, top: Float, x1: Float, bot: Float, sw: Float) {
    drawLine(color, Offset(x0, top), Offset(x1, top), sw, cap = StrokeCap.Round)
    drawLine(color, Offset(x0, top), Offset(x0, bot), sw, cap = StrokeCap.Round)
    drawLine(color, Offset(x0, bot), Offset(x1, bot), sw, cap = StrokeCap.Round)
}
