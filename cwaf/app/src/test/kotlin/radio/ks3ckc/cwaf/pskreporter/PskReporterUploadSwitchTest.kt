package radio.ks3ckc.cwaf.pskreporter

import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.FT8Common
import com.k1af.ft8af.Ft8Message
import com.k1af.ft8af.GeneralVariables
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * Covers the PSK Reporter upload switch ([PSK_REPORTER_UPLOAD_SUPPORTED]).
 *
 * CWAF's Play data-safety form and privacy policy say no data is shared, so in
 * this build the sender must stay inert even with the user setting on, a
 * callsign set and FT8 decodes arriving — the state the app would otherwise be
 * in as soon as a callsign exists. Plain JUnit: nothing here needs Android.
 */
class PskReporterUploadSwitchTest {

    private val sent = mutableListOf<ByteArray>()
    private var savedEnabled = false
    private var savedCallsign: String? = null

    @Before
    fun setUp() {
        savedEnabled = GeneralVariables.enablePskReporter
        savedCallsign = GeneralVariables.myCallsign
        // Everything except the build switch says "upload".
        GeneralVariables.enablePskReporter = true
        GeneralVariables.myCallsign = "W1AW"
        PskReporterSender.resetForTests()
        PskReporterSender.sendDatagram = { data -> sent.add(data) }
    }

    @After
    fun tearDown() {
        PskReporterSender.resetForTests()
        GeneralVariables.enablePskReporter = savedEnabled
        GeneralVariables.myCallsign = savedCallsign
    }

    /** A decode the sender would report if upload were allowed. */
    private fun reportableDecode(): Ft8Message = Ft8Message(FT8Common.FT8_MODE).apply {
        i3 = 1
        callsignTo = "CQ"
        callsignFrom = "DL1ABC"
        maidenGrid = "JO62"
        band = 14_074_000L
        freq_hz = 1500f
        utcTime = 1_700_000_000_000L
    }

    private fun spot() = PskReporterSender.SpotRecord(
        senderCallsign = "DL1ABC",
        frequencyHz = 14_075_500L,
        snr = -10,
        mode = "FT8",
        senderLocator = "JO62",
        flowStartSeconds = 1_700_000_000L,
    )

    // ---- the switch itself ----

    @Test
    fun `this build does not support PSK Reporter upload`() {
        assertThat(PSK_REPORTER_UPLOAD_SUPPORTED).isFalse()
        assertThat(pskReporterSenderMayRun(PSK_REPORTER_UPLOAD_SUPPORTED)).isFalse()
    }

    @Test
    fun `upload needs the build switch, the user setting and a callsign`() {
        assertThat(pskReporterUploadAllowed(true, true, "W1AW")).isTrue()

        assertThat(pskReporterUploadAllowed(true, false, "W1AW")).isFalse()
        assertThat(pskReporterUploadAllowed(true, true, "")).isFalse()
        assertThat(pskReporterUploadAllowed(true, true, null)).isFalse()
    }

    @Test
    fun `build switch off wins over the user setting and the callsign`() {
        assertThat(pskReporterUploadAllowed(false, true, "W1AW")).isFalse()
        assertThat(pskReporterSenderMayRun(false)).isFalse()
        assertThat(pskReporterSenderMayRun(true)).isTrue()
    }

    // ---- the sender honours it ----

    @Test
    fun `start does not launch the send job`() {
        PskReporterSender.start()

        assertThat(PskReporterSender.isRunning).isFalse()
    }

    @Test
    fun `enqueue queues nothing even with the setting on and a callsign set`() {
        PskReporterSender.enqueue(listOf(reportableDecode()))

        assertThat(PskReporterSender.pendingSpotCount).isEqualTo(0)
    }

    @Test
    fun `flush sends nothing and drops a spot that was queued anyway`() {
        PskReporterSender.queueSpotForTests(spot())

        runBlocking { PskReporterSender.flush() }

        assertThat(sent).isEmpty()
        assertThat(PskReporterSender.pendingSpotCount).isEqualTo(0)
    }

    @Test
    fun `a whole decode cycle followed by stop sends no datagram`() {
        PskReporterSender.start()
        PskReporterSender.enqueue(listOf(reportableDecode()))
        PskReporterSender.queueSpotForTests(spot())

        PskReporterSender.stop() // stop() flushes whatever is pending

        assertThat(sent).isEmpty()
    }
}
