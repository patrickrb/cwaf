package radio.ks3ckc.cwaf.ui.cw

import com.k1af.ft8af.database.DatabaseOpr
import radio.ks3ckc.cwaf.cw.CwConfig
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
 * @param squelch       only print while a tone is present
 */
data class CwModePrefs(
    val charWpm: Int = DEFAULT_WPM,
    val farnsworthWpm: Int = DEFAULT_WPM,
    val toneHz: Int = DEFAULT_TONE_HZ,
    val squelch: Boolean = true,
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
            squelch = it.squelch,
        )
    }

    /** One config-table value, e.g. `wpm=20;fw=20;tone=650;sq=1`. Read back by [decode]. */
    fun encode(): String = "wpm=$charWpm;fw=$farnsworthWpm;tone=$toneHz;sq=${if (squelch) 1 else 0}"

    companion object {
        const val DEFAULT_WPM = 20
        const val DEFAULT_TONE_HZ = 650
        const val MIN_WPM = 5
        const val MAX_WPM = 60

        /** Tone limits: inside an SSB rig's audio passband, and inside the waterfall's span. */
        const val MIN_TONE_HZ = 300
        const val MAX_TONE_HZ = 2700
        const val TONE_STEP_HZ = 10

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
                squelch = when (fields["sq"]) {
                    "0" -> false
                    "1" -> true
                    else -> defaults.squelch
                },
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
