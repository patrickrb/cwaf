package radio.ks3ckc.cwaf.ui.cw

import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.lifecycle.Observer
import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.database.ControlMode
import com.k1af.ft8af.database.OperationBand
import com.k1af.ft8af.rigs.BaseRig
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [tuneChassisDial]: a stepper press reaching the chassis' record of the dial
 * and, when rig control is on, the rig. Robolectric because the chassis
 * announces the change on a LiveData, which needs a main looper.
 */
@RunWith(RobolectricTestRunner::class)
class CwDialChassisTest {

    /** A rig that records what it is told; [connected] is the link's state. */
    private class FakeRig(var connected: Boolean = true) : BaseRig() {
        val sent = mutableListOf<Long>()

        override fun isConnected(): Boolean = connected

        override fun setUsbModeToRig() = error("a dial step must not send a mode command")

        override fun setFreqToRig() {
            sent += freq
        }

        override fun onReceiveData(data: ByteArray?) = Unit

        override fun readFreqFromRig() = Unit

        override fun getName(): String = "fake"
    }

    private var savedBand = 0L
    private var savedIndex = 0

    @Before
    fun setUp() {
        savedBand = GeneralVariables.band
        savedIndex = GeneralVariables.bandListIndex
        GeneralVariables.band = 14_060_000
        // Deliver posted LiveData values at once, on this thread — what
        // InstantTaskExecutorRule does. The chassis posts its announcements.
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()

                override fun postToMainThread(runnable: Runnable) = runnable.run()

                override fun isMainThread(): Boolean = true
            },
        )
    }

    @After
    fun tearDown() {
        ArchTaskExecutor.getInstance().setDelegate(null)
        GeneralVariables.band = savedBand
        GeneralVariables.bandListIndex = savedIndex
    }

    @Test
    fun aStep_movesTheChassisDial_andAnnouncesIt() {
        var announced = 0
        val observer = Observer<Int> { announced++ }
        GeneralVariables.mutableBandChange.observeForever(observer)
        val before = announced
        try {
            tuneChassisDial(14_061_000, rig = null)

            assertThat(GeneralVariables.band).isEqualTo(14_061_000L)
            // The announcement is what moves the Operate readout (rememberDialHz).
            assertThat(announced).isEqualTo(before + 1)
        } finally {
            GeneralVariables.mutableBandChange.removeObserver(observer)
        }
    }

    @Test
    fun withRigControl_theFrequencyIsSentToTheRig_andNothingElse() {
        val rig = FakeRig()

        tuneChassisDial(14_061_000, rig, ControlMode.CAT)

        // FakeRig fails the test if a mode command is sent: a band change sends
        // one and then waits; a held stepper has no time for that.
        assertThat(rig.sent).containsExactly(14_061_000L)
        assertThat(rig.freq).isEqualTo(14_061_000L)
    }

    @Test
    fun withoutRigControl_theRigIsLeftAlone_butTheDialStillMoves() {
        val rig = FakeRig()

        tuneChassisDial(14_061_000, rig, ControlMode.VOX)

        assertThat(rig.sent).isEmpty()
        assertThat(GeneralVariables.band).isEqualTo(14_061_000L)
    }

    @Test
    fun aRigThatIsNotConnected_isNotSentAnything() {
        val rig = FakeRig(connected = false)

        tuneChassisDial(14_061_000, rig, ControlMode.CAT)

        assertThat(rig.sent).isEmpty()
        assertThat(GeneralVariables.band).isEqualTo(14_061_000L)
    }

    @Test
    fun aBandPicksDial_comesBackFromTheChassisBandList_asAsked() {
        // A pick hands the chassis an index into its band list, and the chassis
        // tunes to whatever the list holds there. The dial for a pick is one
        // tone below the band's frequency, which is on no list until asked for.
        val dial = bandPickDialHz(CW_BANDS.single { it.name == "20m" }, 800)
        val before = OperationBand.bandList.size
        val index = OperationBand.getIndexByFreq(dial)
        try {
            assertThat(dial).isEqualTo(14_059_200L)
            assertThat(OperationBand.getBandFreq(index)).isEqualTo(14_059_200L)
            // Asking again finds the entry instead of adding another.
            assertThat(OperationBand.getIndexByFreq(dial)).isEqualTo(index)
        } finally {
            while (OperationBand.bandList.size > before) OperationBand.bandList.removeAt(OperationBand.bandList.size - 1)
        }
    }

    @Test
    fun theSerialLineModes_stillSendTheFrequency() {
        for (mode in intArrayOf(ControlMode.RTS, ControlMode.DTR)) {
            val rig = FakeRig()
            tuneChassisDial(7_031_000, rig, mode)
            assertThat(rig.sent).containsExactly(7_031_000L)
        }
    }
}
