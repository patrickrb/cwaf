package radio.ks3ckc.cwaf.ui.settings

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Which rows the Radio & Audio screen shows. The FT8 screens it was written
 * for see all of them; a front end that passes showFt8Rows = false (CWAF's CW
 * settings) is spared the ones it does not read.
 */
class RadioAudioRowsTest {

    @Test
    fun byDefault_everyRowIsShown_inDisplayOrder() {
        assertThat(radioRows(showFt8Rows = true)).containsExactlyElementsIn(RadioRow.entries).inOrder()
        assertThat(audioRows(showFt8Rows = true)).containsExactlyElementsIn(AudioRow.entries).inOrder()
    }

    @Test
    fun withoutFt8Rows_theRadioCardKeepsTheRigSetup() {
        assertThat(radioRows(showFt8Rows = false)).containsExactly(
            RadioRow.RIG_MODEL,
            RadioRow.CONTROL_MODE,
            RadioRow.CONNECTION_MODE,
            RadioRow.BAUD_RATE,
        ).inOrder()
    }

    @Test
    fun withoutFt8Rows_theFt8BandListAndAudioOffsetAreGone() {
        // "Audio Frequency" is FT8's TX offset. In a CW app it reads like the
        // tone setting and changes nothing; the band list is FT8 frequencies.
        val rows = radioRows(showFt8Rows = false)
        assertThat(rows).containsNoneOf(
            RadioRow.BAND_FREQUENCY,
            RadioRow.ENABLED_BANDS,
            RadioRow.AUDIO_FREQUENCY,
            RadioRow.SPECTRUM_WIDTH,
        )
    }

    @Test
    fun withoutFt8Rows_theAudioCardKeepsDevicesAndLevels() {
        // Input gain and TX level act on the shared recorder and keyed-audio
        // transmitter, so they stay; only the FT8 strip's slider toggle goes.
        assertThat(audioRows(showFt8Rows = false)).containsExactly(
            AudioRow.AUDIO_INPUT,
            AudioRow.AUDIO_OUTPUT,
            AudioRow.INPUT_VOLUME,
            AudioRow.TX_VOLUME,
            AudioRow.PER_BAND_VOLUME,
        ).inOrder()
    }
}
