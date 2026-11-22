package radio.ks3ckc.cwaf.cw

/**
 * International (ITU) Morse code tables plus a few common prosigns.
 *
 * Each character maps to a dot/dash *pattern string* built from `.` (dit) and
 * `-` (dah); the timing (how long a dit is, how big the gaps are) lives in
 * [CwConfig] and [CwEncoder], not here, so this object stays pure data and is
 * trivially unit-testable in both directions.
 *
 * The map is built once and inverted so [encode] and [decode] can never
 * disagree. Letters are upper-cased before lookup. Characters with no Morse
 * representation return `null` and are skipped by the encoder.
 *
 * Prosigns (procedural signals sent as a single run-together character, no
 * intra-character gap) are exposed as multi-letter *names* in [PROSIGNS] — e.g.
 * `<AR>` = end-of-message `.-.-.`, `<SK>` = end-of-contact `...-.-`. The UI/macro
 * layer expands `<AR>`-style tokens; the modem itself only ever sees patterns.
 */
internal object Morse {

    /** char -> dit/dah pattern (`.`/`-`). The canonical table; everything derives from it. */
    val TABLE: Map<Char, String> = linkedMapOf(
        'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
        'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
        'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
        'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
        'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
        'Z' to "--..",
        '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--",
        '4' to "....-", '5' to ".....", '6' to "-....", '7' to "--...",
        '8' to "---..", '9' to "----.",
        '.' to ".-.-.-", ',' to "--..--", '?' to "..--..", '\'' to ".----.",
        '!' to "-.-.--", '/' to "-..-.", '(' to "-.--.", ')' to "-.--.-",
        '&' to ".-...", ':' to "---...", ';' to "-.-.-.", '=' to "-...-",
        '+' to ".-.-.", '-' to "-....-", '_' to "..--.-", '"' to ".-..-.",
        '$' to "...-..-", '@' to ".--.-.",
    )

    /**
     * Named prosigns sent as a single character (elements run together, no
     * inter-letter gap). The name is what the macro/UI layer writes between
     * angle brackets, e.g. `<BT>` for the double-dash break.
     */
    val PROSIGNS: Map<String, String> = linkedMapOf(
        "AR" to ".-.-.",    // end of message
        "SK" to "...-.-",   // end of contact (a.k.a. VA)
        "KN" to "-.--.",    // invitation to a specific station ("go only")
        "BT" to "-...-",    // break / new paragraph (= sign)
        "AS" to ".-...",    // wait / standby
        "BK" to "-...-.-",  // break-in
        "SOS" to "...---...",
    )

    private val reverse: Map<String, Char> = TABLE.entries.associate { (k, v) -> v to k }

    /** Pattern (dits/dahs) for a single character, or `null` if it has no code. */
    fun encode(ch: Char): String? = TABLE[ch.uppercaseChar()]

    /** The character for a dit/dah [pattern], or `null` if the pattern is unknown. */
    fun decode(pattern: String): Char? = reverse[pattern]

    /** The pattern for a named prosign (without the angle brackets), or `null`. */
    fun prosign(name: String): String? = PROSIGNS[name.uppercase()]
}
