package radio.ks3ckc.cwaf.ui.cw

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.k1af.ft8af.MainViewModel
import com.k1af.ft8af.database.DatabaseOpr
import com.k1af.ft8af.html.LogHttpServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import radio.ks3ckc.cwaf.cw.CwEngine
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/** The contact log on a real (in-memory) database: what one session logs, the next one shows. */
@RunWith(RobolectricTestRunner::class)
class CwLogStoreTest {

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private lateinit var opr: DatabaseOpr

    @Before
    fun setUp() {
        opr = DatabaseOpr(ApplicationProvider.getApplicationContext(), null, null, 19)
    }

    @After
    fun tearDown() = opr.close()

    private fun store(executor: Executor = Executor { it.run() }) = SqliteCwLogStore({ opr.db }, executor)

    /** A fresh start of the app on the same database. */
    private fun session(store: CwLogStore = store()) =
        CwAppState(CwEngine(null), NoCallsign, logStore = store).also { it.loadLog() }

    private fun entry(call: String, timeMs: Long) = CwLogEntry(
        call = call, band = "20m", timeUtc = utcTime(timeMs), rstSent = "599", rstRcvd = "579",
        exchRcvd = "O'BRIEN \"CT\"", wpm = 22, timeMs = timeMs, freqHz = 14_030_650, myCall = "K1AF",
    )

    private val jan1 = 1_798_812_310_000 // 2027-01-01 14:05:10 UTC

    @Test
    fun contacts_surviveARestart_completeAndNewestFirst() {
        val first = session()
        first.addLogEntry(entry("W1AW", jan1))
        first.addLogEntry(entry("K1AF", jan1 + 60_000))

        val next = session()

        assertThat(next.log.toList()).isEqualTo(first.log.toList())
        assertThat(next.log.map { it.call }).containsExactly("K1AF", "W1AW").inOrder()
        assertThat(next.log[1].copy(id = "")).isEqualTo(entry("W1AW", jan1))
    }

    @Test
    fun edits_andDeletes_surviveARestart_andTouchOnlyTheirOwnContact() {
        val first = session()
        // Same station, same moment: only the id tells these apart.
        repeat(3) { first.addLogEntry(entry("W1AW", jan1)) }
        first.updateLogEntry(1, first.log[1].copy(call = "W1AX"))
        first.deleteLogEntry(0)

        val next = session()

        assertThat(next.log.map { it.call }).containsExactly("W1AX", "W1AW").inOrder()
        assertThat(next.log.toList()).isEqualTo(first.log.toList())
    }

    @Test
    fun aContactLoggedBeforeTheReadAnswers_isKeptOnTop() {
        session().addLogEntry(entry("W1AW", jan1))
        val queued = ArrayDeque<Runnable>()
        val slow = session(store { queued.add(it) })

        slow.addLogEntry(entry("K1AF", jan1 + 60_000))
        while (queued.isNotEmpty()) queued.removeFirst().run()

        assertThat(slow.log.map { it.call }).containsExactly("K1AF", "W1AW").inOrder()
        assertThat(session().log.map { it.call }).containsExactly("K1AF", "W1AW").inOrder()
    }

    @Test
    fun aFailedWrite_isReported_andARetrySavesIt() {
        session().apply { listOf("OLD1", "OLD2").forEach { addLogEntry(entry(it, jan1)) } }
        var broken = false
        val state = session(SqliteCwLogStore({ check(!broken) { "disk full" }; opr.db }, { it.run() }))
        broken = true

        state.addLogEntry(entry("W1AW", jan1 + 60_000))
        state.deleteLogEntry(1)

        assertThat(state.logFailed).isTrue()
        assertThat(state.log.map { it.call }).containsExactly("W1AW", "OLD1").inOrder()
        state.retryLog()
        assertThat(state.logFailed).isTrue() // still broken, still said

        broken = false
        state.retryLog()
        assertThat(state.logFailed).isFalse()
        assertThat(session().log.toList()).isEqualTo(state.log.toList())
    }

    @Test
    fun aFailedRead_isReported_andARetryShowsTheSavedContactsOnce() {
        session().addLogEntry(entry("W1AW", jan1))
        var broken = true
        val state = session(SqliteCwLogStore({ check(!broken) { "busy" }; opr.db }, { it.run() }))
        assertThat(state.logFailed).isTrue()

        broken = false
        state.addLogEntry(entry("K1AF", jan1 + 60_000)) // saved: a retry must not show it twice
        state.retryLog()

        assertThat(state.log.map { it.call }).containsExactly("K1AF", "W1AW").inOrder()
    }

    @Test
    fun flush_waitsForQueuedWrites_butNotForever() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            session(store(executor)).addLogEntry(entry("W1AW", jan1))
            assertThat(flushCwLog(10_000, executor)).isTrue()
            assertThat(session().log.map { it.call }).containsExactly("W1AW")

            val release = CountDownLatch(1)
            executor.execute { release.await() }
            assertThat(flushCwLog(50, executor)).isFalse()
            release.countDown()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun dupes_areTheSameStationWithin24Hours_acrossUtcMidnight() {
        val log = listOf(entry("W1AW", jan1))
        assertThat(isDupe(log, "w1aw", jan1 + 12 * 3_600_000)).isTrue()
        assertThat(isDupe(log, "W1AW", jan1 + 86_400_000)).isFalse()
        assertThat(isDupe(log, "K1AF", jan1)).isFalse()
        assertThat(isDupe(log, "", jan1)).isFalse()
    }

    // 34 as well: before Android 15 a repeated query can report the columns from before an upgrade.
    @Test
    @Config(sdk = [34, 35])
    fun aLogMadeBy050_isKept_andTakesNewContacts() {
        opr.db.execSQL(
            "CREATE TABLE cw_log (id TEXT PRIMARY KEY NOT NULL, call TEXT NOT NULL, band TEXT NOT NULL, " +
                "freq_hz INTEGER NOT NULL, time_ms INTEGER NOT NULL, rst_sent TEXT NOT NULL, " +
                "rst_rcvd TEXT NOT NULL, exch_rcvd TEXT NOT NULL, wpm INTEGER NOT NULL)",
        )
        opr.db.execSQL("INSERT INTO cw_log VALUES ('a', 'W1AW', '20m', 14030650, $jan1, '599', '579', '', 20)")

        session().addLogEntry(entry("K1ABC", jan1 + 60_000))

        assertThat(session().log.map { it.call to it.myCall })
            .containsExactly("K1ABC" to "K1AF", "W1AW" to "").inOrder()
    }

    @Test
    fun aRow_showsTheDate() {
        assertThat(loggedWhen(entry("W1AW", jan1))).isEqualTo("2027-01-01 14:05:10z")
    }

    /** The chassis' log web page has no password, so nothing in CWAF may hold or start one. */
    @Test
    fun theAppDoesNotServeItsDatabaseToTheNetwork() {
        assertThat(MainViewModel::class.java.declaredFields.map { it.type }).doesNotContain(LogHttpServer::class.java)
    }
}
