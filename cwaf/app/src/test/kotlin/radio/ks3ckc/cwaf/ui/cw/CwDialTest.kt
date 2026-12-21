package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The Operate screen's dial steppers: where a press lands, and how the stepper
 * holds what it asked for. Pure logic; sending the frequency to the chassis and
 * the rig is [CwDialChassisTest]'s, the buttons [CwScreensWiringTest]'s.
 */
class CwDialTest {

    // ---- where a press lands ----

    @Test
    fun aPress_movesOneKilohertz() {
        assertThat(steppedDialHz(14_060_000, +1)).isEqualTo(14_061_000)
        assertThat(steppedDialHz(14_060_000, -1)).isEqualTo(14_059_000)
    }

    @Test
    fun aDialBetweenSteps_landsOnTheNextRoundKilohertz() {
        // Left there by the rig's VFO.
        assertThat(steppedDialHz(14_060_300, +1)).isEqualTo(14_061_000)
        assertThat(steppedDialHz(14_060_300, -1)).isEqualTo(14_060_000)
        assertThat(steppedDialHz(7_029_990, +1)).isEqualTo(7_030_000)
        assertThat(steppedDialHz(7_029_990, -1)).isEqualTo(7_029_000)
    }

    @Test
    fun aPress_stopsAtTheBottomOfTheBand() {
        assertThat(steppedDialHz(14_000_400, -1)).isEqualTo(14_000_000)
        assertThat(steppedDialHz(14_000_000, -1)).isEqualTo(14_000_000)
    }

    @Test
    fun aPress_stopsWhereTheWaterfallWouldLeaveTheTopOfTheBand() {
        // 20m ends at 14.350; the waterfall, and a keyed tone, sit in the 3 kHz above the dial.
        assertThat(steppedDialHz(14_346_000, +1)).isEqualTo(14_347_000)
        assertThat(steppedDialHz(14_346_500, +1)).isEqualTo(14_347_000)
        assertThat(steppedDialHz(14_347_000, +1)).isEqualTo(14_347_000)
    }

    @Test
    fun aDialTheRigLeftInTheLastFewKilohertz_canStepBackDown_butNotFurtherUp() {
        assertThat(steppedDialHz(14_349_000, +1)).isEqualTo(14_349_000)
        assertThat(steppedDialHz(14_349_000, -1)).isEqualTo(14_348_000)
    }

    @Test
    fun offTheBandsThePickerOffers_thereIsNoEdgeToStopAt() {
        // 60m: a real band, no tile, so no edges.
        assertThat(bandEdgesOf(5_357_000)).isNull()
        assertThat(steppedDialHz(5_357_000, +1)).isEqualTo(5_358_000)
        assertThat(steppedDialHz(5_357_000, -1)).isEqualTo(5_356_000)
        assertThat(steppedDialHz(300, -1)).isEqualTo(0)
    }

    @Test
    fun aPressInNoDirection_orWithNoStep_changesNothing() {
        assertThat(steppedDialHz(14_060_300, 0)).isEqualTo(14_060_300)
        assertThat(steppedDialHz(14_060_300, +1, stepHz = 0)).isEqualTo(14_060_300)
    }

    @Test
    fun everyBandsStartingFrequency_canBeSteppedBothWays() {
        for (band in CW_BANDS) {
            assertWithMessage("${band.name} up").that(steppedDialHz(band.dialHz, +1)).isEqualTo(band.dialHz + 1_000)
            assertWithMessage("${band.name} down").that(steppedDialHz(band.dialHz, -1)).isEqualTo(band.dialHz - 1_000)
        }
    }

    @Test
    fun bandEdges_areTheBandTheFrequencyIsIn() {
        assertThat(bandEdgesOf(14_060_000)).isEqualTo(14_000_000L..14_350_000L)
        assertThat(bandEdgesOf(7_030_000)).isEqualTo(7_000_000L..7_300_000L)
        assertThat(bandEdgesOf(14_000_000)).isNotNull()
        assertThat(bandEdgesOf(14_350_000)).isNotNull()
    }

