package radio.ks3ckc.cwaf.ui.cw

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.MainViewModel
import com.k1af.ft8af.database.OperationBand
import com.k1af.ft8af.rigs.BaseRigOperation
import radio.ks3ckc.cwaf.theme.BgSurface2
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.SignalSoft
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.theme.TextPrimary
import radio.ks3ckc.cwaf.ui.components.FT8AFBottomSheet
import radio.ks3ckc.cwaf.ui.components.formatMhz
import radio.ks3ckc.cwaf.ui.components.selectBandIndex

/**
 * One amateur band, the frequency the band picker puts the signal on in it
 * ([onAirHz]), and its edges ([lowHz]..[highHz], the widest allocation of any
 * region — the same limits the chassis names the band by). The edges keep the
 * dial steppers on the band; they are not a band plan and say nothing about
 * where CW is allowed.
 */
internal data class CwBand(val name: String, val onAirHz: Long, val lowHz: Long, val highHz: Long)

/**
 * The bands the picker offers, each with a frequency to start on: the band's
 * CW QRP centre of activity in the IARU Region 1 HF band plan (6m: the CW
 * calling frequency). They are places to start listening, not a band plan —
 * the operator tunes from there with the rig's VFO or the Operate screen's
 * dial steppers, and the app follows the dial when rig control is connected.
 *
 * These are the frequencies the signal goes on, not dial frequencies. The rig
 * is put in USB, the waterfall shows the 3 kHz above the dial, and a keyed
 * tone goes out at dial + tone; so a pick puts the dial one tone below the
 * listed frequency ([bandPickDialHz]), and the signal on it.
 *
 * The chassis' own band list (assets/bands.txt) holds FT8 dial frequencies, so
 * it is not what a CW picker should offer. A fresh install starts with its
 * dial on the 20m entry (`GeneralVariables.DEFAULT_BAND`; a unit test holds the
 * two together), so until a band is picked or a stepper pressed the signal is
 * one tone above it, and the readout says so.
 */
internal val CW_BANDS: List<CwBand> = listOf(
    CwBand("160m", 1_836_000, 1_800_000, 2_000_000),
    CwBand("80m", 3_560_000, 3_500_000, 4_000_000),
    CwBand("40m", 7_030_000, 7_000_000, 7_300_000),
    CwBand("30m", 10_116_000, 10_100_000, 10_150_000),
    CwBand("20m", 14_060_000, 14_000_000, 14_350_000),
    CwBand("17m", 18_086_000, 18_068_000, 18_168_000),
    CwBand("15m", 21_060_000, 21_000_000, 21_450_000),
    CwBand("12m", 24_906_000, 24_890_000, 24_990_000),
    CwBand("10m", 28_060_000, 28_000_000, 29_700_000),
    CwBand("6m", 50_090_000, 50_000_000, 54_000_000),
)

/** The chassis' name for the band [hz] is in, e.g. "20m". */
internal fun bandNameOf(hz: Long): String = BaseRigOperation.getMeterFromFreq(hz)

/** The picker entry for the band [hz] is in, or null when it is on none of them. */
internal fun cwBandOf(hz: Long): CwBand? {
    val name = bandNameOf(hz)
    return CW_BANDS.firstOrNull { it.name == name }
}

/** Where a pick of [band] puts the dial: one tone below the band's frequency, so the signal is on it. */
internal fun bandPickDialHz(band: CwBand, toneHz: Int): Long = dialForOnAirHz(band.onAirHz, toneHz)

/**
 * Tune to [band] through the chassis' own band-change path, so everything a
 * band change means there happens here too: the frequency is saved, observers
 * are told, and the rig is retuned when rig control (CAT / RTS / DTR) is on.
 * What the chassis is given is the dial that puts a tone of [toneHz] on the
 * band's frequency ([bandPickDialHz]). [OperationBand.getIndexByFreq] adds the
 * frequency to the chassis' list when it is not already on it.
 */
internal fun selectCwBand(mainViewModel: MainViewModel, context: Context, band: CwBand, toneHz: Int) {
    selectBandIndex(mainViewModel, context, OperationBand.getIndexByFreq(bandPickDialHz(band, toneHz)))
}

/**
 * The current dial frequency in Hz, as observable state. It lives in the
 * chassis (`GeneralVariables.band`), which announces every change — a pick in
 * [CwBandSheet], or the rig's VFO when rig control is connected — on
 * `mutableBandChange`. That LiveData carries a band-list index, which can
 * repeat while the frequency moves, so the frequency is re-read on every
 * announcement instead of keying off the announced value.
 *
 * One change is not announced there: at startup the saved band is read from
 * the database on a background thread and written straight into
 * `GeneralVariables.band`. [configLoaded] is the chassis' signal that that read
 * has finished (`MainViewModel.mutableConfigLoaded`); pass it so a screen that
 * drew first does not keep showing the default.
 */
@Composable
internal fun rememberDialHz(configLoaded: LiveData<Boolean>? = null): Long {
    var dialHz by remember { mutableLongStateOf(GeneralVariables.band) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, configLoaded) {
        val reread = Observer<Any?> { dialHz = GeneralVariables.band }
        GeneralVariables.mutableBandChange.observe(owner, reread)
        configLoaded?.observe(owner, reread)
        // Catch a change made between the first read above and the observers attaching.
        dialHz = GeneralVariables.band
        onDispose {
            GeneralVariables.mutableBandChange.removeObserver(reread)
            configLoaded?.removeObserver(reread)
        }
    }
    return dialHz
}

/**
 * Band picker: one tile per entry in [CW_BANDS], the band the signal is in
 * ([currentOnAirHz]) highlighted. Fills its parent (scrim + bottom sheet), so
 * it is hosted by [CwafApp] above the whole screen rather than inside Operate.
 */
@Composable
internal fun CwBandSheet(
    visible: Boolean,
    currentOnAirHz: Long,
    onDismiss: () -> Unit,
    onSelect: (CwBand) -> Unit,
) {
    FT8AFBottomSheet(visible = visible, onDismiss = onDismiss) {
        val current = cwBandOf(currentOnAirHz)
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                "BAND", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                fontFamily = GeistMonoFamily, modifier = Modifier.padding(bottom = 4.dp),
            )
            CW_BANDS.chunked(BAND_TILES_PER_ROW).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { band ->
                        val selected = band == current
                        Column(
                            Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(10.dp))
                                .background(if (selected) SignalSoft else BgSurface2)
                                .border(1.dp, if (selected) Signal else Border, RoundedCornerShape(10.dp))
                                .clickable { onSelect(band) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                band.name, color = if (selected) Signal else TextPrimary,
                                fontSize = 15.sp, fontWeight = FontWeight.Bold, fontFamily = GeistMonoFamily,
                            )
                            Text(formatMhz(band.onAirHz), color = TextMuted, fontSize = 10.sp, fontFamily = GeistMonoFamily)
                        }
                    }
                }
            }
            Text(
                BAND_SHEET_HELP,
                color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

private const val BAND_TILES_PER_ROW = 5

/** The note under the band tiles: what a pick does, and what the Operate readout means. */
internal const val BAND_SHEET_HELP =
    "Each band opens with your signal on its CW QRP frequency. The readout is the frequency " +
        "you send and listen on: the rig's dial plus the tone, since the tone is keyed through " +
        "the rig in USB. The dial is shown under it; set the rig to that if you tune by hand. " +
        "With rig control connected the rig follows, and the readout tracks the VFO as you " +
        "tune. The – and + move your signal 1 kHz at a time; changing the tone moves your " +
        "signal, not the rig. Without rig control, this sets the band your QSOs are logged on."
