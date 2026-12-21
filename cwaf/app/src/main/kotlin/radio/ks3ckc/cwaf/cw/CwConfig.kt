package radio.ks3ckc.cwaf.cw

/**
 * How the decoder decides a signal is present, so an idle channel prints
 * nothing instead of noise read as dits.
 */
enum class CwSquelchMode {
    /** Always open: copies the weakest signals, and prints noise between them. */
    OFF,

    /** Opens when the tone rises [CwConfig.AUTO_SQUELCH_MARGIN_DB] above the noise floor it tracks. */
    AUTO,

    /** Like [AUTO], but the operator chooses how far above the noise floor ([CwConfig.squelchMarginDb]). */
    SEMI,

    /** Opens above a fixed level the operator chooses ([CwConfig.squelchLevelDb]); the noise is not tracked. */
    MANUAL,
}

/**
 * Parameters shared by [CwEncoder] and [CwDecoder].
 *
 * CW has no fixed symbol rate the way RTTY does; speed is expressed in **words
 * per minute** against the standard reference word "PARIS" (50 dit-units). From
 * [charWpm] everything else derives: a dit is `1200 / charWpm` ms, a dah is
 * three dits, the intra-character gap is one dit, the inter-character gap three,
 * and the inter-word gap seven.
 *
 * **Farnsworth timing** ([farnsworthWpm]) keeps the *elements* sent at the
 * faster [charWpm] but stretches the inter-character and inter-word gaps so the
 * overall text rate matches the slower [farnsworthWpm] — the standard way to
 * learn code at a character speed that discourages dit-counting. When
 * [farnsworthWpm] == [charWpm] the timing reduces to plain PARIS.
 *
 * @param charWpm       element (character) speed in WPM — sets the dit length
 * @param farnsworthWpm overall text speed in WPM; must be ≤ [charWpm]
 * @param toneHz        sidetone / keying audio frequency in Hz (RX & TX)
 * @param sampleRate    audio sample rate in Hz
 * @param riseTimeMs    raised-cosine key envelope ramp (ms) — soft keying to
 *                      suppress the key-clicks a hard on/off edge would splatter
 * @param squelchMode     how the decoder decides a signal is present
 * @param squelchMarginDb [CwSquelchMode.SEMI]: how far above the tracked noise
 *                        floor the tone must rise to open the squelch, in dB
 * @param squelchLevelDb  [CwSquelchMode.MANUAL]: the tone level that opens the
 *                        squelch, in dB relative to a full-scale tone (0 dB)
 */
data class CwConfig(
    val charWpm: Int = 20,
    val farnsworthWpm: Int = 20,
    val toneHz: Double = 650.0,
    val sampleRate: Int = 12000,
    val riseTimeMs: Double = 5.0,
    val squelchMode: CwSquelchMode = CwSquelchMode.AUTO,
    val squelchMarginDb: Double = AUTO_SQUELCH_MARGIN_DB,
    val squelchLevelDb: Double = DEFAULT_SQUELCH_LEVEL_DB,
) {
    init {
        require(charWpm > 0) { "charWpm must be > 0" }
        require(farnsworthWpm in 1..charWpm) { "farnsworthWpm must be in 1..charWpm" }
        require(toneHz > 0.0) { "toneHz must be > 0" }
        require(sampleRate > 0) { "sampleRate must be > 0" }
        require(riseTimeMs >= 0.0) { "riseTimeMs must be >= 0" }
        require(squelchMarginDb >= 0.0) { "squelchMarginDb must be >= 0" }
        require(squelchLevelDb <= 0.0) { "squelchLevelDb must be <= 0 (dB below full scale)" }
    }

    /**
     * The margin over the noise floor the squelch opens at, or null when the
     * mode does not track the noise ([CwSquelchMode.OFF], [CwSquelchMode.MANUAL]).
     */
    val squelchOpenMarginDb: Double?
        get() = when (squelchMode) {
            CwSquelchMode.AUTO -> AUTO_SQUELCH_MARGIN_DB
            CwSquelchMode.SEMI -> squelchMarginDb
            CwSquelchMode.OFF, CwSquelchMode.MANUAL -> null
        }

    /** One dit in milliseconds at the element speed ([charWpm]). */
    val ditMs: Double get() = 1200.0 / charWpm

    /** One dit in audio samples at the element speed (may be fractional). */
    val ditSamples: Double get() = sampleRate * ditMs / 1000.0

    /**
     * The gap "unit" in samples used for the inter-character and inter-word
     * spacing. Under Farnsworth this is the (longer) dit of [farnsworthWpm], so
     * gaps stretch while the dits/dahs stay at [charWpm]; without Farnsworth it
     * equals [ditSamples].
     */
    val gapUnitSamples: Double get() = sampleRate * (1200.0 / farnsworthWpm) / 1000.0

    /**
     * How far either side of [toneHz] the decoder hears, in Hz: the corner of
     * its tone detector's low-pass. A few times the keying (dit) rate — fast
     * enough to resolve a dit edge, slow enough to reject the tone's own ripple
     * — so it widens with speed.
     */
    val detectorHalfWidthHz: Double get() = ((charWpm / 1.2) * 4.0).coerceIn(40.0, 300.0)

    /** Envelope ramp length in samples (clamped so it never exceeds half a dit). */
    val riseSamples: Int
        get() = (sampleRate * riseTimeMs / 1000.0).toInt().coerceIn(0, (ditSamples / 2).toInt().coerceAtLeast(0))

    companion object {
        /**
         * How far above the noise floor [CwSquelchMode.AUTO] opens. Band noise
         * alone reads up to about 7 dB on the decoder's measure (its peaks over
         * its own floor), whatever the audio level, so 10 dB stays shut on noise
         * and opens on anything the decoder can copy.
         */
        const val AUTO_SQUELCH_MARGIN_DB = 10.0

        /** Where [CwSquelchMode.MANUAL] starts: a tone 40 dB below full scale. */
        const val DEFAULT_SQUELCH_LEVEL_DB = -40.0
    }
}
