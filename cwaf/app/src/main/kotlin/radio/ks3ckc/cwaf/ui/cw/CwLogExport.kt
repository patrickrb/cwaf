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
import androidx.core.content.FileProvider
import com.k1af.ft8af.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import radio.ks3ckc.cwaf.theme.Signal
import java.io.File
import java.io.IOException
import java.util.Locale

/** The bands a contact can be logged on that ADIF has a name for; 11m, for one, is not. */
private val ADIF_BANDS = setOf(
    "2200m", "630m", "160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m",
    "1.25m", "70cm", "33cm", "23cm",
)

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
        if (e.band in ADIF_BANDS) field("BAND", e.band)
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
        scope.launch {
            // Leaving the screen must not cut the file short.
            val saved = withContext(NonCancellable + Dispatchers.IO) { writeLog(context, uri, text) }
            context.toast(if (saved) "Saved ${qsoCount(count)}" else "The log could not be saved there")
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
