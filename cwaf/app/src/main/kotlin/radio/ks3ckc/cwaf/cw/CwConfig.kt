package radio.ks3ckc.cwaf.cw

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
 * @param squelch       gate the decoder on tone energy so an idle/noisy channel
 *                      doesn't print garbage
 * @param squelchFloor  smoothed tone-energy level below which the channel is
 *                      treated as no-signal (calibrated for the encoder's 0.5
 *                      peak amplitude); lower it to copy weaker signals
 */
data class CwConfig(
    val charWpm: Int = 20,
    val farnsworthWpm: Int = 20,
    val toneHz: Double = 650.0,
    val sampleRate: Int = 12000,
    val riseTimeMs: Double = 5.0,
    val squelch: Boolean = true,
    val squelchFloor: Double = 0.004,
) {
    init {
        require(charWpm > 0) { "charWpm must be > 0" }
        require(farnsworthWpm in 1..charWpm) { "farnsworthWpm must be in 1..charWpm" }
        require(toneHz > 0.0) { "toneHz must be > 0" }
        require(sampleRate > 0) { "sampleRate must be > 0" }
        require(riseTimeMs >= 0.0) { "riseTimeMs must be >= 0" }
        require(squelchFloor >= 0.0) { "squelchFloor must be >= 0" }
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

    /** Envelope ramp length in samples (clamped so it never exceeds half a dit). */
    val riseSamples: Int
        get() = (sampleRate * riseTimeMs / 1000.0).toInt().coerceIn(0, (ditSamples / 2).toInt().coerceAtLeast(0))
}
