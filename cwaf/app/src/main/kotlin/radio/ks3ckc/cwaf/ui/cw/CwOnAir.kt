package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextPrimary
import java.util.Locale

/*
 * The frequency the signal is on, as opposed to the one on the rig's dial.
 *
 * CWAF sends CW by keying an audio tone through the rig's sideband transmitter,
 * and copies it by listening for the same tone in the receiver's audio. The
 * chassis puts the rig in USB (its data mode on rigs that have one) on every
 * band change and has no path that selects anything else, so a tone of T Hz
 * goes out T Hz above the dial, and a station copied at T Hz is there too. A
 * rig in its own CW mode adds that offset itself and shows the result; this is
 * the number that agrees with it, with the other station's dial, and with a
 * spot.
 *
 * The chassis' record of the frequency (`GeneralVariables.band`, the saved
 * `bandFreq`) and everything sent to the rig stay the dial. Only the screen
 * converts. The app never reads the rig's mode, so it cannot tell when the
 * operator has put the rig in LSB by hand, where the signal is the tone below
 * the dial instead.
 */

/** The sideband the chassis puts the rig in, as the readout names it. */
internal const val SIDEBAND_LABEL = "USB"

/** The frequency a tone of [toneHz] is on with the rig's dial on [dialHz]. */
internal fun onAirHz(dialHz: Long, toneHz: Int): Long = dialHz + toneHz

/** The dial frequency that puts a tone of [toneHz] on [onAirHz]. */
internal fun dialForOnAirHz(onAirHz: Long, toneHz: Int): Long = (onAirHz - toneHz).coerceAtLeast(0)

/**
 * A frequency the way a rig's display writes it, to the nearest 10 Hz:
 * MHz, kHz, then tens of Hz, e.g. "14.060.80" for 14 060 800 Hz.
 */
internal fun radioFrequencyLabel(hz: Long): String {
    val tensOfHz = (hz.coerceAtLeast(0) + 5) / 10
    return String.format(Locale.US, "%d.%03d.%02d", tensOfHz / 100_000, tensOfHz / 100 % 1_000, tensOfHz % 100)
}

/**
 * The line under the on-air frequency: the band the signal is in and where the
 * rig's dial is, which is what an operator tuning the rig by hand sets it to.
 * Fullest first, e.g. "20m · USB dial 14.059.35"; the readout shows the first
 * that fits its width. Off the amateur bands there is no band to name.
 */
internal fun dialCaptions(dialHz: Long, toneHz: Int): List<String> {
    val dial = "dial ${radioFrequencyLabel(dialHz)}"
    val band = bandNameOf(onAirHz(dialHz, toneHz))
    return listOfNotNull(
        "$band · $SIDEBAND_LABEL $dial".takeIf { band.isNotBlank() },
        "$SIDEBAND_LABEL $dial",
        dial,
    )
}

/** The first of [candidates] that [fits]; the last one when none does. */
internal fun <T> firstThatFits(candidates: List<T>, fits: (T) -> Boolean): T =
    candidates.firstOrNull(fits) ?: candidates.last()

/**
 * How a screen reader hears the readout: the band, the frequency the signal is
 * on, and the dial, e.g. "Band, 20m, signal on 14.060.00 MHz, USB dial
 * 14.059.35 MHz".
 */
internal fun bandReadoutDescription(dialHz: Long, toneHz: Int): String {
    val onAir = onAirHz(dialHz, toneHz)
    val band = bandNameOf(onAir)
    return buildString {
        append("Band, ")
        if (band.isNotBlank()) append(band).append(", ")
        append("signal on ${radioFrequencyLabel(onAir)} MHz, ")
        append("$SIDEBAND_LABEL dial ${radioFrequencyLabel(dialHz)} MHz")
    }
}

/** The band a QSO made with the dial on [dialHz] is logged on: the one the signal was in. */
internal fun loggedBandName(dialHz: Long, toneHz: Int): String = bandNameOf(onAirHz(dialHz, toneHz))

/**
 * The Operate screen's frequency readout: the frequency the signal is on, large,
 * over the band and the dial it comes from. It follows the dial (the rig's VFO,
 * a band pick, a stepper press) and the tone: retuning the tone moves the
 * signal, not the rig.
 */
@Composable
internal fun OnAirReadout(dialHz: Long, toneHz: Int, modifier: Modifier = Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(
            radioFrequencyLabel(onAirHz(dialHz, toneHz)), color = TextPrimary, fontSize = 14.sp,
            fontFamily = GeistMonoFamily, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
        )
        DialCaption(dialHz, toneHz)
    }
}

/**
 * The caption under the frequency. The readout shares its row with the TEST and
 * TX buttons, and on a narrow phone, or with large text, the full caption does
 * not fit; it is measured, and the fullest form that fits is shown, so nothing
 * is cut off mid-number.
 */
@Composable
private fun DialCaption(dialHz: Long, toneHz: Int) {
    val measurer = rememberTextMeasurer()
    // The style the Text below draws in, so what is measured is what is drawn.
    val style = LocalTextStyle.current.merge(
        TextStyle(color = TextFaint, fontSize = 9.sp, fontFamily = GeistMonoFamily),
    )
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val widthPx = constraints.maxWidth
        val caption = remember(dialHz, toneHz, widthPx, style, measurer) {
            firstThatFits(dialCaptions(dialHz, toneHz)) { text ->
                measurer.measure(text, style, maxLines = 1, softWrap = false).size.width <= widthPx
            }
        }
        Text(caption, style = style, maxLines = 1, softWrap = false)
    }
}
