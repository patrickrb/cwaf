package radio.ks3ckc.cwaf.ui.cw

import com.k1af.ft8af.database.DatabaseOpr
import radio.ks3ckc.cwaf.cw.CwConfig
import radio.ks3ckc.cwaf.cw.CwSquelchMode
import kotlin.math.roundToInt

/**
 * The CW settings an operator changes and expects to find again next time:
 * keying speed, Farnsworth spacing, the tone, and the squelch. Edited on the
 * Operate screen (steppers, tap-to-tune), the Trainer, and Settings → CW Mode;
 * all of them go through [CwAppState.updateMode], which persists the result and
 * applies it to the live modem.
 *
 * The defaults are [CwConfig]'s defaults, so a fresh install runs exactly the
 * modem the engine starts with.
 *
 * @param charWpm       keying (character) speed
 * @param farnsworthWpm overall text speed; equal to [charWpm] means Farnsworth
 *                      spacing is off
 * @param toneHz        the audio tone transmitted and listened for
 * @param squelchMode     how the decoder decides a signal is present, so it
 *                        prints nothing on an empty channel
 * @param squelchMarginDb semi-automatic squelch: how far above the noise floor
 *                        a tone must be, in dB
 * @param squelchLevelDb  manual squelch: the tone level that opens it, in dB
 *                        below full scale (so always ≤ 0)
 */
