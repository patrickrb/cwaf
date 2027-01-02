package radio.ks3ckc.cwaf.ui.cw

import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** The ADIF file other logbooks import. */
@RunWith(RobolectricTestRunner::class)
class CwLogExportTest {

    private val jan1 = 1_798_812_310_000 // 2027-01-01 14:05:10 UTC

    private val logged = CwLogEntry(
        call = "W1AW", band = "20m", timeUtc = "14:05:10", rstSent = "599", rstRcvd = "579",
        exchRcvd = "HIRAM CT", timeMs = jan1, freqHz = 14_030_050, myCall = "K1AF/P",
    )

    private fun records(vararg entries: CwLogEntry) =
        adifLog(entries.toList(), "1.0", jan1).substringAfter("<EOH>\n").lines().filter { it.isNotEmpty() }

    @Test
    fun aContact_isWrittenInFull() {
        assertThat(records(logged)).containsExactly(
            "<CALL:4>W1AW <QSO_DATE:8>20270101 <TIME_ON:6>140510 <MODE:2>CW <BAND:3>20m <FREQ:9>14.030050 " +
                "<RST_SENT:3>599 <RST_RCVD:3>579 <SRX_STRING:8>HIRAM CT <COMMENT:8>HIRAM CT " +
                "<STATION_CALLSIGN:6>K1AF/P <EOR>",
        )
    }

    @Test
    fun theHeader_saysWhatWroteIt_andDoesNotStartWithATag() {
        val header = adifLog(emptyList(), "0.6.0", jan1)
        assertThat(header).startsWith("CWAF")
        assertThat(header).contains("<PROGRAMVERSION:5>0.6.0 <CREATED_TIMESTAMP:15>20270101 140510 <EOH>")
    }

    @Test
    fun contacts_areOldestFirst() {
        val later = logged.copy(call = "K1ABC", timeMs = jan1 + 60_000)
        assertThat(records(later, logged).map { it.substringBefore(" <QSO") })
            .containsExactly("<CALL:4>W1AW", "<CALL:5>K1ABC").inOrder()
    }

    @Test
    fun emptyAndUnknownValues_areLeftOut() {
        // 11m is not an ADIF band, and a bad one makes importers reject the record.
        val bare = logged.copy(band = "11m", freqHz = 0, exchRcvd = "", myCall = "", rstRcvd = " ")
        assertThat(records(bare)).containsExactly(
            "<CALL:4>W1AW <QSO_DATE:8>20270101 <TIME_ON:6>140510 <MODE:2>CW <RST_SENT:3>599 <EOR>",
        )
    }

    @Test
    fun textThatIsNotAscii_keepsTheDeclaredLengthRight() {
        assertThat(records(logged.copy(exchRcvd = "ÅSE\nNO")).single()).contains("<SRX_STRING:6>?SE?NO <COMMENT:6>?SE?NO ")
    }

    @Test
    fun savingOverALongerFile_leavesNothingOfIt() {
        val file = File.createTempFile("log", ".adi").apply { writeText("x".repeat(5_000)) }
        val text = adifLog(listOf(logged), "1.0", jan1)
        assertThat(writeLog(ApplicationProvider.getApplicationContext(), Uri.fromFile(file), text)).isTrue()
        assertThat(file.readText()).isEqualTo(text)
    }

    @Test
    fun aPlaceThatCannotBeWritten_isReportedNotThrown() {
        val nowhere = Uri.fromFile(File("/no/such/folder/log.adi"))
        assertThat(writeLog(ApplicationProvider.getApplicationContext(), nowhere, "x")).isFalse()
    }
}
