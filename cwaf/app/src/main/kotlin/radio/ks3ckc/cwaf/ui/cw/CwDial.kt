package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.MainViewModel
import com.k1af.ft8af.database.ControlMode
import com.k1af.ft8af.database.OperationBand
import com.k1af.ft8af.rigs.BaseRig
import kotlinx.coroutines.delay
import radio.ks3ckc.cwaf.cw.CwEngine

/**
 * One press of a dial stepper: a third of the waterfall's span, so each step
 * keeps what was in view. It is also the grid the signal is stepped along.
 */
internal const val DIAL_STEP_HZ = 1_000L

/** A held stepper waits this long, then repeats… */
internal const val DIAL_REPEAT_DELAY_MS = 400L

/** …this often: eight steps a second, a band's CW segment in a few seconds. */
internal const val DIAL_REPEAT_INTERVAL_MS = 120L

/**
 * How long the readout shows the frequency a stepper asked for before going
 * back to what the rig reports. The rig is polled every couple of seconds, and
 * a reply already on its way when the button was pressed still carries the old
 * frequency; without the hold that reply would move the readout — and the next
 * press — back a step.
 */
internal const val DIAL_HOLD_MS = 2_500L

/**
 * The edges of the band [hz] is inside; null when it is in none of the bands
 * the picker offers. Stricter than [cwBandOf], which goes by the chassis' name
 * for a frequency — and the chassis names the nearest band even from outside it.
 */
internal fun bandEdgesOf(hz: Long): LongRange? =
    CW_BANDS.firstOrNull { hz in it.lowHz..it.highHz }?.let { it.lowHz..it.highHz }

/**
 * The dial frequency one stepper press away from [fromHz].
 *
 * A press moves the signal, not the dial, to a round number: the frequency a
 * tone of [toneHz] is on ([onAirHz]) goes to its next multiple of [stepHz] in
 * [direction] (+1 up, −1 down), and the dial to wherever that puts it. So a
 * signal left between steps, by the rig's VFO or by a change of tone, lands on
 * a whole kilohertz first. With no tone the dial itself is on the grid.
 *
 * The result stays where the whole waterfall — the [spanHz] above the dial,
 * which is also where a keyed tone goes out — is inside the amateur band
 * [fromHz] is in. At the edge a press changes nothing. Off the bands the picker
 * offers there are no edges to hold it to.
 */
internal fun steppedDialHz(
    fromHz: Long,
    direction: Int,
    stepHz: Long = DIAL_STEP_HZ,
    spanHz: Long = CwEngine.DISPLAY_MAX_HZ.toLong(),
    toneHz: Int = 0,
): Long {
    if (direction == 0 || stepHz <= 0) return fromHz
    val onAir = onAirHz(fromHz, toneHz)
    val nextOnAir = if (direction > 0) {
        Math.floorDiv(onAir, stepHz) * stepHz + stepHz
    } else {
        -Math.floorDiv(-onAir, stepHz) * stepHz - stepHz
    }
    val next = nextOnAir - toneHz
    val edges = bandEdgesOf(fromHz) ?: return next.coerceAtLeast(0)
    val low = edges.first
    val top = (edges.last - spanHz).coerceAtLeast(low)
    // A dial the rig left above the top (in the band's last few kHz) can step
    // back down, but not further up.
    return if (direction > 0) {
        if (fromHz >= top) fromHz else minOf(next, top)
    } else {
        if (fromHz <= low) fromHz else maxOf(next, low)
    }
}

/** Whether rig control is on, i.e. a band or dial change should be sent to the rig. */
internal fun rigControlOn(controlMode: Int): Boolean =
    controlMode == ControlMode.CAT || controlMode == ControlMode.RTS || controlMode == ControlMode.DTR

/**
 * Put the chassis' dial on [hz], and the rig's when rig control is on and
 * [rig] is connected.
 *
 * This is the stepper's path, not a band change (see [selectCwBand]): it sends
 * the frequency alone. A band change first puts the rig in USB and waits
 * before sending the frequency; the rig is already in USB on this band, and a
 * held stepper sends several steps a second.
 */