data class CwModePrefs(
    val charWpm: Int = DEFAULT_WPM,
    val farnsworthWpm: Int = DEFAULT_WPM,
    val toneHz: Int = DEFAULT_TONE_HZ,
    val squelchMode: CwSquelchMode = CwSquelchMode.AUTO,
    val squelchMarginDb: Int = DEFAULT_SQUELCH_MARGIN_DB,
    val squelchLevelDb: Int = DEFAULT_SQUELCH_LEVEL_DB,
) {
    /** Whether the gaps are being stretched to a slower overall speed. */
    val farnsworthOn: Boolean get() = farnsworthWpm < charWpm

    /** The same settings forced into their legal ranges. */
    fun normalized(): CwModePrefs {
        val wpm = charWpm.coerceIn(MIN_WPM, MAX_WPM)
        return copy(
            charWpm = wpm,
            farnsworthWpm = farnsworthWpm.coerceIn(MIN_WPM, wpm),
            toneHz = snapTone(toneHz),
            squelchMarginDb = squelchMarginDb.coerceIn(MIN_SQUELCH_MARGIN_DB, MAX_SQUELCH_MARGIN_DB),
            squelchLevelDb = squelchLevelDb.coerceIn(MIN_SQUELCH_LEVEL_DB, MAX_SQUELCH_LEVEL_DB),
        )
    }

    /**
     * Change the keying speed. Farnsworth spacing that is off stays off: the
     * text speed follows the keying speed instead of being left behind, which
     * would quietly stretch every gap. Spacing that is on keeps its own speed,
     * capped at the new keying speed.
     */
    fun withSpeed(wpm: Int): CwModePrefs {
        val next = wpm.coerceIn(MIN_WPM, MAX_WPM)
        return copy(charWpm = next, farnsworthWpm = if (farnsworthOn) farnsworthWpm.coerceAtMost(next) else next)
    }

    /** [base] with these settings applied; sample rate and keying shape are kept. */
    fun applyTo(base: CwConfig): CwConfig = normalized().let {
        base.copy(
            charWpm = it.charWpm,
            farnsworthWpm = it.farnsworthWpm,
            toneHz = it.toneHz.toDouble(),
            squelchMode = it.squelchMode,
            squelchMarginDb = it.squelchMarginDb.toDouble(),
            squelchLevelDb = it.squelchLevelDb.toDouble(),
        )
    }

    /**
     * One config-table value, e.g. `wpm=20;fw=20;tone=650;sq=1;sqm=10;sql=-40`.
     * Read back by [decode]. `sq` is the squelch mode's [SQUELCH_CODES] number.
     */
    fun encode(): String =
        "wpm=$charWpm;fw=$farnsworthWpm;tone=$toneHz;sq=${SQUELCH_CODES.getValue(squelchMode)}" +
            ";sqm=$squelchMarginDb;sql=$squelchLevelDb"

    companion object {
        const val DEFAULT_WPM = 20
        const val DEFAULT_TONE_HZ = 650
        const val MIN_WPM = 5
        const val MAX_WPM = 60

        /** Tone limits: inside an SSB rig's audio passband, and inside the waterfall's span. */
        const val MIN_TONE_HZ = 300
        const val MAX_TONE_HZ = 2700
        const val TONE_STEP_HZ = 10

        /** Semi-automatic squelch: dB above the noise floor. Below about 7 it opens on noise alone. */
        const val DEFAULT_SQUELCH_MARGIN_DB = 10
        const val MIN_SQUELCH_MARGIN_DB = 1
        const val MAX_SQUELCH_MARGIN_DB = 40

        /** Manual squelch: dB relative to a full-scale tone. */
        const val DEFAULT_SQUELCH_LEVEL_DB = -40
        const val MIN_SQUELCH_LEVEL_DB = -90
        const val MAX_SQUELCH_LEVEL_DB = 0

        /**
         * The number each squelch mode is saved as. 0 and 1 are what the earlier
         * on/off switch wrote, so "off" stays off and "on" becomes automatic.
         */
        val SQUELCH_CODES: Map<CwSquelchMode, Int> = mapOf(
            CwSquelchMode.OFF to 0,
            CwSquelchMode.AUTO to 1,
            CwSquelchMode.SEMI to 2,
            CwSquelchMode.MANUAL to 3,
        )

        /** [hz] rounded to the tone step and held inside the tone limits. */
        fun snapTone(hz: Int): Int =
            ((hz.toDouble() / TONE_STEP_HZ).roundToInt() * TONE_STEP_HZ).coerceIn(MIN_TONE_HZ, MAX_TONE_HZ)

        /**
         * Read settings written by [encode]. Anything missing or unreadable —
         * no saved value yet, a field from a newer or older version — falls
         * back to that field's default, and the result is always in range.
         */
        fun decode(saved: String?): CwModePrefs {
            val fields = saved.orEmpty().split(';').mapNotNull { part ->
                val (key, value) = part.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                key.trim() to value.trim()
            }.toMap()
            val defaults = CwModePrefs()
            return CwModePrefs(
                charWpm = fields["wpm"]?.toIntOrNull() ?: defaults.charWpm,
                farnsworthWpm = fields["fw"]?.toIntOrNull() ?: fields["wpm"]?.toIntOrNull() ?: defaults.farnsworthWpm,
                toneHz = fields["tone"]?.toIntOrNull() ?: defaults.toneHz,
                squelchMode = fields["sq"]?.toIntOrNull()
                    ?.let { code -> SQUELCH_CODES.entries.firstOrNull { it.value == code }?.key }
                    ?: defaults.squelchMode,
                squelchMarginDb = fields["sqm"]?.toIntOrNull() ?: defaults.squelchMarginDb,
                squelchLevelDb = fields["sql"]?.toIntOrNull() ?: defaults.squelchLevelDb,
            ).normalized()
        }
    }
}

/**
 * The tone under a tap on the waterfall: [fraction] is the tap's position
 * across it (0 = left edge, 1 = right edge) and [spanHz] the frequency at the
 * right edge. Snapped to the tone step and held inside the tone limits, so a
 * tap at either edge still lands on a usable tone.
 */
internal fun toneForWaterfallTap(fraction: Float, spanHz: Double): Int =
    CwModePrefs.snapTone((fraction.coerceIn(0f, 1f) * spanHz).roundToInt())

// ---- Labels (pure, unit-tested) ------------------------------------------------

/** "20 WPM", or "20/15 WPM" with Farnsworth spacing on (keying speed / text speed). */
internal fun speedLabel(mode: CwModePrefs): String =
    if (mode.farnsworthOn) "${mode.charWpm}/${mode.farnsworthWpm} WPM" else "${mode.charWpm} WPM"

/** The Farnsworth row's value: the text speed, or "Off" when the gaps are not stretched. */
internal fun farnsworthLabel(mode: CwModePrefs): String =
    if (mode.farnsworthOn) "${mode.farnsworthWpm} WPM" else "Off"

/** The squelch modes in the order the picker lists them. */
internal val SQUELCH_MODE_ORDER: List<CwSquelchMode> =
    listOf(CwSquelchMode.AUTO, CwSquelchMode.SEMI, CwSquelchMode.MANUAL, CwSquelchMode.OFF)

