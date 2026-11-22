package radio.ks3ckc.cwaf.ui.cw

import kotlin.random.Random

/**
 * Pure logic behind the CW trainer (the "I don't know Morse yet" learning mode).
 *
 * Kept out of the Composable so the character progression, group generation and
 * copy-scoring are unit-testable without a UI. The screen is a thin wrapper that
 * plays [CwTrainer.randomGroup] output as a sidetone and scores what the learner
 * typed back with [CwTrainer.scoreCopy].
 *
 * Progression follows the **Koch method**: start with just two characters sent
 * at full target speed, and add one new character per lesson once copy is solid.
 * Farnsworth spacing (wide gaps, fast characters) is applied by the caller via
 * [radio.ks3ckc.cwaf.cw.CwConfig], not here.
 */
internal object CwTrainer {

    /** The classic Koch character-introduction order. */
    val KOCH_ORDER: List<Char> = listOf(
        'K', 'M', 'R', 'S', 'U', 'A', 'P', 'T', 'L', 'O', 'W', 'I', '.', 'N', 'J',
        'E', 'F', '0', 'Y', 'V', 'G', '5', 'Q', '9', 'Z', 'H', '3', '8', 'B', '?',
        '4', '2', '7', 'C', '1', 'D', '6', 'X',
    )

    /** Lesson 1 teaches the first two characters; each later lesson adds one more. */
    val MAX_LESSON: Int = KOCH_ORDER.size - 1

    /**
     * The character pool for a Koch [lesson] (1-based). Lesson 1 = {K, M};
     * lesson n = the first (n + 1) characters of [KOCH_ORDER]. Clamped to the
     * valid range.
     */
    fun kochPool(lesson: Int): List<Char> {
        val count = (lesson.coerceIn(1, MAX_LESSON)) + 1
        return KOCH_ORDER.take(count)
    }

    /** A random practice group of [size] characters drawn (with repeats) from [pool]. */
    fun randomGroup(pool: List<Char>, size: Int, random: Random = Random.Default): String {
        require(size >= 0) { "size must be >= 0" }
        if (pool.isEmpty()) return ""
        val sb = StringBuilder(size)
        repeat(size) { sb.append(pool[random.nextInt(pool.size)]) }
        return sb.toString()
    }

    /**
     * How many characters the learner copied correctly, comparing [typed] to the
     * [sent] group position-by-position (case-insensitive, whitespace ignored).
     * Extra typed characters are ignored; missing ones simply don't score.
     */
    fun scoreCopy(sent: String, typed: String): Int {
        val a = sent.filterNot { it.isWhitespace() }.uppercase()
        val b = typed.filterNot { it.isWhitespace() }.uppercase()
        var correct = 0
        for (i in a.indices) {
            if (i < b.length && a[i] == b[i]) correct++
        }
        return correct
    }
}