    @Test
    fun justOutsideABand_thereAreNoEdges_thoughTheChassisStillNamesTheBand() {
        // The chassis calls 6.999 MHz "40m" (the nearest band by wavelength).
        // Going by that name would pin a dial there to the band's bottom edge.
        assertThat(bandNameOf(6_999_000)).isEqualTo("40m")
        assertThat(bandEdgesOf(6_999_000)).isNull()
        assertThat(bandEdgesOf(14_350_001)).isNull()
        assertThat(steppedDialHz(6_999_000, -1)).isEqualTo(6_998_000)
        // Stepping up walks into the band, and from there the edges apply.
        assertThat(steppedDialHz(6_999_000, +1)).isEqualTo(7_000_000)
        assertThat(steppedDialHz(7_000_000, -1)).isEqualTo(7_000_000)
    }

    // ---- the stepper ----

    private class Recorder {
        val tuned = mutableListOf<Long>()
        val saved = mutableListOf<Long>()
        val stepper = DialStepper(tune = { tuned += it }, persist = { saved += it })
    }

    @Test
    fun aStep_tunesAtOnce_andHoldsWhatItAskedFor() {
        val r = Recorder()

        assertThat(r.stepper.step(+1, reportedHz = 14_060_000)).isTrue()

        assertThat(r.tuned).containsExactly(14_061_000L)
        assertThat(r.stepper.commandedHz).isEqualTo(14_061_000L)
        // Nothing is saved while the button may still be going.
        assertThat(r.saved).isEmpty()
    }

    @Test
    fun whileHolding_theReadoutIsTheCommandedFrequency_whateverIsReported() {
        val r = Recorder()
        r.stepper.step(+1, reportedHz = 14_060_000)

        // A poll reply already on its way still says 14.060.
        assertThat(r.stepper.dialHz(reportedHz = 14_060_000)).isEqualTo(14_061_000)
        assertThat(r.stepper.dialHz(reportedHz = 14_061_000)).isEqualTo(14_061_000)
    }

    @Test
    fun presses_countFromTheCommandedFrequency_notFromAStaleReport() {
        val r = Recorder()
        // Three quick presses, the rig still reporting where it started.
        repeat(3) { r.stepper.step(+1, reportedHz = 14_060_000) }

        assertThat(r.tuned).containsExactly(14_061_000L, 14_062_000L, 14_063_000L).inOrder()
        assertThat(r.stepper.commands).isEqualTo(3)
    }

    @Test
    fun settling_savesOnce_andGoesBackToWhatIsReported() {
        val r = Recorder()
        repeat(5) { r.stepper.step(-1, reportedHz = 7_030_000) }

        r.stepper.settle()

        assertThat(r.saved).containsExactly(7_025_000L)
        assertThat(r.stepper.commandedHz).isNull()
        assertThat(r.stepper.dialHz(reportedHz = 7_025_300)).isEqualTo(7_025_300)

        // Nothing held, nothing to save.
        r.stepper.settle()
        assertThat(r.saved).hasSize(1)
    }

    @Test
    fun aPressAtTheBandEdge_doesNothing() {
        val r = Recorder()

        assertThat(r.stepper.step(-1, reportedHz = 14_000_000)).isFalse()

        assertThat(r.tuned).isEmpty()
        assertThat(r.stepper.commandedHz).isNull()
        assertThat(r.stepper.commands).isEqualTo(0)
    }

    @Test
    fun withNothingHeld_theReadoutIsWhatIsReported() {
        assertThat(Recorder().stepper.dialHz(reportedHz = 21_060_000)).isEqualTo(21_060_000)
    }

    // ---- labels ----

    @Test
    fun theReadout_isTheFrequencyOverItsBand() {
        assertThat(dialMhzLabel(14_061_000)).isEqualTo("14.061")
        assertThat(dialBandCaption(14_061_000)).isEqualTo("MHz · 20m")
        assertThat(dialMhzLabel(7_030_000)).isEqualTo("7.030")
        assertThat(dialBandCaption(7_030_000)).isEqualTo("MHz · 40m")
    }

    @Test
    fun rigControl_isOnForCatAndTheSerialLineModes_notForVox() {
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.CAT)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.RTS)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.DTR)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.VOX)).isFalse()
    }
}
