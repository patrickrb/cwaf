package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwCopy
import radio.ks3ckc.cwaf.cw.CwSquelchMode
import radio.ks3ckc.cwaf.cw.cwCopy

/**
 * How the waterfall and its tune marker look, and what the receive chip says.
 * The tester could not see the tune line at all: it was drawn in the signals'
 * own colour, 1.5 pixels wide.
 */
class WaterfallLookTest {

    // ---- colours ----

    @Test
    fun theRamp_runsFromTheBackgroundToWhite() {
        assertThat(waterfallColor(0f)).isEqualTo(WaterfallBackground)
        assertThat(waterfallColor(1f)).isEqualTo(Color.White)
        // Out-of-range levels are held at the ends.
        assertThat(waterfallColor(-3f)).isEqualTo(WaterfallBackground)
        assertThat(waterfallColor(7f)).isEqualTo(Color.White)
    }

    @Test
    fun aStrongerSignal_isNeverDarker() {
        var previous = waterfallColor(0f).luminance()
        for (step in 1..100) {
            val now = waterfallColor(step / 100f).luminance()
            assertThat(now).isAtLeast(previous - 1e-4f)
            previous = now
        }
    }

    @Test
    fun theTuneMarker_isNotAColourTheWaterfallDraws() {
        // Amber against a blue-to-white ramp: no level's colour comes near it.
        for (step in 0..100) {
            val c = waterfallColor(step / 100f)
            val distance = kotlin.math.abs(c.red - TuneMarkerColor.red) +
                kotlin.math.abs(c.green - TuneMarkerColor.green) +
                kotlin.math.abs(c.blue - TuneMarkerColor.blue)
            assertThat(distance).isGreaterThan(0.5f)
        }
    }

    @Test
    fun theFaintestDrawnLevel_isAboveZero_soTheNoiseFloorCostsNoDrawing() {
        assertThat(WATERFALL_MIN_LEVEL).isGreaterThan(0f)
        assertThat(WATERFALL_MIN_LEVEL).isLessThan(0.1f)
    }

    // ---- marker geometry ----

    @Test
    fun theMarker_sitsOnTheTone_withThePassbandEitherSide() {
        // 650 Hz ± 75 Hz on a 3000 Hz waterfall 600 px wide: 5 px per 25 Hz.
        val marker = tuneMarker(toneHz = 650.0, halfWidthHz = 75.0, spanHz = 3000.0, widthPx = 600f)
        assertThat(marker.centerX).isWithin(0.01f).of(130f)
        assertThat(marker.passbandLeft).isWithin(0.01f).of(115f)
        assertThat(marker.passbandRight).isWithin(0.01f).of(145f)
    }

    @Test
    fun theMarker_staysInsideTheWaterfall_atEitherEdge() {
        val low = tuneMarker(toneHz = 30.0, halfWidthHz = 75.0, spanHz = 3000.0, widthPx = 600f)
        assertThat(low.passbandLeft).isEqualTo(0f)
        assertThat(low.centerX).isGreaterThan(0f)

        val high = tuneMarker(toneHz = 2990.0, halfWidthHz = 75.0, spanHz = 3000.0, widthPx = 600f)
        assertThat(high.passbandRight).isEqualTo(600f)
        assertThat(high.centerX).isLessThan(600f)
    }

    @Test
    fun theMarker_widensWithTheDecodersPassband() {
        val slow = tuneMarker(700.0, 40.0, 3000.0, 600f)
        val fast = tuneMarker(700.0, 200.0, 3000.0, 600f)
        assertThat(fast.passbandRight - fast.passbandLeft).isGreaterThan(slow.passbandRight - slow.passbandLeft)
        assertThat(fast.centerX).isEqualTo(slow.centerX)
    }

    @Test
    fun thePointer_goesToTheStationTheDecoderFound_whileTheWindowStaysOnTheTone() {
        val marker = tuneMarker(toneHz = 650.0, halfWidthHz = 100.0, spanHz = 3000.0, widthPx = 600f, listeningHz = 700.0)
        assertThat(marker.centerX).isWithin(0.01f).of(140f)
        assertThat(marker.passbandLeft).isWithin(0.01f).of(110f)
        assertThat(marker.passbandRight).isWithin(0.01f).of(150f)
    }

    @Test
    fun thePointer_neverLeavesItsWindow() {
        val above = tuneMarker(toneHz = 650.0, halfWidthHz = 100.0, spanHz = 3000.0, widthPx = 600f, listeningHz = 900.0)
        assertThat(above.centerX).isEqualTo(above.passbandRight)
        val below = tuneMarker(toneHz = 650.0, halfWidthHz = 100.0, spanHz = 3000.0, widthPx = 600f, listeningHz = 100.0)
        assertThat(below.centerX).isEqualTo(below.passbandLeft)
    }

    // ---- what the decoder is copying ----

    @Test
    fun theCopyLabel_saysWhereTheStationIs_andItsSpeedOnceKnown() {
        assertThat(copyLabel(null)).isNull()
        assertThat(copyLabel(CwCopy(toneHz = 712, wpm = null))).isEqualTo("712 Hz")
        assertThat(copyLabel(CwCopy(toneHz = 712, wpm = 23))).isEqualTo("712 Hz · 23 WPM")
    }

    @Test
    fun cwCopy_isOnlyThereWhileTheDecoderHasAStation() {
        assertThat(cwCopy(locked = false, toneHz = 650.0, speedWpm = 20.0)).isNull()
        assertThat(cwCopy(locked = true, toneHz = 711.6, speedWpm = null)).isEqualTo(CwCopy(712, null))
        assertThat(cwCopy(locked = true, toneHz = 711.6, speedWpm = 22.6)).isEqualTo(CwCopy(712, 23))
    }

    // ---- the receive chip ----

    @Test
    fun theChip_saysWhyTheRxPaneIsQuiet() {
        assertThat(rxChip(listening = false, squelchOpen = false, CwSquelchMode.AUTO)).isEqualTo(RxChip.IDLE)
        assertThat(rxChip(listening = true, squelchOpen = true, CwSquelchMode.AUTO)).isEqualTo(RxChip.RX)
        assertThat(rxChip(listening = true, squelchOpen = false, CwSquelchMode.AUTO)).isEqualTo(RxChip.SQUELCHED)
        assertThat(rxChip(listening = true, squelchOpen = false, CwSquelchMode.SEMI)).isEqualTo(RxChip.SQUELCHED)
        assertThat(rxChip(listening = true, squelchOpen = false, CwSquelchMode.MANUAL)).isEqualTo(RxChip.SQUELCHED)
    }

    @Test
    fun withTheSquelchOff_theChipNeverSaysSquelched() {
        assertThat(rxChip(listening = true, squelchOpen = false, CwSquelchMode.OFF)).isEqualTo(RxChip.RX)
        assertThat(rxChip(listening = false, squelchOpen = true, CwSquelchMode.OFF)).isEqualTo(RxChip.IDLE)
    }

    @Test
    fun theChipLabels_areWhatAnOperatorReadsOnARig() {
        assertThat(RxChip.entries.map { it.label }).containsExactly("IDLE", "RX", "SQL").inOrder()
    }
}
