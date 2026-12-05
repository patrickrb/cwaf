package radio.ks3ckc.cwaf.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * The wordmark is a thin @Composable over [CwafWordmarkSegments]; the
 * segmentation (what it spells, how the tones split) is the testable logic.
 */
class WordmarkTest {

    @Test
    fun segments_spell_cwaf() {
        val text = CwafWordmarkSegments.joinToString("") { it.text }
        assertThat(text).isEqualTo("CWAF")
    }

    @Test
    fun trailing_af_uses_mark_then_space_two_tone() {
        // "CW" base, then "A" = MARK (signal red), "F" = SPACE (lighter red).
        assertThat(CwafWordmarkSegments.map { it.tone }).containsExactly(
            WordmarkTone.BASE,
            WordmarkTone.MARK,
            WordmarkTone.SPACE,
        ).inOrder()

        val mark = CwafWordmarkSegments.single { it.tone == WordmarkTone.MARK }
        val space = CwafWordmarkSegments.single { it.tone == WordmarkTone.SPACE }
        assertThat(mark.text).isEqualTo("A")
        assertThat(space.text).isEqualTo("F")
    }
}
