package radio.ks3ckc.cwaf.cw

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * CW (Morse) demodulator with adaptive tone detection and self-calibrating
 * element/gap timing.
 *
 * ## Tone detection
 * A quadrature (I/Q) product detector tuned to [CwConfig.toneHz], followed by a
 * one-pole low-pass smoother, gives a running estimate of the energy at the
 * keying tone. A slow-decay peak tracker (`agcMax`) makes the keyed/unkeyed
 * decision *relative* to the signal's own level, so it works regardless of
 * absolute volume, and a Schmitt trigger (hysteresis) debounces it. A separate
 * energy EMA gates everything behind a squelch so an idle channel stays silent.
 *
 * ## Timing recovery
 * CW has no clock — meaning is carried entirely by the *durations* of key-down
 * marks (dit vs dah) and key-up gaps (intra-character / inter-character /
 * inter-word). The decoder measures each run in samples and classifies it
 * against an adaptive dit-length estimate ([ditEst]) that tracks the incoming
 * speed:
 *
 *  - a key-down shorter than 2 dits is a **dit**, otherwise a **dah**;
 *  - a key-up ≥ 2 dits ends the **character** (decode + emit);
 *  - a key-up ≥ 5 dits also ends the **word** (emit a space).
 *
 * Characters flush on the trailing gap (not the next key-down), so the final
 * character of a transmission still prints once the carrier drops. State
 * persists across [process] calls, so audio can be streamed in any chunk size.
 *
 * Note: the gap thresholds are calibrated for standard (PARIS) spacing. Heavy
 * Farnsworth spacing — where inter-character gaps are stretched well beyond
 * three dits — can read as word breaks; robust Farnsworth *decode* is a known
 * area for refinement (the encoder's Farnsworth timing is exact regardless).
 *
 * @param config modem parameters
 * @param onChar optional per-character sink; [process] also returns the chunk
 */
class CwDecoder(
    val config: CwConfig,
    private val onChar: ((Char) -> Unit)? = null,
) {
    // --- tone detector -----------------------------------------------------
    private val toneInc = 2.0 * PI * config.toneHz / config.sampleRate
    // LPF corner a few times the keying (dit) rate: fast enough to resolve a
    // dit edge, slow enough to reject the tone's own ripple.
    private val lpFc = ((config.charWpm / 1.2) * 4.0).coerceIn(40.0, 300.0)
    private val lpAlpha = exp(-2.0 * PI * lpFc / config.sampleRate)

    private var angle = 0.0
    private var iAcc = 0.0
    private var qAcc = 0.0

    // --- keyed decision (relative AGC + Schmitt) ---------------------------
    private var agcMax = 0.0
    private var keyed = false

    // --- squelch (energy gate) ---------------------------------------------
    private var energyEma = 0.0
    private var squelchOpen = false

    // --- timing / framing --------------------------------------------------
    private var ditEst = config.ditSamples
    private var runLen = 0
    private val symbol = StringBuilder()
    private var charFlushed = true
    private var spaceEmitted = true
    private var lastEmittedSpace = true

    /** Reset all demodulator state to its power-on condition. */
    fun reset() {
        angle = 0.0; iAcc = 0.0; qAcc = 0.0
        agcMax = 0.0; keyed = false
        energyEma = 0.0; squelchOpen = false
        ditEst = config.ditSamples
        runLen = 0
        symbol.setLength(0)
        charFlushed = true
        spaceEmitted = true
        lastEmittedSpace = true
    }

    /** Feed 16-bit PCM; see [process] (FloatArray). */
    fun process(samples: ShortArray): String {
        val f = FloatArray(samples.size)
        for (i in samples.indices) f[i] = samples[i] / 32768.0f
        return process(f)
    }

    /**
     * Feed a chunk of mono audio. Returns the text decoded from this chunk
     * (possibly empty); each character is also delivered to [onChar].
     */
    fun process(samples: FloatArray): String {
        val sb = StringBuilder()
        for (s in samples) {
            val nowKeyed = detect(s.toDouble())
            if (nowKeyed != keyed) {
                if (nowKeyed) onKeyDown() else onKeyUp()
                keyed = nowKeyed
                runLen = 0
            } else {
                runLen++
                if (!keyed) onGapTick(sb)
            }
        }
        return sb.toString()
    }

    /** Advance the I/Q detector + AGC/Schmitt by one sample; returns the keyed state. */
    private fun detect(x: Double): Boolean {
        val c = cos(angle); val s = sin(angle)
        angle += toneInc; if (angle >= 2.0 * PI) angle -= 2.0 * PI

        // One-pole LPF: y += (1-a)*(x - y).
        iAcc += (1 - lpAlpha) * (x * c - iAcc)
        qAcc += (1 - lpAlpha) * (x * s - qAcc)
        val mag = iAcc * iAcc + qAcc * qAcc

        // Squelch: EMA of tone energy against the floor.
        energyEma += SQUELCH_EMA_ALPHA * (mag - energyEma)
        squelchOpen = !config.squelch || energyEma > config.squelchFloor

        // Relative AGC: fast attack to the peak, slow decay, so thresholds track
        // the signal's own level rather than an absolute volume.
        if (mag > agcMax) agcMax = mag else agcMax *= AGC_DECAY

        if (!squelchOpen || agcMax < 1e-9) return false
        return if (keyed) mag > AGC_OFF * agcMax else mag > AGC_ON * agcMax
    }

    /** Rising edge: the preceding key-up run just ended. */
    private fun onKeyDown() {
        // Nothing to classify here — gaps are handled continuously in onGapTick
        // so the last character still flushes on trailing silence.
    }

    /** Falling edge: classify the key-down run just ended as a dit or a dah. */
    private fun onKeyUp() {
        val mark = runLen.toDouble()
        val isDah = mark >= 2.0 * ditEst
        symbol.append(if (isDah) '-' else '.')
        // Adapt the dit estimate toward the observed element length.
        val observedDit = if (isDah) mark / 3.0 else mark
        ditEst += DIT_ADAPT * (observedDit - ditEst)
        ditEst = ditEst.coerceIn(config.ditSamples * 0.2, config.ditSamples * 5.0)
        charFlushed = false
        spaceEmitted = false
    }

    /** While keyed-up: emit the character (then the word space) as the gap grows. */
    private fun onGapTick(sb: StringBuilder) {
        if (!charFlushed && symbol.isNotEmpty() && runLen >= CHAR_GAP * ditEst) {
            val ch = Morse.decode(symbol.toString())
            symbol.setLength(0)
            charFlushed = true
            if (ch != null) {
                sb.append(ch)
                onChar?.invoke(ch)
                lastEmittedSpace = false
            }
        }
        if (!spaceEmitted && charFlushed && runLen >= WORD_GAP * ditEst) {
            spaceEmitted = true
            if (!lastEmittedSpace) {
                sb.append(' ')
                onChar?.invoke(' ')
                lastEmittedSpace = true
            }
        }
    }

    private companion object {
        /** EMA smoothing for the squelch energy estimate. */
        const val SQUELCH_EMA_ALPHA = 0.02

        /** Per-sample decay of the AGC peak tracker (holds across a word gap). */
        const val AGC_DECAY = 0.99993

        /** Schmitt thresholds as a fraction of the tracked peak (on > off → hysteresis). */
        const val AGC_ON = 0.55
        const val AGC_OFF = 0.35

        /** EMA rate at which [CwDecoder.ditEst] tracks the incoming speed. */
        const val DIT_ADAPT = 0.15

        /** Key-up ≥ this many dits ends the character; ≥ [WORD_GAP] also ends the word. */
        const val CHAR_GAP = 2.0
        const val WORD_GAP = 5.0
    }
}
