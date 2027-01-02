package radio.ks3ckc.cwaf.ui.cw

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import com.k1af.ft8af.database.DatabaseOpr
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Where logged contacts are kept between sessions. Each entry is written on its
 * own, keyed by [CwLogEntry.id], so a change to one never rewrites the rest.
 *
 * Calls may be asynchronous and may answer on any thread, but take effect in
 * the order they were made. [onError] runs when the log could not be read or
 * written: a contact that did not reach storage must not look saved.
 */
interface CwLogStore {
    /** Read every saved contact, newest first. */
    fun load(onError: () -> Unit, onLoaded: (List<CwLogEntry>) -> Unit)

    /** Add [entry], or replace the saved one with the same id. */
    fun save(entry: CwLogEntry, onError: () -> Unit)

    fun delete(id: String, onError: () -> Unit)
}

/** A [CwLogStore] that forgets when the app closes — for tests and previews. */
class InMemoryCwLogStore : CwLogStore {
    private val saved = LinkedHashMap<String, CwLogEntry>()

    override fun load(onError: () -> Unit, onLoaded: (List<CwLogEntry>) -> Unit) =
        onLoaded(saved.values.sortedByDescending { it.timeMs })

    override fun save(entry: CwLogEntry, onError: () -> Unit) {
        saved[entry.id] = entry
    }

    override fun delete(id: String, onError: () -> Unit) {
        saved.remove(id)
    }
}

/**
 * [CwLogStore] in the app's database, in CWAF's own table rather than the
 * chassis' QSLTable: the inherited FT8 code reads that one for its dupe checks,
 * counts and uploads, none of which know about these contacts.
 *
 * [executor] must run one task at a time, in order.
 */
class SqliteCwLogStore(
    private val database: () -> SQLiteDatabase,
    private val executor: Executor,
) : CwLogStore {

    override fun load(onError: () -> Unit, onLoaded: (List<CwLogEntry>) -> Unit) = run(onError) { db ->
        val entries = db.query(TABLE, null, null, null, null, null, "time_ms DESC, rowid DESC").use { c ->
            fun text(column: String) = c.getString(c.getColumnIndexOrThrow(column))
            fun long(column: String) = c.getLong(c.getColumnIndexOrThrow(column))
            buildList {
                while (c.moveToNext()) {
                    val timeMs = long("time_ms")
                    add(
                        CwLogEntry(
                            call = text("call"), band = text("band"), timeUtc = utcTime(timeMs),
                            rstSent = text("rst_sent"), rstRcvd = text("rst_rcvd"), exchRcvd = text("exch_rcvd"),
                            wpm = long("wpm").toInt(), id = text("id"), timeMs = timeMs, freqHz = long("freq_hz"),
                            myCall = text("my_call"),
                        ),
                    )
                }
            }
        }
        onLoaded(entries)
    }

    override fun save(entry: CwLogEntry, onError: () -> Unit) = run(onError) { db ->
        val row = ContentValues().apply {
            put("call", entry.call)
            put("band", entry.band)
            put("freq_hz", entry.freqHz)
            put("time_ms", entry.timeMs)
            put("rst_sent", entry.rstSent)
            put("rst_rcvd", entry.rstRcvd)
            put("exch_rcvd", entry.exchRcvd)
            put("wpm", entry.wpm)
            put("my_call", entry.myCall)
        }
        // Update first, so an edited contact keeps its rowid and its place in the list.
        if (db.update(TABLE, row, "id = ?", arrayOf(entry.id)) == 0) {
            row.put("id", entry.id)
            db.insertOrThrow(TABLE, null, row)
        }
    }

    override fun delete(id: String, onError: () -> Unit) = run(onError) { db ->
        db.delete(TABLE, "id = ?", arrayOf(id))
    }

    private fun run(onError: () -> Unit, task: (SQLiteDatabase) -> Unit) = executor.execute {
        try {
            val db = database()
            prepareTable(db)
            task(db)
        } catch (e: RuntimeException) { // SQLiteException, or a closed database
            Log.e("CwLogStore", "contact log: ${e.message}", e)
            onError()
        }
    }

    /** Create the table, or bring one made by 0.5.0, which had no my_call, up to date. */
    private fun prepareTable(db: SQLiteDatabase) {
        db.execSQL(CREATE_TABLE)
        // Asked for as rows. Before Android 15 the column names of a repeated SELECT
        // come from a cached statement, and still lack my_call after it is added.
        val columns = db.rawQuery("PRAGMA table_info($TABLE)", null).use { c ->
            val name = c.getColumnIndexOrThrow("name")
            buildList { while (c.moveToNext()) add(c.getString(name)) }
        }
        if ("my_call" !in columns) db.execSQL("ALTER TABLE $TABLE ADD COLUMN my_call TEXT NOT NULL DEFAULT ''")
    }

    private companion object {
        const val TABLE = "cw_log"
        const val CREATE_TABLE =
            "CREATE TABLE IF NOT EXISTS $TABLE (id TEXT PRIMARY KEY NOT NULL, call TEXT NOT NULL, " +
                "band TEXT NOT NULL, freq_hz INTEGER NOT NULL, time_ms INTEGER NOT NULL, " +
                "rst_sent TEXT NOT NULL, rst_rcvd TEXT NOT NULL, exch_rcvd TEXT NOT NULL, wpm INTEGER NOT NULL, " +
                "my_call TEXT NOT NULL DEFAULT '')"
    }
}

