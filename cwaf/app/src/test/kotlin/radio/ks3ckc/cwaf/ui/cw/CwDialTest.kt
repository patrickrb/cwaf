package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

/**
 * The Operate screen's dial steppers: where a press lands, and how the stepper
 * holds what it asked for. Pure logic; sending the frequency to the chassis and
 * the rig is [CwDialChassisTest]'s, the buttons [CwScreensWiringTest]'s.
 *
 * A press moves the signal, the tone above the dial, to a whole kilohertz. The
 * first group below has no tone, so there the dial is the signal: it pins down
 * the grid and the band edges. The second group is the same with a tone.
 */
class CwDialTest {

    private val tones = listOf(CwModePrefs.MIN_TONE_HZ, CwModePrefs.DEFAULT_TONE_HZ, 800, CwModePrefs.MAX_TONE_HZ)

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
        for (band in CW_BANDS) for (tone in tones) {
            // Where a pick of the band leaves the dial: the signal on the band's frequency.
            val dial = bandPickDialHz(band, tone)
            assertWithMessage("${band.name} up at $tone Hz")
                .that(steppedDialHz(dial, +1, toneHz = tone)).isEqualTo(dial + 1_000)
            assertWithMessage("${band.name} down at $tone Hz")
                .that(steppedDialHz(dial, -1, toneHz = tone)).isEqualTo(dial - 1_000)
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

    // ---- where a press lands, with a tone ----

    @Test
    fun aPress_movesTheSignalOneKilohertz_andTheDialWithIt() {
        // Dial 14.059.35 with a 650 Hz tone: the signal is on 14.060.00.
        assertThat(steppedDialHz(14_059_350, +1, toneHz = 650)).isEqualTo(14_060_350)
        assertThat(steppedDialHz(14_059_350, -1, toneHz = 650)).isEqualTo(14_058_350)
    }

    @Test
    fun aSignalBetweenSteps_landsOnTheNextRoundKilohertz() {
        // Dial on a round 14.060.00, tone 800 Hz: the signal is on 14.060.80.
        // Up puts it on 14.061.00, down on 14.060.00; the dial goes where that takes it.
        assertThat(steppedDialHz(14_060_000, +1, toneHz = 800)).isEqualTo(14_060_200)
        assertThat(steppedDialHz(14_060_000, -1, toneHz = 800)).isEqualTo(14_059_200)
        assertThat(onAirHz(14_060_200, 800)).isEqualTo(14_061_000L)
        assertThat(onAirHz(14_059_200, 800)).isEqualTo(14_060_000L)
    }

    @Test
    fun afterTheToneIsChanged_theNextPressSquaresTheSignalUpAgain() {
        // The signal was on 14.060.00 at 650 Hz; the tone went to 700, the dial stayed.
        assertThat(onAirHz(14_059_350, 700)).isEqualTo(14_060_050L)
        assertThat(steppedDialHz(14_059_350, +1, toneHz = 700)).isEqualTo(14_060_300)
        assertThat(steppedDialHz(14_059_350, -1, toneHz = 700)).isEqualTo(14_059_300)
    }

    @Test
    fun withATone_aPressStillStopsAtTheBottomOfTheBand() {
        // The signal on 14.001.00 steps to 14.000.00, which would take the
        // dial out of the band: it stops on the edge instead.
        assertThat(steppedDialHz(14_000_350, -1, toneHz = 650)).isEqualTo(14_000_000)
        assertThat(steppedDialHz(14_000_000, -1, toneHz = 650)).isEqualTo(14_000_000)
    }

    @Test
    fun withATone_aPressStillStopsWhereTheWaterfallWouldLeaveTheTopOfTheBand() {
        // The signal on 14.347.00: one more kilohertz would put the dial at
        // 14.347.35 and the waterfall's top past 14.350.
        assertThat(steppedDialHz(14_346_350, +1, toneHz = 650)).isEqualTo(14_347_000)
        assertThat(steppedDialHz(14_347_000, +1, toneHz = 650)).isEqualTo(14_347_000)
    }

    @Test
    fun whateverTheTone_steppingNeverTakesTheWaterfallOutOfTheBand() {
        for (band in CW_BANDS) for (tone in tones) {
            var up = band.highHz - 10_000
            var down = band.lowHz + 10_000
            repeat(40) {
                up = steppedDialHz(up, +1, toneHz = tone)
                down = steppedDialHz(down, -1, toneHz = tone)
            }
            assertWithMessage("${band.name} top at $tone Hz").that(up).isEqualTo(band.highHz - 3_000)
            assertWithMessage("${band.name} bottom at $tone Hz").that(down).isEqualTo(band.lowHz)
        }
    }

    @Test
    fun awayFromTheEdges_everyPressLeavesTheSignalOnAWholeKilohertz() {
        for (tone in tones) for (start in listOf(14_060_000L, 14_060_123L, 7_029_990L)) {
            for (direction in listOf(+1, -1)) {
                val signal = onAirHz(steppedDialHz(start, direction, toneHz = tone), tone)
                assertWithMessage("$start at $tone Hz, direction $direction").that(signal % 1_000).isEqualTo(0L)
            }
        }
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

        assertThat(r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 0)).isTrue()

        assertThat(r.tuned).containsExactly(14_061_000L)
        assertThat(r.stepper.commandedHz).isEqualTo(14_061_000L)
        // Nothing is saved while the button may still be going.
        assertThat(r.saved).isEmpty()
    }

