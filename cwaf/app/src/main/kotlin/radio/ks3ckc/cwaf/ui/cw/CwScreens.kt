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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import radio.ks3ckc.cwaf.theme.Accent
import radio.ks3ckc.cwaf.theme.Band20m
import radio.ks3ckc.cwaf.theme.BgApp
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.StatusConfirmed
import radio.ks3ckc.cwaf.theme.StatusWarn
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.theme.TextPrimary

@Composable
private fun ScreenTitle(title: String, subtitle: String) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)) {
        Text(title, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(subtitle, color = TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

// ---------------- LOG ----------------
@Composable
fun LogScreen(state: CwAppState) {
    Column(Modifier.fillMaxSize().background(BgApp)) {
        ScreenTitle("Log", "${state.log.size} QSOs · CW")
        if (state.log.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No QSOs yet — work someone on Operate.", color = TextFaint, fontSize = 13.sp)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(state.log) { e ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
                            .border(1.dp, Border, RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(36.dp).background(Band20m))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(e.call, color = Signal, fontSize = 16.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily)
                                Text("${e.band} · ${e.wpm} WPM", color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily)
                            }
                            val exch = if (e.exchRcvd.isNotBlank()) " · ${e.exchRcvd}" else ""
                            Text("${e.timeUtc}z · S ${e.rstSent} · R ${e.rstRcvd}$exch", color = TextMuted, fontSize = 12.sp, fontFamily = GeistMonoFamily, modifier = Modifier.padding(top = 3.dp))
                        }
                        val c = if (e.synced) StatusConfirmed else StatusWarn
                        Row(
                            Modifier.clip(RoundedCornerShape(999.dp)).background(c.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.width(6.dp).height(6.dp).clip(RoundedCornerShape(999.dp)).background(c))
                            Text(if (e.synced) "SYNCED" else "PENDING", color = c, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

// ---------------- MACROS ----------------
@Composable
fun MacrosScreen(state: CwAppState) {
    Column(Modifier.fillMaxSize().background(BgApp)) {
        ScreenTitle("Macros", "Tap a macro to load it into the keyer buffer. Variables fill in at send time.")
        LazyColumn(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.macros) { m ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
                        .border(1.dp, Border, RoundedCornerShape(12.dp))
                        .clickable { state.txPreview = state.expand(m.text) }.padding(12.dp),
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

// ---------------- SETTINGS (placeholder) ----------------
@Composable
fun CwSettingsScreen(state: CwAppState) {
    val cfg = state.engine.config
    Column(Modifier.fillMaxSize().background(BgApp)) {
        ScreenTitle("Settings", "${state.myCall} · CWAF 1.0")
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingRow("Radio & Audio", "Rig connection, keying, levels")
            SettingRow("Logging & Sync", "Cloudlog / Wavelog upload")
            val speed = if (cfg.farnsworthWpm < cfg.charWpm) "${cfg.charWpm}/${cfg.farnsworthWpm} WPM" else "${cfg.charWpm} WPM"
            SettingRow("CW Mode", "$speed · ${cfg.toneHz.toInt()} Hz tone")
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Settings sub-screens — coming next.", color = TextFaint, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SettingRow(label: String, desc: String) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(BgSurface)
            .border(1.dp, Border, RoundedCornerShape(12.dp)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(label, color = TextPrimary, fontSize = 14.sp)
            Text(desc, color = TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
        }
        Text("›", color = TextFaint, fontSize = 18.sp)
    }
}
