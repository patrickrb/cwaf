package com.k1af.ft8af.rigs;

import static com.google.common.truth.Truth.assertThat;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.util.ArrayList;
import java.util.List;

/**
 * The rig-to-app half of dial following: a CI-V frequency report arriving from
 * the rig must reach {@link OnRigStateChanged#onFreqChanged}, however the
 * transport chops it up. Bluetooth serial in particular hands frames over in
 * arbitrary pieces, and the reassembly {@link CivFrameSplitter} replaced dropped
 * those pieces — so a rig the app could command still never moved the app's
 * readout when the operator turned its VFO.
 *
 * <p>Robolectric because {@code BaseRig.setFreq} posts to a LiveData, which
 * needs a main looper.
 */
@RunWith(RobolectricTestRunner.class)
public class IcomRigDialFollowTest {

    /** IC-705's factory address. */
    private static final int IC705_CIV = 0xA4;

    /** Rig (A4) answering the controller (E0) with its dial: 7.030.000 Hz. */
    private static final byte[] FREQ_REPLY_40M = {
            (byte) 0xFE, (byte) 0xFE, (byte) 0xE0, (byte) 0xA4, (byte) 0x03,
            (byte) 0x00, (byte) 0x00, (byte) 0x03, (byte) 0x07, (byte) 0x00, (byte) 0xFD
    };

    /** The same rig announcing a dial change to everyone (transceive): 14.060.000 Hz. */
    private static final byte[] TRANSCEIVE_20M = {
            (byte) 0xFE, (byte) 0xFE, (byte) 0x00, (byte) 0xA4, (byte) 0x00,
            (byte) 0x00, (byte) 0x00, (byte) 0x06, (byte) 0x14, (byte) 0x00, (byte) 0xFD
    };

    private IcomRig rig;
    private final List<Long> reported = new ArrayList<>();

    @Before
    public void setUp() {
        // A scheduler that runs nothing: these tests only feed received bytes.
        rig = new IcomRig(IC705_CIV, true, new IcomRig.PollScheduler() {
            @Override
            public IcomRig.Cancellable scheduleFixedDelay(Runnable task, long delayMs, long periodMs) {
                return () -> { };
            }

            @Override
            public IcomRig.Cancellable scheduleFixedRate(Runnable task, long delayMs, long periodMs) {
                return () -> { };
            }
        });
        rig.setOnRigStateChanged(new OnRigStateChanged() {
            @Override
            public void onDisconnected() {
            }

            @Override
            public void onConnected() {
            }

            @Override
            public void onPttChanged(boolean isOn) {
            }

            @Override
            public void onFreqChanged(long freq) {
                reported.add(freq);
            }

            @Override
            public void onRunError(String message) {
            }
        });
    }

    @After
    public void tearDown() {
        rig.onDisconnecting();
    }

    @Test
    public void wholeFrame_movesTheDial() {
        rig.onReceiveData(FREQ_REPLY_40M);

        assertThat(reported).containsExactly(7_030_000L);
        assertThat(rig.getFreq()).isEqualTo(7_030_000L);
    }

    @Test
    public void frameSplitAcrossTwoReads_movesTheDial() {
        rig.onReceiveData(slice(FREQ_REPLY_40M, 0, 4));
        assertThat(reported).isEmpty();
        rig.onReceiveData(slice(FREQ_REPLY_40M, 4, FREQ_REPLY_40M.length));

        assertThat(reported).containsExactly(7_030_000L);
    }

    @Test
    public void frameDeliveredOneByteAtATime_movesTheDial() {
        for (byte b : FREQ_REPLY_40M) {
            rig.onReceiveData(new byte[]{b});
        }

        assertThat(reported).containsExactly(7_030_000L);
    }

    @Test
    public void twoReportsInOneRead_areBothFollowed() {
        // The operator spinning the dial: two reports land in one buffer.
        rig.onReceiveData(join(FREQ_REPLY_40M, TRANSCEIVE_20M));

        assertThat(reported).containsExactly(7_030_000L, 14_060_000L).inOrder();
        assertThat(rig.getFreq()).isEqualTo(14_060_000L);
    }

    @Test
    public void reportAfterATruncatedOne_isStillFollowed() {
        // A read that ends mid-frame, then the rest of it glued to a complete
        // report: the tail of one must not swallow the next.
        rig.onReceiveData(slice(TRANSCEIVE_20M, 0, 7));

        rig.onReceiveData(join(slice(TRANSCEIVE_20M, 7, TRANSCEIVE_20M.length), FREQ_REPLY_40M));

        assertThat(reported).containsExactly(14_060_000L, 7_030_000L).inOrder();
    }

    @Test
    public void reportFromAnotherAddress_isIgnored() {
        byte[] other = FREQ_REPLY_40M.clone();
        other[3] = (byte) 0x94; // an IC-7300 on the same bus

        rig.onReceiveData(other);

        assertThat(reported).isEmpty();
    }

    private static byte[] slice(byte[] src, int from, int to) {
        byte[] out = new byte[to - from];
        System.arraycopy(src, from, out, 0, out.length);
        return out;
    }

    private static byte[] join(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }
}