    @Test
    fun whileHolding_theReadoutIsTheCommandedFrequency_whateverIsReported() {
        val r = Recorder()
        r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 0)

        // A poll reply already on its way still says 14.060.
        assertThat(r.stepper.dialHz(reportedHz = 14_060_000)).isEqualTo(14_061_000)
        assertThat(r.stepper.dialHz(reportedHz = 14_061_000)).isEqualTo(14_061_000)
    }

    @Test
    fun presses_countFromTheCommandedFrequency_notFromAStaleReport() {
        val r = Recorder()
        // Three quick presses, the rig still reporting where it started.
        repeat(3) { r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 0) }

        assertThat(r.tuned).containsExactly(14_061_000L, 14_062_000L, 14_063_000L).inOrder()
        assertThat(r.stepper.commands).isEqualTo(3)
    }

    @Test
    fun settling_savesOnce_andGoesBackToWhatIsReported() {
        val r = Recorder()
        repeat(5) { r.stepper.step(-1, reportedHz = 7_030_000, toneHz = 0) }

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

        assertThat(r.stepper.step(-1, reportedHz = 14_000_000, toneHz = 650)).isFalse()

        assertThat(r.tuned).isEmpty()
        assertThat(r.stepper.commandedHz).isNull()
        assertThat(r.stepper.commands).isEqualTo(0)
    }

    @Test
    fun aStep_goesAlongTheSignalsGrid_andWhatIsTunedAndHeldIsTheDial() {
        val r = Recorder()

        // Dial 14.060.00, tone 800 Hz: the signal goes from 14.060.80 to 14.061.00.
        r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 800)

        assertThat(r.tuned).containsExactly(14_060_200L)
        assertThat(r.stepper.commandedHz).isEqualTo(14_060_200L)
        assertThat(onAirHz(r.stepper.dialHz(reportedHz = 14_060_000), 800)).isEqualTo(14_061_000L)
    }

    @Test
    fun pressesWithATone_countFromTheCommandedDial_aKilohertzEach() {
        val r = Recorder()
        repeat(3) { r.stepper.step(+1, reportedHz = 14_059_350, toneHz = 650) }

        assertThat(r.tuned).containsExactly(14_060_350L, 14_061_350L, 14_062_350L).inOrder()
    }

    @Test
    fun aToneChangedBetweenPresses_isUsedByTheNextPress() {
        val r = Recorder()
        r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 800)

        // The signal is now on 14.060.85 (dial 14.060.20, tone 650).
        r.stepper.step(+1, reportedHz = 14_060_000, toneHz = 650)

        assertThat(r.tuned).containsExactly(14_060_200L, 14_060_350L).inOrder()
    }

    @Test
    fun settling_savesTheDial_notTheSignal() {
        val r = Recorder()
        r.stepper.step(+1, reportedHz = 14_059_350, toneHz = 650)

        r.stepper.settle()

        // The chassis starts on the saved frequency as a dial frequency.
        assertThat(r.saved).containsExactly(14_060_350L)
    }

    @Test
    fun withNothingHeld_theReadoutIsWhatIsReported() {
        assertThat(Recorder().stepper.dialHz(reportedHz = 21_060_000)).isEqualTo(21_060_000)
    }

    // ---- labels ----

    @Test
    fun theReadout_isTheSignalsFrequency_overItsBandAndTheDial() {
        assertThat(radioFrequencyLabel(onAirHz(14_060_200, 800))).isEqualTo("14.061.00")
        assertThat(dialCaptions(14_060_200, 800).first()).isEqualTo("20m · USB dial 14.060.20")
        assertThat(radioFrequencyLabel(onAirHz(7_030_000, 650))).isEqualTo("7.030.65")
        assertThat(dialCaptions(7_030_000, 650).first()).isEqualTo("40m · USB dial 7.030.00")
    }

    @Test
    fun rigControl_isOnForCatAndTheSerialLineModes_notForVox() {
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.CAT)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.RTS)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.DTR)).isTrue()
        assertThat(rigControlOn(com.k1af.ft8af.database.ControlMode.VOX)).isFalse()
    }
}
