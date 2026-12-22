package com.k1af.ft8af.rigs;

import static com.google.common.truth.Truth.assertThat;

import com.k1af.ft8af.GeneralVariables;
import com.k1af.ft8af.connector.BaseRigConnector;
import com.k1af.ft8af.ft8transmit.MeterProtectionController;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The rig-to-app half of dial following on the Kenwood-protocol rigs: the
 * TS-2000, the Lab599 TX-500 built on it, the TS-590 and the TS-570.
 *
 * <p>These rigs end every reply with {@code ';'}. The drivers used to wait for a
 * {@code '\r'} that never comes, so the answer to the frequency poll was never
 * read and the app's dial stayed where the app had last put it, whatever the
 * operator did with the rig's own knob. A reply must reach
 * {@link OnRigStateChanged#onFreqChanged} however the transport chops the
 * stream up, and whatever other replies it arrives glued to.
 *
 * <p>Robolectric because the drivers post to a main-looper {@code Handler} when
 * built, and {@code BaseRig.setFreq} posts to a LiveData.
 */
@RunWith(RobolectricTestRunner.class)
public class KenwoodDialFollowTest {

    private static final String FREQ_40M = "FA00007030000;";
    private static final String FREQ_20M = "FA00014060000;";

    private final List<BaseRig> rigs = new ArrayList<>();
    private boolean savedSwrSwitch;

    @Before
    public void setUp() {
        savedSwrSwitch = GeneralVariables.swr_switch_on;
    }

    @After
    public void tearDown() {
        // Each driver starts a poll timer when it is built.
        for (BaseRig rig : rigs) rig.onDisconnecting();
        GeneralVariables.swr_switch_on = savedSwrSwitch;
    }

    // ---- TX-500 --------------------------------------------------------------

    @Test
    public void tx500_aReplyEndingInSemicolon_movesTheDial() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive(FREQ_20M);

        assertThat(tx500.reported).containsExactly(14_060_000L);
        assertThat(tx500.rig.getFreq()).isEqualTo(14_060_000L);
    }

    @Test
    public void tx500_replySplitAcrossTwoReads_movesTheDial() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("FA000140");
        assertThat(tx500.reported).isEmpty();
        tx500.receive("60000;");

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_replyDeliveredOneByteAtATime_movesTheDial() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        for (char c : FREQ_40M.toCharArray()) tx500.receive(String.valueOf(c));

        assertThat(tx500.reported).containsExactly(7_030_000L);
    }

    @Test
    public void tx500_twoRepliesInOneRead_areBothFollowed() {
        // The operator spinning the knob: two poll answers land in one buffer.
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive(FREQ_40M + FREQ_20M);

        assertThat(tx500.reported).containsExactly(7_030_000L, 14_060_000L).inOrder();
        assertThat(tx500.rig.getFreq()).isEqualTo(14_060_000L);
    }

    @Test
    public void tx500_frequencyGluedToOtherReplies_isStillFollowed() {
        // A meter reply left over from the over that just ended, the rig's ID,
        // then the dial: none of them may swallow the frequency.
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("RM10003;ID020;" + FREQ_20M + "RM1");

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_replyAfterATruncatedOne_isStillFollowed() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("FA0001406");
        tx500.receive("0000;" + FREQ_40M);

        assertThat(tx500.reported).containsExactly(14_060_000L, 7_030_000L).inOrder();
    }

    @Test
    public void tx500_aStrayCarriageReturn_stillEndsAReply() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("FA00014060000\r");

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_theSameDialReportedAgain_isAnnouncedOnce() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive(FREQ_20M);
        tx500.receive(FREQ_20M);

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_everyValidReply_provesTheLinkIsAlive() {
        // The CAT liveness watchdog counts replies, not dial changes.
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive(FREQ_20M);
        tx500.receive(FREQ_20M);

        assertThat(tx500.responses).isEqualTo(2);
    }

    @Test
    public void tx500_repliesThatAreNotAFrequency_leaveTheDialAlone() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("?;");
        tx500.receive(";");
        tx500.receive("FA00000000000;"); // the rig's "no frequency"
        tx500.receive("FAnonsense;");
        tx500.receive("ID020;");

        assertThat(tx500.reported).isEmpty();
        assertThat(tx500.rig.getFreq()).isEqualTo(0L);
    }

    @Test
    public void tx500_aRunawayStreamWithNoTerminator_doesNotBlockLaterReplies() {
        Followed tx500 = follow(new DiscoveryTX500Rig());
        StringBuilder noise = new StringBuilder();
        for (int i = 0; i < 1200; i++) noise.append('x');

        tx500.receive(noise.toString());
        tx500.receive(FREQ_20M);

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_theFrequencyPoll_asksForVfoA() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.rig.readFreqFromRig();

        assertThat(tx500.sent()).containsExactly("FA;");
    }

    @Test
    public void tx500_aPollDropsAHalfReadReply_soItCannotCorruptTheAnswer() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("FA0000703");
        tx500.rig.readFreqFromRig();
        tx500.receive(FREQ_20M);

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_theMeterPoll_selectsTheSwrMeterBeforeReadingIt() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        ((DiscoveryTX500Rig) tx500.rig).readMeters();

        assertThat(tx500.sent()).containsExactly("RM1;", "RM;").inOrder();
    }

    @Test
    public void tx500_anSwrReading_isReportedOnTheProtectionScale_withNoAlc() {
        GeneralVariables.swr_switch_on = false;
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("RM10006;"); // 6 on the rig's 0-30 scale is 3.0:1

        assertThat(tx500.meters).containsExactly(
                reading(-1, MeterProtectionController.swrRatioToNormalized(3.0f)));
    }

    @Test
    public void tx500_aMeterReplyThatIsNotSwr_isNotMistakenForOne() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("RM30012;");
        tx500.receive("RM1;");

        assertThat(tx500.meters).isEmpty();
    }

    @Test
    public void tx500_aGarbledMeterReply_doesNotThrow() {
        GeneralVariables.swr_switch_on = false;
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.receive("RM1x0z3;");
        tx500.receive(FREQ_20M);

        assertThat(tx500.reported).containsExactly(14_060_000L);
    }

    @Test
    public void tx500_isPutInDataMode_notUsb() {
        Followed tx500 = follow(new DiscoveryTX500Rig());

        tx500.rig.setUsbModeToRig();

        assertThat(tx500.sent()).containsExactly("MD6;");
    }

    // ---- the other drivers that carried the same dead split --------------------

    @Test
    public void ts2000_followsTheDial_andReadsItsOwnMeterLayout() {
        Followed ts2000 = follow(new KenwoodTS2000Rig());

        ts2000.receive("RM10004;RM30002;" + FREQ_20M);

        assertThat(ts2000.reported).containsExactly(14_060_000L);
        // SWR then ALC, each reported with the latest of both: (alc, swr) scaled by 8.
        assertThat(ts2000.meters).containsExactly(reading(0, 32), reading(16, 32)).inOrder();
    }

    @Test
    public void ts590_followsTheDial_howeverTheReplyArrives() {
        Followed ts590 = follow(new KenwoodTS590Rig());

        ts590.receive("FA000070");
        ts590.receive("30000;" + FREQ_20M);

        assertThat(ts590.reported).containsExactly(7_030_000L, 14_060_000L).inOrder();
    }

    @Test
    public void ts590_readsBothMeterRepliesOfOnePoll() {
        Followed ts590 = follow(new KenwoodTS590Rig());

        ts590.receive("RM10004;RM30002;");

        assertThat(ts590.meters).containsExactly(reading(0, 32), reading(16, 32)).inOrder();
    }

    @Test
    public void ts570_followsTheDial_howeverTheReplyArrives() {
        Followed ts570 = follow(new KenwoodTS570Rig());

        ts570.receive("FA000070");
        ts570.receive("30000;" + FREQ_20M);

        assertThat(ts570.reported).containsExactly(7_030_000L, 14_060_000L).inOrder();
    }

    @Test
    public void ts570_readsBothMeterRepliesOfOnePoll() {
        Followed ts570 = follow(new KenwoodTS570Rig());

        ts570.receive("RM10004;RM30002;");

        assertThat(ts570.meters).containsExactly(reading(0, 32), reading(16, 32)).inOrder();
    }

    // ---- plumbing ---------------------------------------------------------------

    /** One meter report as the chassis receives it. */
    private static String reading(int alc, int swr) {
        return "alc=" + alc + " swr=" + swr;
    }

    private Followed follow(BaseRig rig) {
        rigs.add(rig);
        return new Followed(rig);
    }

    /** A rig wired the way the chassis wires it: a state listener, a meter listener, a connector. */
    private static final class Followed {
        final BaseRig rig;
        final List<Long> reported = new ArrayList<>();
        final List<String> meters = new ArrayList<>();
        final CapturingConnector connector = new CapturingConnector();
        int responses = 0;

        Followed(BaseRig rig) {
            this.rig = rig;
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

                @Override
                public void onRigResponded() {
                    responses++;
                }
            });
            rig.setOnMeterData((alc, swr) -> meters.add(reading(alc, swr)));
            rig.setConnector(connector);
        }

        void receive(String fromRig) {
            rig.onReceiveData(fromRig.getBytes(StandardCharsets.US_ASCII));
        }

        List<String> sent() {
            List<String> out = new ArrayList<>();
            for (byte[] b : connector.sent) out.add(new String(b, StandardCharsets.US_ASCII));
            return out;
        }
    }

    /** Records what the driver sends; there is no transport behind it. */
    private static final class CapturingConnector extends BaseRigConnector {
        final List<byte[]> sent = new ArrayList<>();

        CapturingConnector() {
            super(0 /* controlMode: unused here */);
        }

        @Override
        public synchronized void sendData(byte[] data) {
            sent.add(data.clone());
        }

        @Override
        public boolean isConnected() {
            return false; // keeps the poll timer's own ticks out of `sent`
        }
    }
}