/** One thread for the whole process, so a recreated activity's read still follows earlier writes. */
private val logExecutor = Executors.newSingleThreadExecutor { Thread(it, "cw-log") }

/**
 * Wait for queued log writes, for at most [timeoutMs]. Call before ending the
 * process, which would otherwise drop a contact logged a moment earlier.
 */
internal fun flushCwLog(timeoutMs: Long = 2_000, executor: ExecutorService = logExecutor): Boolean =
    finishQueued(executor, timeoutMs)

/** Wait until everything queued on [executor] has run, for at most [timeoutMs]; false if it has not. */
internal fun finishQueued(executor: ExecutorService, timeoutMs: Long): Boolean = try {
    executor.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
    true
} catch (e: TimeoutException) {
    Log.e("CwLogStore", "still writing at exit", e)
    false
}

/** The app's [CwLogStore]: the database of [databaseOpr], used off the main thread. */
fun sqliteCwLogStore(databaseOpr: DatabaseOpr): CwLogStore = SqliteCwLogStore({ databaseOpr.db }, logExecutor)

private fun utcFormat(pattern: String, timeMs: Long): String =
    SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(timeMs))

private const val DUPE_WINDOW_MS = 24 * 60 * 60 * 1000L

/** The time of day a contact is shown with, UTC. */
internal fun utcTime(timeMs: Long): String = utcFormat("HH:mm:ss", timeMs)

/** The UTC date of [timeMs], e.g. "2027-01-02". */
internal fun utcDate(timeMs: Long): String = utcFormat("yyyy-MM-dd", timeMs)

/** When [entry] was made, for its row in the log: "2027-01-02 14:05:10z". */
internal fun loggedWhen(entry: CwLogEntry): String =
    if (entry.timeMs > 0) "${utcDate(entry.timeMs)} ${entry.timeUtc}z" else "${entry.timeUtc}z"

/**
 * Whether [call] was worked in the 24 hours before [nowMs]. The log goes back
 * further, and a station worked last month is not a duplicate. Not the UTC
 * date: that changes in the middle of an evening's operating in the Americas.
 */
internal fun isDupe(log: List<CwLogEntry>, call: String, nowMs: Long): Boolean {
    if (call.isBlank()) return false
    return log.any { it.call.equals(call, ignoreCase = true) && nowMs - it.timeMs < DUPE_WINDOW_MS }
}
