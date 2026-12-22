package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.k1af.ft8af.GeneralVariables
import org.junit.Test

/**
 * The CW band picker's table, where a pick puts the dial, and the band named
 * from a frequency. The readout's own wording is [CwOnAirTest]'s.
 */
class CwBandsTest {

    @Test
    fun everyPickerFrequency_isInsideTheBandItIsFiledUnder() {
        // The name on a tile is typed by hand; the band a frequency is in comes
        // from the chassis. A typo in either would tune one band while showing
        // (and logging) another.
        CW_BANDS.forEach { band ->
            assertWithMessage("%s Hz", band.onAirHz).that(bandNameOf(band.onAirHz)).isEqualTo(band.name)
        }
    }

    @Test
    fun eachBand_isOfferedOnce() {
        assertThat(CW_BANDS.map { it.name }).containsNoDuplicates()
    }

    @Test
    fun bands_runFromLowestFrequencyToHighest() {
        assertThat(CW_BANDS.map { it.onAirHz }).isInStrictOrder()
    }

    @Test
    fun aFreshInstall_startsWithItsDialOnThePickers20mFrequency_notOnFt8() {
        // The chassis' default is a dial frequency. Until a band is picked the
        // signal is therefore one tone above the 20m entry, and the readout
        // says so; picking 20m puts the signal on it.
        val twentyMetres = CW_BANDS.single { it.name == "20m" }
        assertThat(GeneralVariables.DEFAULT_BAND).isEqualTo(twentyMetres.onAirHz)
        assertThat(GeneralVariables.DEFAULT_BAND).isNotEqualTo(14_074_000L)
        assertThat(bandReadoutDescription(GeneralVariables.DEFAULT_BAND, CwModePrefs.DEFAULT_TONE_HZ))
            .isEqualTo("Band, 20m, signal on 14.060.65 MHz, USB dial 14.060.00 MHz")
    }

    @Test
    fun bandReadout_isBandThenSignalThenDial() {
        assertThat(bandReadoutDescription(bandPickDialHz(band("20m"), 650), 650))
            .isEqualTo("Band, 20m, signal on 14.060.00 MHz, USB dial 14.059.35 MHz")
        assertThat(bandReadoutDescription(bandPickDialHz(band("40m"), 650), 650))
            .isEqualTo("Band, 40m, signal on 7.030.00 MHz, USB dial 7.029.35 MHz")
        assertThat(bandReadoutDescription(bandPickDialHz(band("6m"), 650), 650))
            .isEqualTo("Band, 6m, signal on 50.090.00 MHz, USB dial 50.089.35 MHz")
    }

    @Test
    fun bandReadout_followsTheVfo_withinABand() {
        // With rig control connected the dial moves off the picker frequency.
        assertThat(bandReadoutDescription(14_025_300, 650))
            .isEqualTo("Band, 20m, signal on 14.025.95 MHz, USB dial 14.025.30 MHz")
    }

    // ---- where a pick puts the dial ----

    private fun band(name: String) = CW_BANDS.single { it.name == name }

    private val tones = listOf(CwModePrefs.MIN_TONE_HZ, CwModePrefs.DEFAULT_TONE_HZ, 800, CwModePrefs.MAX_TONE_HZ)

    @Test
    fun aPick_putsTheSignalOnTheBandsFrequency_andTheDialOneToneBelowIt() {
        assertThat(bandPickDialHz(band("20m"), 800)).isEqualTo(14_059_200L)
        assertThat(bandPickDialHz(band("20m"), 650)).isEqualTo(14_059_350L)
        assertThat(bandPickDialHz(band("40m"), 650)).isEqualTo(7_029_350L)
        for (band in CW_BANDS) for (tone in tones) {
            assertWithMessage("${band.name} at $tone Hz")
                .that(onAirHz(bandPickDialHz(band, tone), tone)).isEqualTo(band.onAirHz)
        }
    }

    @Test
    fun aPicksDial_isStillInsideTheBand_whateverTheTone() {
        // The chassis names the band from the dial it is given (it restores a
        // per-band output level by that name), and the steppers take their
        // edges from it.
        for (band in CW_BANDS) for (tone in tones) {
            val dial = bandPickDialHz(band, tone)
            assertWithMessage("${band.name} at $tone Hz").that(bandNameOf(dial)).isEqualTo(band.name)
            assertWithMessage("${band.name} at $tone Hz").that(bandEdgesOf(dial)).isEqualTo(band.lowHz..band.highHz)
        }
    }

    @Test
    fun pickerHighlight_followsTheBand_notTheExactFrequency() {
        val twentyMetres = CW_BANDS.single { it.name == "20m" }
        assertThat(cwBandOf(14_060_000)).isEqualTo(twentyMetres)
        assertThat(cwBandOf(14_025_300)).isEqualTo(twentyMetres)
        assertThat(cwBandOf(7_010_000)?.name).isEqualTo("40m")
    }

    @Test
    fun pickerHighlightsNothing_onABandItDoesNotOffer() {
        // 60m (5.357 MHz) is a real band the picker has no tile for.
        assertThat(cwBandOf(5_357_000)).isNull()
    }

    @Test
    fun everyBandsEdges_areInsideWhatTheChassisCallsThatBand() {
        // The dial steppers stop at these; the readout and the log name the
        // band from the chassis, and the two must not disagree at an edge.
        for (band in CW_BANDS) {
            assertWithMessage("${band.name} bottom").that(bandNameOf(band.lowHz)).isEqualTo(band.name)
            assertWithMessage("${band.name} top").that(bandNameOf(band.highHz)).isEqualTo(band.name)
            assertWithMessage(band.name).that(band.lowHz).isLessThan(band.highHz)
        }
    }

    @Test
    fun bands_doNotOverlap() {
        CW_BANDS.zipWithNext { lower, upper ->
            assertWithMessage("${lower.name} / ${upper.name}").that(lower.highHz).isLessThan(upper.lowHz)
        }
    }

    @Test
    fun everyBandsStartingFrequency_leavesTheWaterfallInsideTheBand() {
        // The waterfall is the 3 kHz above the dial, and a pick leaves the dial
        // one tone below the band's frequency.
        for (band in CW_BANDS) for (tone in tones) {
            val dial = bandPickDialHz(band, tone)
            assertWithMessage("${band.name} at $tone Hz").that(dial).isAtLeast(band.lowHz)
            assertWithMessage("${band.name} at $tone Hz").that(dial + 3_000).isAtMost(band.highHz)
        }
    }

    @Test
    fun theReadoutsCaption_offTheAmateurBands_namesNoBand() {
        // The chassis has no name for 0 Hz, the dial before anything has set it.
        assertThat(bandNameOf(0)).isEmpty()
        assertThat(dialCaptions(0, 0).first()).isEqualTo("USB dial 0.000.00")
    }
}