/** A squelch mode's name in the picker and on the Squelch row. */
internal fun squelchModeName(mode: CwSquelchMode): String = when (mode) {
    CwSquelchMode.OFF -> "Off"
    CwSquelchMode.AUTO -> "Automatic"
    CwSquelchMode.SEMI -> "Semi-automatic"
    CwSquelchMode.MANUAL -> "Manual"
}

/** What the chosen squelch mode does, under the Squelch row. */
internal fun squelchModeDescription(mode: CwSquelchMode): String = when (mode) {
    CwSquelchMode.OFF -> "Always open. Copies the weakest signals, and prints noise between them"
    CwSquelchMode.AUTO -> "Follows the band's noise floor and opens when a tone stands clear of it"
    CwSquelchMode.SEMI -> "Follows the band's noise floor; you choose how far above it a tone must be"
    CwSquelchMode.MANUAL -> "Opens above a level you set. It does not follow the noise"
}

/** A level on the decoder's scale for display, e.g. "−42 dB" (a real minus sign, not a hyphen). */
internal fun dbLabel(db: Double): String {
    val rounded = db.roundToInt()
    return if (rounded < 0) "−${-rounded} dB" else "$rounded dB"
}

/**
 * The live line under the squelch settings: what the decoder hears right now,
 * so a margin or a manual level can be chosen against real numbers.
 *
 * @param levelDb the tone's level, [noiseFloorDb] the tracked noise floor, both
 *                in dB relative to a full-scale tone
 */
internal fun squelchReadout(levelDb: Double, noiseFloorDb: Double, open: Boolean): String {
    val above = (levelDb - noiseFloorDb).roundToInt().coerceAtLeast(0)
    return "Tone ${dbLabel(levelDb)} · noise floor ${dbLabel(noiseFloorDb)} · $above dB above · " +
        if (open) "open" else "closed"
}

/** The Settings landing row for CW Mode, e.g. "20 WPM · 650 Hz tone". */
internal fun cwModeSummary(mode: CwModePrefs): String = "${speedLabel(mode)} · ${mode.toneHz} Hz tone"

// ---- Persistence ---------------------------------------------------------------

/** Config-table key the CW settings are saved under. */
internal const val CW_MODE_CONFIG_KEY = "cwMode"

/** Where the CW settings are kept between sessions. */
interface CwPrefsStore {
    /**
     * Read the saved settings and pass them to [onLoaded] (the defaults when
     * nothing is saved). The read may be asynchronous: [onLoaded] can run later
     * and on any thread.
     */
    fun load(onLoaded: (CwModePrefs) -> Unit)

    fun save(prefs: CwModePrefs)
}

/** A [CwPrefsStore] that forgets when the app closes — for tests and previews. */
class InMemoryCwPrefsStore(private var saved: CwModePrefs = CwModePrefs()) : CwPrefsStore {
    override fun load(onLoaded: (CwModePrefs) -> Unit) = onLoaded(saved)

    override fun save(prefs: CwModePrefs) {
        saved = prefs
    }
}

/**
 * [CwPrefsStore] backed by the app's local config table, under
 * [CW_MODE_CONFIG_KEY]. [readConfig] and [writeConfig] are the database calls,
 * injected so this class can be unit-tested without a database; the app builds
 * it with [configCwPrefsStore].
 */
class ConfigCwPrefsStore(
    private val readConfig: (key: String, onValue: (String?) -> Unit) -> Unit,
    private val writeConfig: (key: String, value: String) -> Unit,
) : CwPrefsStore {

    override fun load(onLoaded: (CwModePrefs) -> Unit) {
        readConfig(CW_MODE_CONFIG_KEY) { value -> onLoaded(CwModePrefs.decode(value)) }
    }

    override fun save(prefs: CwModePrefs) {
        writeConfig(CW_MODE_CONFIG_KEY, prefs.encode())
    }
}

/** The app's [CwPrefsStore]: the config table of [databaseOpr], read and written off the main thread. */
fun configCwPrefsStore(databaseOpr: DatabaseOpr): CwPrefsStore =
    ConfigCwPrefsStore(configReader(databaseOpr), configWriter(databaseOpr))
