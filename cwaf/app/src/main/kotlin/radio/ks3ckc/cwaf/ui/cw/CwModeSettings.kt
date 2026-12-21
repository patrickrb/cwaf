package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import radio.ks3ckc.cwaf.cw.CwSquelchMode
import radio.ks3ckc.cwaf.ui.components.GlassCard
import radio.ks3ckc.cwaf.ui.components.SettingsRow
import radio.ks3ckc.cwaf.ui.settings.ListPickerDialog
import radio.ks3ckc.cwaf.ui.settings.NumberInputDialog
import radio.ks3ckc.cwaf.ui.settings.SectionDivider
import radio.ks3ckc.cwaf.ui.settings.SettingsDetailScaffold
import radio.ks3ckc.cwaf.ui.settings.SettingsSection

/**
 * Settings → CW Mode: keying speed, Farnsworth spacing, tone and squelch
 * (off, automatic, semi-automatic or manual, with a live reading of what the
 * decoder hears).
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

        SettingsSection(title = "SQUELCH") {
            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column {
                    SettingsRow(
                        label = "Squelch",
                        description = squelchModeDescription(mode.squelchMode),
                        value = squelchModeName(mode.squelchMode),
                        onClick = { dialog = CwModeDialog.SQUELCH_MODE },
                    )
                    if (mode.squelchMode == CwSquelchMode.SEMI) {
                        SectionDivider()
                        SettingsRow(
                            label = "Open above noise",
                            description = "How far above the noise floor a tone must be. Lower copies weaker " +
                                "signals; under about 7 dB the noise itself opens it",
                            value = "+${mode.squelchMarginDb} dB",
                            onClick = { dialog = CwModeDialog.SQUELCH_MARGIN },
                        )
                    }
                    if (mode.squelchMode == CwSquelchMode.MANUAL) {
                        SectionDivider()
                        SettingsRow(
                            label = "Open above level",
                            description = "The tone level that opens the squelch, in dB below full scale. " +
                                "Set it between the noise floor and the tone shown below",
                            value = dbLabel(mode.squelchLevelDb.toDouble()),
                            onClick = { dialog = CwModeDialog.SQUELCH_LEVEL },
                        )
                    }
                    SectionDivider()
                    // Live, from the decoder: the numbers the settings above act on.
                    SettingsRow(
                        label = "Now",
                        description = if (state.engine.listening) {
                            squelchReadout(state.engine.levelDb, state.engine.noiseFloorDb, state.engine.squelchOpen)
                        } else {
                            "Not listening"
                        },
                    )
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth()) {
            SettingsRow(
                label = "Reset to standard",
                description = "${cwModeSummary(CwModePrefs())} · Farnsworth off · automatic squelch",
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
        CwModeDialog.SQUELCH_MODE -> ListPickerDialog(
            title = "Squelch",
            items = SQUELCH_MODE_ORDER.map(::squelchModeName),
            selectedIndex = SQUELCH_MODE_ORDER.indexOf(mode.squelchMode),
            onDismiss = { dialog = null },
            onSelect = { index ->
                state.updateMode { it.copy(squelchMode = SQUELCH_MODE_ORDER[index]) }
                dialog = null
            },
        )
        CwModeDialog.SQUELCH_MARGIN -> NumberInputDialog(
            title = "Open above noise",
            suffix = "dB",
            initialValue = mode.squelchMarginDb,
            min = CwModePrefs.MIN_SQUELCH_MARGIN_DB,
            max = CwModePrefs.MAX_SQUELCH_MARGIN_DB,
            onDismiss = { dialog = null },
            onSave = { db ->
                state.updateMode { it.copy(squelchMarginDb = db) }
                dialog = null
            },
        )
        // Entered as a positive number of dB below full scale: the shared number
        // dialog takes digits only, and "40 below" is how the level is described.
        CwModeDialog.SQUELCH_LEVEL -> NumberInputDialog(
            title = "Open above level",
            suffix = "dB below full scale",
            initialValue = -mode.squelchLevelDb,
            min = -CwModePrefs.MAX_SQUELCH_LEVEL_DB,
            max = -CwModePrefs.MIN_SQUELCH_LEVEL_DB,
            onDismiss = { dialog = null },
            onSave = { below ->
                state.updateMode { it.copy(squelchLevelDb = -below) }
                dialog = null
            },
        )
        null -> {}
    }
}

private enum class CwModeDialog { SPEED, FARNSWORTH, TONE, SQUELCH_MODE, SQUELCH_MARGIN, SQUELCH_LEVEL }
