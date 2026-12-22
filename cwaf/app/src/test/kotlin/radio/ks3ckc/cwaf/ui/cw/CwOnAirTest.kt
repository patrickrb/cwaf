package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The frequency the signal is on, worked out from the rig's dial and the tone,
 * and how the Operate readout writes the two. Pure logic; the readout on
 * screen is [CwScreensWiringTest]'s.
 */
class CwOnAirTest {

    private val tones = listOf(CwModePrefs.MIN_TONE_HZ, CwModePrefs.DEFAULT_TONE_HZ, 800, CwModePrefs.MAX_TONE_HZ)

    // ---- dial and signal ----

    @Test
    fun theSignal_isTheToneAboveTheDial() {
        // The report this came from: dial on 14.060.00, tone 800 Hz, and the
        // signal is on 14.060.80 — which is what a rig in CW mode would show.
        assertThat(onAirHz(14_060_000, 800)).isEqualTo(14_060_800L)
        assertThat(onAirHz(7_030_000, 650)).isEqualTo(7_030_650L)
    }

    @Test
    fun theDialForASignal_isTheToneBelowIt() {
        assertThat(dialForOnAirHz(14_060_000, 800)).isEqualTo(14_059_200L)
        assertThat(dialForOnAirHz(7_030_000, 650)).isEqualTo(7_029_350L)
    }

    @Test
    fun dialAndSignal_convertBackAndForth() {
        for (band in CW_BANDS) for (tone in tones) {
            val dial = dialForOnAirHz(band.onAirHz, tone)
            assertWithMessage("${band.name} at $tone Hz").that(onAirHz(dial, tone)).isEqualTo(band.onAirHz)
        }
    }

    @Test
    fun aDial_isNeverBelowZero() {
        assertThat(dialForOnAirHz(300, 800)).isEqualTo(0L)
    }

    // ---- how a frequency is written ----

    @Test
    fun aFrequency_isWrittenTheWayARigShowsIt_toTenHertz() {
        assertThat(radioFrequencyLabel(14_060_800)).isEqualTo("14.060.80")
        assertThat(radioFrequencyLabel(14_059_200)).isEqualTo("14.059.20")
        assertThat(radioFrequencyLabel(7_030_650)).isEqualTo("7.030.65")
        assertThat(radioFrequencyLabel(1_836_000)).isEqualTo("1.836.00")
        assertThat(radioFrequencyLabel(50_090_000)).isEqualTo("50.090.00")
        assertThat(radioFrequencyLabel(144_050_010)).isEqualTo("144.050.01")
    }

    @Test
    fun aFrequencyBetweenTensOfHertz_isRoundedToTheNearest() {
        // A rig's VFO reports to the hertz.
        assertThat(radioFrequencyLabel(14_060_804)).isEqualTo("14.060.80")
        assertThat(radioFrequencyLabel(14_060_805)).isEqualTo("14.060.81")
        // Rounding carries all the way up.
        assertThat(radioFrequencyLabel(14_059_996)).isEqualTo("14.060.00")
        assertThat(radioFrequencyLabel(9_999_999)).isEqualTo("10.000.00")
    }

    @Test
    fun noFrequency_isWrittenAsZero() {
        assertThat(radioFrequencyLabel(0)).isEqualTo("0.000.00")
        assertThat(radioFrequencyLabel(-5)).isEqualTo("0.000.00")
    }

    // ---- the caption under the readout ----

    @Test
    fun theCaption_namesTheBand_theSideband_andTheDial_fullestFirst() {
        assertThat(dialCaptions(14_059_200, 800))
            .containsExactly("20m · USB dial 14.059.20", "USB dial 14.059.20", "dial 14.059.20")
            .inOrder()
    }

    @Test
    fun theCaptionsBand_isTheOneTheSignalIsIn() {
        // The dial is just under 10m (the chassis calls that 11m); the signal is in it.
        assertThat(bandNameOf(27_999_500)).isEqualTo("11m")
        assertThat(dialCaptions(27_999_500, 800).first()).isEqualTo("10m · USB dial 27.999.50")
    }

