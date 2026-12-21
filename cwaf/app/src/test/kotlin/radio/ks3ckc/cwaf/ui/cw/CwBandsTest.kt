package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import com.k1af.ft8af.GeneralVariables
import org.junit.Test

/** The CW band picker's table and the band readout derived from the dial frequency. */
class CwBandsTest {

    @Test
    fun everyPickerFrequency_isInsideTheBandItIsFiledUnder() {
        // The name on a tile is typed by hand; the band a frequency is in comes
        // from the chassis. A typo in either would tune one band while showing
        // (and logging) another.
        CW_BANDS.forEach { band ->
            assertWithMessage("%s Hz", band.dialHz).that(bandNameOf(band.dialHz)).isEqualTo(band.name)
        }
    }

    @Test
    fun eachBand_isOfferedOnce() {
        assertThat(CW_BANDS.map { it.name }).containsNoDuplicates()
    }

    @Test
    fun bands_runFromLowestFrequencyToHighest() {
        assertThat(CW_BANDS.map { it.dialHz }).isInStrictOrder()
    }

    @Test
    fun aFreshInstall_startsOnThePickers20mFrequency_notOnFt8() {
        val twentyMetres = CW_BANDS.single { it.name == "20m" }
        assertThat(GeneralVariables.DEFAULT_BAND).isEqualTo(twentyMetres.dialHz)
        assertThat(GeneralVariables.DEFAULT_BAND).isNotEqualTo(14_074_000L)
    }

    @Test
    fun bandLabel_isFrequencyThenBand() {
        assertThat(cwBandLabel(14_060_000)).isEqualTo("14.060 MHz · 20m")
        assertThat(cwBandLabel(7_030_000)).isEqualTo("7.030 MHz · 40m")
        assertThat(cwBandLabel(50_090_000)).isEqualTo("50.090 MHz · 6m")
    }

    @Test
    fun bandLabel_followsTheVfo_withinABand() {
        // With rig control connected the dial moves off the picker frequency.
        assertThat(cwBandLabel(14_025_300)).isEqualTo("14.025 MHz · 20m")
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
}
