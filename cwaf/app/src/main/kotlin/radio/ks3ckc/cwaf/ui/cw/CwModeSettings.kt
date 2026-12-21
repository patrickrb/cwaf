package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import radio.ks3ckc.cwaf.ui.components.GlassCard
import radio.ks3ckc.cwaf.ui.components.SettingsRow
import radio.ks3ckc.cwaf.ui.settings.NumberInputDialog
import radio.ks3ckc.cwaf.ui.settings.SectionDivider
import radio.ks3ckc.cwaf.ui.settings.SettingsDetailScaffold
import radio.ks3ckc.cwaf.ui.settings.SettingsSection

/**
 * Settings → CW Mode: keying speed, Farnsworth spacing, tone and squelch.
 *
 * Every change goes through [CwAppState.updateMode], which applies it to the
 * live modem and saves it, so there is no Save button. The same settings are
 * reachable where they are used — speed and tone on Operate, speed and
 * Farnsworth on the Trainer — and all three places edit one saved value.
 */
@Composable
fun CwModeSettings(state: CwAppState, onBack: () -> Unit) {
    val mode = state.mode
    var dialog by remember { mutableStateOf<CwModeDialog?>(null) }

    SettingsDetailScaffold(title = "CW Mode", onBack = onBack) {
        SettingsSection(title = "KEYING") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SettingsRow(
                        label = "Speed",
                        description = "How fast you send. The decoder starts here and follows the other station's speed",
                        value = "${mode.charWpm} WPM",
                        onClick = { dialog = CwModeDialog.SPEED },
                    )
                    SectionDivider()
                    SettingsRow(
                        label = "Farnsworth spacing",
                        description = "Keeps each character at full speed but stretches the gaps, for a slower " +
                            "overall text speed. Set it to the keying speed to turn it off",
                        value = farnsworthLabel(mode),
                        onClick = { dialog = CwModeDialog.FARNSWORTH },
                    )
                }
            }
        }

        SettingsSection(title = "TONE") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                SettingsRow(
                    label = "Tone",
                    description = "The audio pitch you transmit and the decoder listens for. On Operate, " +
                        "tap a signal on the waterfall to tune to it",
                    value = "${mode.toneHz} Hz",
                    onClick = { dialog = CwModeDialog.TONE },
                )
            }
        }

        SettingsSection(title = "DECODER") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                SettingsRow(
                    label = "Squelch",
                    description = "Only print while a tone is present. Off copies weaker signals but prints noise",
                    toggle = mode.squelch,
                    onToggleChange = { on -> state.updateMode { it.copy(squelch = on) } },
                )
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            SettingsRow(
                label = "Reset to standard",
                description = "${cwModeSummary(CwModePrefs())} · Farnsworth off · squelch on",
                onClick = { state.updateMode { CwModePrefs() } },
            )
        }
    }

    when (dialog) {
        CwModeDialog.SPEED -> NumberInputDialog(
            title = "Speed",
            suffix = "WPM",
            initialValue = mode.charWpm,
            min = CwModePrefs.MIN_WPM,
            max = CwModePrefs.MAX_WPM,
            onDismiss = { dialog = null },
            onSave = { wpm ->
                state.updateMode { it.withSpeed(wpm) }
                dialog = null
            },
        )
        CwModeDialog.FARNSWORTH -> NumberInputDialog(
            title = "Farnsworth text speed",
            suffix = "WPM",
            initialValue = mode.farnsworthWpm,
            min = CwModePrefs.MIN_WPM,
            max = mode.charWpm,
            onDismiss = { dialog = null },
            onSave = { wpm ->
                state.updateMode { it.copy(farnsworthWpm = wpm) }
                dialog = null
            },
        )
        CwModeDialog.TONE -> NumberInputDialog(
            title = "Tone",
            suffix = "Hz",
            initialValue = mode.toneHz,
            min = CwModePrefs.MIN_TONE_HZ,
            max = CwModePrefs.MAX_TONE_HZ,
            onDismiss = { dialog = null },
            onSave = { hz ->
                state.updateMode { it.copy(toneHz = hz) }
                dialog = null
            },
        )
        null -> {}
    }
}

private enum class CwModeDialog { SPEED, FARNSWORTH, TONE }