    @Test
    fun theCaption_offTheAmateurBands_hasNoBandToName() {
        // The chassis has no name for 0 Hz, the dial before anything has set it.
        assertThat(bandNameOf(0)).isEmpty()
        assertThat(dialCaptions(0, 0)).containsExactly("USB dial 0.000.00", "dial 0.000.00").inOrder()
    }

    @Test
    fun everyFormOfTheCaption_givesTheDial() {
        // Whichever fits, an operator tuning by hand can read the dial off it.
        for (band in CW_BANDS) for (tone in tones) {
            val dial = bandPickDialHz(band, tone)
            for (caption in dialCaptions(dial, tone)) {
                assertWithMessage(caption).that(caption).endsWith("dial ${radioFrequencyLabel(dial)}")
            }
        }
    }

    @Test
    fun theCaptionShown_isTheFullestThatFits() {
        val captions = dialCaptions(14_059_200, 800)

        assertThat(firstThatFits(captions) { true }).isEqualTo("20m · USB dial 14.059.20")
        assertThat(firstThatFits(captions) { it.length <= 20 }).isEqualTo("USB dial 14.059.20")
        assertThat(firstThatFits(captions) { it.length <= 15 }).isEqualTo("dial 14.059.20")
    }

    @Test
    fun whenNoCaptionFits_theShortestIsShown() {
        assertThat(firstThatFits(dialCaptions(14_059_200, 800)) { false }).isEqualTo("dial 14.059.20")
    }

    @Test
    fun fitting_stopsAtTheFirstThatFits() {
        val tried = mutableListOf<Int>()

        val chosen = firstThatFits(listOf(30, 20, 10)) { tried += it; it <= 20 }

        assertThat(chosen).isEqualTo(20)
        assertThat(tried).containsExactly(30, 20).inOrder()
    }

    // ---- what a screen reader hears ----

    @Test
    fun theReadout_isRead_asBand_signal_andDial() {
        assertThat(bandReadoutDescription(14_060_000, 800))
            .isEqualTo("Band, 20m, signal on 14.060.80 MHz, USB dial 14.060.00 MHz")
        assertThat(bandReadoutDescription(7_029_350, 650))
            .isEqualTo("Band, 40m, signal on 7.030.00 MHz, USB dial 7.029.35 MHz")
    }

    @Test
    fun theReadout_followsTheVfo_withinABand() {
        // With rig control connected the dial moves off the picker frequency.
        assertThat(bandReadoutDescription(14_025_300, 650))
            .isEqualTo("Band, 20m, signal on 14.025.95 MHz, USB dial 14.025.30 MHz")
    }

    @Test
    fun theReadout_offTheAmateurBands_isReadWithoutABand() {
        assertThat(bandReadoutDescription(0, 0)).isEqualTo("Band, signal on 0.000.00 MHz, USB dial 0.000.00 MHz")
    }

    // ---- the log ----

    @Test
    fun aQso_isLoggedOnTheBandTheSignalWasIn() {
        assertThat(loggedBandName(14_059_350, 650)).isEqualTo("20m")
        assertThat(loggedBandName(7_030_000, 800)).isEqualTo("40m")
        // At a band's bottom edge the dial is outside the band and the signal in it.
        assertThat(loggedBandName(27_999_500, 800)).isEqualTo("10m")
    }

    // ---- the band sheet's note ----

    @Test
    fun theBandSheetsNote_saysTheReadoutIsDialPlusTone_inUsb() {
        assertThat(BAND_SHEET_HELP).contains("dial plus the tone")
        assertThat(BAND_SHEET_HELP).contains("USB")
        // And no longer what it said when the readout was the dial.
        assertThat(BAND_SHEET_HELP).doesNotContain("opens with the dial on")
    }
}
