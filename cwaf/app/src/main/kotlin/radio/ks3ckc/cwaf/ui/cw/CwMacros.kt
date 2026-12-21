package radio.ks3ckc.cwaf.ui.cw

import com.k1af.ft8af.database.DatabaseOpr

/**
 * The macros a fresh install starts with, one per slot. {AR}/{SK}/{BT}/{KN}
 * expand to the run-together prosigns the keyer sends as a single character.
 * CW convention uses "73", "TU", "GM/GA/GE".
 */
internal val DEFAULT_CW_MACROS: List<CwMacro> = listOf(
    CwMacro("CQ", "F1", "CQ CQ CQ DE {MYCALL} {MYCALL} {MYCALL} K"),
    CwMacro("ANS", "F2", "{CALL} DE {MYCALL} {MYCALL} K"),
    CwMacro("RST", "F3", "{CALL} DE {MYCALL} UR {RST} {RST} = HW CPY? {CALL} DE {MYCALL} K"),
    CwMacro("TU", "F4", "{CALL} TU 73 DE {MYCALL} {SK}"),
    CwMacro("AGN", "F5", "{CALL} AGN AGN DE {MYCALL} K"),
    CwMacro("MY", "F6", "DE {MYCALL} {MYCALL}"),
    CwMacro("QRZ", "F7", "QRZ DE {MYCALL} K"),
    CwMacro("73", "F8", "{CALL} TU GL 73 {SK}"),
)

/** A macro's name has to fit on its button in the Operate grid. */
internal const val MACRO_NAME_MAX = 6

/** Long enough for a full contest exchange, short enough to stay one over. */
internal const val MACRO_TEXT_MAX = 160

/** The tokens a macro may contain, shown in the editor. */
internal const val MACRO_TOKEN_HELP =
    "{MYCALL} your callsign · {CALL} their callsign · {RST} the report you send · " +
        "{AR} {SK} {BT} {KN} prosigns"

/** Macro text as it is stored and sent: upper case, on one line, single-spaced. */
private fun tidyMacroField(raw: String): String =
    raw.uppercase().replace(Regex("\\s+"), " ").trim()

/**
 * [original] with the editor's [name] and [text] applied, or null when the
 * edit cannot be saved: a macro with no name has no button label, and one with
 * no text sends nothing. The slot's key ([CwMacro.key]) is never edited.
 */
internal fun editedMacro(original: CwMacro, name: String, text: String): CwMacro? {
    val tidyName = tidyMacroField(name).take(MACRO_NAME_MAX).trim()
    val tidyText = tidyMacroField(text).take(MACRO_TEXT_MAX).trim()
    if (tidyName.isEmpty() || tidyText.isEmpty()) return null
    return original.copy(name = tidyName, text = tidyText)
}

/**
 * One config-table value holding every macro: a line per slot, `name<TAB>text`.
 * The slot is the line's position, so the keys (F1…) are not stored. Read back
 * by [decodeMacros].
 */
internal fun encodeMacros(macros: List<CwMacro>): String =
    macros.joinToString("\n") { "${tidyMacroField(it.name)}\t${tidyMacroField(it.text)}" }

/**
 * Read macros written by [encodeMacros]. Always returns one macro per default
 * slot: a slot that is missing or unreadable — nothing saved yet, a line that
 * lost its name or text — keeps its default, and lines beyond the last slot are
 * ignored.
 */
internal fun decodeMacros(saved: String?): List<CwMacro> {
    val lines = saved.orEmpty().split('\n')
    return DEFAULT_CW_MACROS.mapIndexed { slot, default ->
        val parts = lines.getOrNull(slot)?.split('\t', limit = 2)
        if (parts == null || parts.size != 2) default else editedMacro(default, parts[0], parts[1]) ?: default
    }
}

/** The Macros screen's subtitle: what a tap does, and how to change one. */
internal const val MACROS_SUBTITLE =
    "Tap a macro to load it into the keyer. Hold one to edit it. Variables fill in at send time."

// ---- Persistence ---------------------------------------------------------------

/** Config-table key the macros are saved under. */
internal const val CW_MACROS_CONFIG_KEY = "cwMacros"

/** Where the macros are kept between sessions. */
interface CwMacroStore {
    /**
     * Read the saved macros and pass them to [onLoaded] (the defaults when
     * nothing is saved). The read may be asynchronous: [onLoaded] can run later
     * and on any thread.
     */
    fun load(onLoaded: (List<CwMacro>) -> Unit)

    fun save(macros: List<CwMacro>)
}

/** A [CwMacroStore] that forgets when the app closes — for tests and previews. */
class InMemoryCwMacroStore(private var saved: List<CwMacro> = DEFAULT_CW_MACROS) : CwMacroStore {
    override fun load(onLoaded: (List<CwMacro>) -> Unit) = onLoaded(saved)

    override fun save(macros: List<CwMacro>) {
        saved = macros
    }
}

/**
 * [CwMacroStore] backed by the app's local config table, under
 * [CW_MACROS_CONFIG_KEY]. [readConfig] and [writeConfig] are the database
 * calls, injected so this class can be unit-tested without a database; the app
 * builds it with [configCwMacroStore].
 */
class ConfigCwMacroStore(
    private val readConfig: (key: String, onValue: (String?) -> Unit) -> Unit,
    private val writeConfig: (key: String, value: String) -> Unit,
) : CwMacroStore {

    override fun load(onLoaded: (List<CwMacro>) -> Unit) {
        readConfig(CW_MACROS_CONFIG_KEY) { value -> onLoaded(decodeMacros(value)) }
    }

    override fun save(macros: List<CwMacro>) {
        writeConfig(CW_MACROS_CONFIG_KEY, encodeMacros(macros))
    }
}

/** The app's [CwMacroStore]: the config table of [databaseOpr], read and written off the main thread. */
fun configCwMacroStore(databaseOpr: DatabaseOpr): CwMacroStore =
    ConfigCwMacroStore(configReader(databaseOpr), configWriter(databaseOpr))
