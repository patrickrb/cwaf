package radio.ks3ckc.cwaf.ui.cw

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

/** Pure trainer logic — Koch progression, group generation, copy scoring. */
class CwTrainerTest {

    @Test
    fun koch_lesson_one_is_k_and_m() {
        assertThat(CwTrainer.kochPool(1)).containsExactly('K', 'M').inOrder()
    }

    @Test
    fun each_lesson_adds_one_character() {
        for (lesson in 1 until CwTrainer.MAX_LESSON) {
            assertThat(CwTrainer.kochPool(lesson + 1).size)
                .isEqualTo(CwTrainer.kochPool(lesson).size + 1)
        }
    }

    @Test
    fun lesson_is_clamped_to_valid_range() {
        assertThat(CwTrainer.kochPool(0)).isEqualTo(CwTrainer.kochPool(1))
        assertThat(CwTrainer.kochPool(9999)).hasSize(CwTrainer.KOCH_ORDER.size)
    }

    @Test
    fun random_group_has_requested_size_and_only_pool_chars() {
        val pool = CwTrainer.kochPool(5)
        val group = CwTrainer.randomGroup(pool, 12, Random(7))
        assertThat(group).hasLength(12)
        assertThat(group.all { it in pool }).isTrue()
    }

    @Test
    fun random_group_is_deterministic_for_a_fixed_seed() {
        val pool = CwTrainer.kochPool(4)
        assertThat(CwTrainer.randomGroup(pool, 10, Random(123)))
            .isEqualTo(CwTrainer.randomGroup(pool, 10, Random(123)))
    }

    @Test
    fun score_copy_counts_correct_positions_ignoring_case_and_space() {
        assertThat(CwTrainer.scoreCopy("KMKM", "KMKM")).isEqualTo(4)
        assertThat(CwTrainer.scoreCopy("KMKM", "kmkm")).isEqualTo(4)
        assertThat(CwTrainer.scoreCopy("KMKM", "KXKM")).isEqualTo(3)
        assertThat(CwTrainer.scoreCopy("K M K M", "KMKM")).isEqualTo(4)
        assertThat(CwTrainer.scoreCopy("KMKM", "")).isEqualTo(0)
        assertThat(CwTrainer.scoreCopy("KMKM", "KM")).isEqualTo(2) // short answer scores what it got
    }
}