internal fun tuneChassisDial(hz: Long, rig: BaseRig?, controlMode: Int = GeneralVariables.controlMode) {
    GeneralVariables.band = hz
    GeneralVariables.bandListIndex = OperationBand.getIndexByFreq(hz)
    GeneralVariables.mutableBandChange.postValue(GeneralVariables.bandListIndex)
    if (rig != null && rig.isConnected && rigControlOn(controlMode)) {
        rig.setFreq(hz)
        rig.setFreqToRig()
    }
}

/**
 * The Operate screen's dial steppers.
 *
 * A press moves the dial through [tune] straight away. The frequency asked for
 * is then held as [commandedHz] — what the readout is worked out from and the
 * next press counts from — until [settle] is called, [DIAL_HOLD_MS] after the
 * last press (see there for why). Settling also saves the frequency through
 * [persist], so the app starts there next time; a held button saves once, not
 * once a step.
 *
 * Everything here is the dial frequency, as the chassis and the rig know it.
 * The readout shows the signal's ([onAirHz]), and a step is taken along the
 * signal's grid, which is why [step] is told the tone.
 *
 * @param tune    move the dial to a frequency in Hz: the chassis' record of it,
 *                and the rig when rig control is on
 * @param persist save a frequency in Hz as the one to start on
 */
class DialStepper(
    private val tune: (Long) -> Unit,
    private val persist: (Long) -> Unit = {},
) {
    /** The frequency the last press asked for, while it is being held; null otherwise. */
    var commandedHz by mutableStateOf<Long?>(null)
        private set

    /** Counts presses that moved the dial, so the screen can restart its hold timer on each. */
    var commands by mutableIntStateOf(0)
        private set

    /** The dial frequency to go by and to step from: the one asked for while it is held, else [reportedHz]. */
    fun dialHz(reportedHz: Long): Long = commandedHz ?: reportedHz

    /**
     * Step the signal, [toneHz] above the dial, to its next [DIAL_STEP_HZ] in
     * [direction] (+1 up, −1 down) from where it is, [reportedHz] being the
     * dial the chassis last reported. Returns whether the dial moved; it does
     * not at a band edge.
     */
    fun step(direction: Int, reportedHz: Long, toneHz: Int): Boolean {
        val from = dialHz(reportedHz)
        val next = steppedDialHz(from, direction, toneHz = toneHz)
        if (next == from) return false
        commandedHz = next
        commands++
        tune(next)
        return true
    }

    /** Stop holding the commanded frequency and save it. Does nothing when none is held. */
    fun settle() {
        val hz = commandedHz ?: return
        commandedHz = null
        persist(hz)
    }
}

/** Config-table key the chassis reads the starting dial frequency from. */
internal const val BAND_FREQ_CONFIG_KEY = "bandFreq"

/** The app's [DialStepper]: it moves the chassis' dial and the connected rig, and saves where it stopped. */
internal fun chassisDialStepper(mainViewModel: MainViewModel): DialStepper = DialStepper(
    tune = { hz -> tuneChassisDial(hz, mainViewModel.baseRig) },
    persist = { hz -> mainViewModel.databaseOpr.writeConfig(BAND_FREQ_CONFIG_KEY, hz.toString(), null) },
)

/**
 * Settles [dial] [DIAL_HOLD_MS] after its last press. Hosted by [CwafApp], above
 * the screens, so the hold still ends when the operator leaves Operate before
 * it runs out — a hold that never ended would hide the rig's dial for good.
 */
@Composable
internal fun DialHoldEffect(dial: DialStepper?) {
    if (dial == null) return
    LaunchedEffect(dial, dial.commands) {
        if (dial.commandedHz != null) {
            delay(DIAL_HOLD_MS)
            dial.settle()
        }
    }
}
