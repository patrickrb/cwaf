package radio.ks3ckc.cwaf.ui.cw

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.k1af.ft8af.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import radio.ks3ckc.cwaf.theme.Signal
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

/** ADIF's bands, by the frequencies in Hz it gives them. */
private val ADIF_BANDS = listOf(
    "2190m" to 135_700L..137_800L, "630m" to 472_000L..479_000L, "160m" to 1_800_000L..2_000_000L,
    "80m" to 3_500_000L..4_000_000L, "60m" to 5_060_000L..5_450_000L, "40m" to 7_000_000L..7_300_000L,
    "30m" to 10_100_000L..10_150_000L, "20m" to 14_000_000L..14_350_000L, "17m" to 18_068_000L..18_168_000L,
    "15m" to 21_000_000L..21_450_000L, "12m" to 24_890_000L..24_990_000L, "10m" to 28_000_000L..29_700_000L,
    "8m" to 40_000_000L..45_000_000L, "6m" to 50_000_000L..54_000_000L, "4m" to 70_000_000L..71_000_000L,
    "2m" to 144_000_000L..148_000_000L, "1.25m" to 222_000_000L..225_000_000L,
    "70cm" to 420_000_000L..450_000_000L, "33cm" to 902_000_000L..928_000_000L,
    "23cm" to 1_240_000_000L..1_300_000_000L,
)

/**
 * ADIF's name for the band [freqHz] is in, or "" when it has none (11m). Not the
 * name on screen: that can be one ADIF does not know, or in the phone's own digits.
 */
internal fun adifBand(freqHz: Long): String = ADIF_BANDS.firstOrNull { freqHz in it.second }?.first.orEmpty()

/** Writes exports one at a time, and outlives the screen they were started from. */
private val exportExecutor = Executors.newSingleThreadExecutor { Thread(it, "cw-export") }

/** Let an export that is being written finish, within reason, before the process ends. */
internal fun flushCwExport(): Boolean = finishQueued(exportExecutor, EXPORT_EXIT_WAIT_MS)

/** Short of the 5 s after which Android calls the app unresponsive, with the log's own 2 s. */
private const val EXPORT_EXIT_WAIT_MS = 2_500L

/**
 * [entries] as an ADIF file, oldest first, for importing into another logbook.
 * The exchange goes in SRX_STRING, which contest loggers read, and in COMMENT,
 * which the others show.
 */
internal fun adifLog(entries: List<CwLogEntry>, version: String, nowMs: Long): String = buildString {
    append("CWAF contact log\n")
    field("ADIF_VER", "3.1.4")
    field("PROGRAMID", "CWAF")
    field("PROGRAMVERSION", version)
    field("CREATED_TIMESTAMP", "${adifDate(nowMs)} ${adifTime(nowMs)}")
    append("<EOH>\n")
    for (e in entries.sortedBy { it.timeMs }) {
        field("CALL", e.call)
        field("QSO_DATE", adifDate(e.timeMs))
        field("TIME_ON", adifTime(e.timeMs))
        field("MODE", "CW")
        field("BAND", adifBand(e.freqHz))
        if (e.freqHz > 0) field("FREQ", String.format(Locale.US, "%d.%06d", e.freqHz / 1_000_000, e.freqHz % 1_000_000))
        field("RST_SENT", e.rstSent)
        field("RST_RCVD", e.rstRcvd)
        field("SRX_STRING", e.exchRcvd)
        field("COMMENT", e.exchRcvd)
        field("STATION_CALLSIGN", e.myCall)
        append("<EOR>\n")
    }
}

/** ADIF text is printable ASCII, so a field's length is the same in characters and in bytes. */
private fun StringBuilder.field(name: String, value: String) {
    val text = value.map { if (it in ' '..'~') it else '?' }.joinToString("").trim()
    if (text.isNotEmpty()) append("<$name:${text.length}>$text ")
}

private fun adifDate(timeMs: Long) = utcDate(timeMs).replace("-", "")

private fun adifTime(timeMs: Long) = utcTime(timeMs).replace(":", "")

internal fun adifFileName(nowMs: Long): String = "cwaf-log-${utcDate(nowMs)}.adi"

/** Save the log to a file the operator picks, or hand it to another app. */
@Composable
internal fun LogExportRow(entries: List<CwLogEntry>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun export() = adifLog(entries.toList(), BuildConfig.VERSION_NAME, System.currentTimeMillis())

    // Not text/plain: the file picker would add ".txt" to the name.
    val saver = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val count = entries.size
        val text = export()
        // Not the screen's scope: leaving it must neither cut the file short nor hide a failure.
        val app = context.applicationContext
        exportExecutor.execute {
            val saved = writeLog(app, uri, text)
            ContextCompat.getMainExecutor(app).execute {
                app.toast(if (saved) "Saved ${qsoCount(count)}" else "The log could not be saved there")
            }
        }
    }
    Row(Modifier.padding(horizontal = 4.dp)) {
        TextButton(onClick = {
            try {
                saver.launch(adifFileName(System.currentTimeMillis()))
            } catch (e: ActivityNotFoundException) {
                context.toast("This device has no file picker. Use Share instead.")
            }
        }) { Text("Save ADIF file", color = Signal) }
        TextButton(onClick = {
            val text = export()
            scope.launch {
                val shared = withContext(Dispatchers.IO) { logFileToShare(context, text) }
                if (shared == null) context.toast("The log could not be shared") else share(context, shared)
            }
        }) { Text("Share", color = Signal) }
    }
}

internal fun writeLog(context: Context, uri: Uri, text: String): Boolean = try {
    // "wt": replacing a longer file must not leave its tail behind.
    val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")
    out.use { it.write(text.toByteArray(Charsets.US_ASCII)) }
    true
} catch (e: Exception) { // IOException, or whatever the chosen storage app throws
    Log.e("CwLogExport", "save: ${e.message}", e)
    false
}

private fun logFileToShare(context: Context, text: String): Uri? = try {
    val dir = context.externalCacheDir ?: throw IOException("no storage")
    val file = File(dir, adifFileName(System.currentTimeMillis()))
    file.writeText(text, Charsets.US_ASCII)
    FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
} catch (e: IOException) {
    Log.e("CwLogExport", "share: ${e.message}", e)
    null
}

private fun share(context: Context, uri: Uri) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/octet-stream"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "CWAF contact log")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share contact log"))
}

private fun Context.toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_LONG).show()
