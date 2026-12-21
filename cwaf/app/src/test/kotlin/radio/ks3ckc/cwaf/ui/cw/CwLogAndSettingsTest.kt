package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import radio.ks3ckc.cwaf.cw.CwEngine
import radio.ks3ckc.cwaf.theme.Band20m
import radio.ks3ckc.cwaf.theme.Band40m
import radio.ks3ckc.cwaf.theme.TextMuted
import radio.ks3ckc.cwaf.ui.logbook.bandColor

/**
 * Editing and deleting log entries, and which Settings sub-screens can be
 * opened — the logic behind the Log and Settings tabs.
 */
class CwLogAndSettingsTest {

    private object NoCallsign : CallsignStore {
        override fun load(onLoaded: (String) -> Unit) = onLoaded("")

        override fun save(callsign: String) = Unit
    }

    private fun newState() = CwAppState(CwEngine(null), NoCallsign)

    private val logged = CwLogEntry(
        call = "W1AW", band = "20m", timeUtc = "14:05:10",
        rstSent = "599", rstRcvd = "579", exchRcvd = "HIRAM", wpm = 22,
    )

    // ---- editing an entry ----

    @Test
    fun edit_correctsTheCallsign_andKeepsEverythingElse() {
        val edited = editedLogEntry(logged, "W1AX", logged.rstSent, logged.rstRcvd, logged.exchRcvd)
        assertThat(edited).isEqualTo(logged.copy(call = "W1AX"))
    }

    @Test
    fun edit_trimsAndUpperCases_theWayOperateLogs() {
        val edited = editedLogEntry(logged, "  w1ax ", " 5nn ", "57n", " hiram  ct ")
        assertThat(edited).isEqualTo(
            logged.copy(call = "W1AX", rstSent = "5NN", rstRcvd = "57N", exchRcvd = "HIRAM  CT"),
        )
    }

    @Test
    fun edit_withABlankCallsign_isRefused() {
        assertThat(editedLogEntry(logged, "", "599", "599", "")).isNull()
        assertThat(editedLogEntry(logged, "   ", "599", "599", "")).isNull()
    }

    @Test
    fun edit_withABlankedReport_keepsTheLoggedOne() {
        val edited = editedLogEntry(logged, logged.call, "", "  ", logged.exchRcvd)
        assertThat(edited?.rstSent).isEqualTo("599")
        assertThat(edited?.rstRcvd).isEqualTo("579")
    }

    @Test
    fun edit_canClearTheExchange() {
        assertThat(editedLogEntry(logged, logged.call, "599", "579", "")?.exchRcvd).isEmpty()
    }

    @Test
    fun edit_neverChangesWhenOrWhereTheQsoWas() {
        val edited = editedLogEntry(logged, "K1AF", "559", "559", "PAT")!!
        assertThat(edited.band).isEqualTo(logged.band)
        assertThat(edited.timeUtc).isEqualTo(logged.timeUtc)
        assertThat(edited.wpm).isEqualTo(logged.wpm)
    }

    // ---- the log itself ----

    @Test
    fun updateLogEntry_replacesOnlyTheEntryAtThatPosition() {
        // Two QSOs equal field for field: the edit must land on the tapped one.
        val state = newState().apply { log.addAll(listOf(logged, logged, logged.copy(call = "K1AF"))) }

        state.updateLogEntry(1, logged.copy(call = "W1AX"))

        assertThat(state.log.map { it.call }).containsExactly("W1AW", "W1AX", "K1AF").inOrder()
    }

    @Test
    fun deleteLogEntry_removesOnlyTheEntryAtThatPosition() {
        val state = newState().apply { log.addAll(listOf(logged, logged.copy(call = "K1AF"), logged)) }

        state.deleteLogEntry(1)

        assertThat(state.log).containsExactly(logged, logged).inOrder()
    }

    @Test
    fun aPositionThatIsNotInTheLog_isIgnored() {
        val state = newState().apply { log.add(logged) }

        state.updateLogEntry(5, logged.copy(call = "K1AF"))
        state.updateLogEntry(-1, logged.copy(call = "K1AF"))
        state.deleteLogEntry(5)
        state.deleteLogEntry(-1)

        assertThat(state.log).containsExactly(logged)
    }

    @Test
    fun logSubtitle_countsQsos_andSaysHowToEditOnceThereIsOne() {
        assertThat(logSubtitle(0)).isEqualTo("0 QSOs · CW")
        assertThat(logSubtitle(1)).isEqualTo("1 QSO · CW · tap one to edit or delete")
        assertThat(logSubtitle(12)).isEqualTo("12 QSOs · CW · tap one to edit or delete")
    }

    @Test
    fun logRows_areColouredByTheirOwnBand() {
        // QSOs are no longer all on 20m, so the row's colour bar follows the entry.
        assertThat(bandColor("20m")).isEqualTo(Band20m)
        assertThat(bandColor("40m")).isEqualTo(Band40m)
        assertThat(bandColor("40m")).isNotEqualTo(bandColor("20m"))
        // 160m, 80m and 6m have no colour of their own: muted, not another band's.
        assertThat(bandColor("160m")).isEqualTo(TextMuted)
    }

    // ---- settings sub-screens ----

    @Test
    fun withTheChassis_bothSubScreensOpen() {
        assertThat(availableSettingsPages(hasChassis = true))
            .containsExactly(CwSettingsPage.RADIO_AUDIO, CwSettingsPage.CW_MODE).inOrder()
    }

    @Test
    fun withoutTheChassis_onlyCwModeOpens() {
        // Radio & Audio drives the rig through the chassis view model; a state
        // built without one (tests, previews) must not offer it.
        assertThat(availableSettingsPages(hasChassis = false)).containsExactly(CwSettingsPage.CW_MODE)
        assertThat(newState().mainViewModel).isNull()
    }
}
