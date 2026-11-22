package radio.ks3ckc.cwaf.cw

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * CW (Morse) keyer / modulator.
 *
 * Turns text into an on/off-keyed audio tone:
 *
 *  1. Text → Morse patterns (via [Morse]); unsupported characters are skipped.
 *  2. Patterns → a list of key-down/key-up [Segment]s using PARIS timing
 *     (dit = `1200/charWpm` ms, dah = 3 dits, 1-dit intra-character gaps,
 *     3-unit inter-character gaps, 7-unit inter-word gaps). Under Farnsworth the
 *     *gaps* use the slower [CwConfig.farnsworthWpm] unit while the dits/dahs
 *     stay at [CwConfig.charWpm].
 *  3. Segments → samples from one running phase accumulator, with each key-down
 *     shaped by a raised-cosine rise/fall ([CwConfig.riseTimeMs]) so hard edges
 *     don't splatter key-clicks across the passband.
 *
 * Keying an audio tone like this through an SSB transmitter produces real CW on
 * the air (the rig up-converts the single sidetone) — the same path fldigi and
 * other sound-card programs use — so the one buffer serves both the on-air TX
 * and the in-app sidetone / trainer playback.
 *
 * @param config    modem parameters
 * @param amplitude peak sample amplitude for the float output (0..1)
 */
class CwEncoder(
    val config: CwConfig,
    private val amplitude: Double = 0.5,
) {
    /** Silence emitted before the first element so a receiver's AGC/decoder settles. */
    private val leadUnits: Double = 3.0

    /** Silence emitted after the last element so a decoder flushes the final character. */
    private val tailUnits: Double = 7.0

    /** One stretch of key-down (tone) or key-up (silence), measured in samples. */
    private data class Segment(val on: Boolean, val samples: Int)

    /** Build the key-down/key-up segment list for [text]. */
    private fun buildSegments(text: String): List<Segment> {
        val dit = config.ditSamples
        val gap = config.gapUnitSamples
        val segs = ArrayList<Segment>()

        fun silence(units: Double) {
            val n = (units * gap).roundToInt()
            if (n > 0) segs.add(Segment(on = false, samples = n))
        }

        segs.add(Segment(on = false, samples = (leadUnits * gap).roundToInt().coerceAtLeast(0)))

        val words = text.trim().uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for ((wi, word) in words.withIndex()) {
            val chars = word.mapNotNull { ch -> Morse.encode(ch) }
            for ((ci, pattern) in chars.withIndex()) {
                for ((ei, element) in pattern.withIndex()) {
                    val len = if (element == '-') 3.0 * dit else dit
                    segs.add(Segment(on = true, samples = len.roundToInt().coerceAtLeast(1)))
                    if (ei != pattern.lastIndex) {
                        // intra-character gap: exactly one element-speed dit
                        segs.add(Segment(on = false, samples = dit.roundToInt().coerceAtLeast(1)))
                    }
                }
                if (ci != chars.lastIndex) silence(3.0) // inter-character gap
            }
            if (wi != words.lastIndex) silence(7.0) // inter-word gap
        }

        silence(tailUnits)
        return segs
    }

    /** Encode [text] to a mono float waveform at [CwConfig.sampleRate]. */
    fun encode(text: String): FloatArray {
        val segs = buildSegments(text)
        val total = segs.sumOf { it.samples }
        val out = FloatArray(total)
        val inc = 2.0 * PI * config.toneHz / config.sampleRate
        val rise = config.riseSamples

        var phase = 0.0
        var written = 0
        for (seg in segs) {
            if (seg.on) {
                for (i in 0 until seg.samples) {
                    out[written + i] = (amplitude * envelope(i, seg.samples, rise) * sin(phase)).toFloat()
                    phase += inc
                    if (phase >= 2.0 * PI) phase -= 2.0 * PI
                }
            } else {
                // Advance phase through the silence too, so successive key-downs
                // stay phase-continuous (no audible discontinuity at key-up edges).
                phase = (phase + inc * seg.samples) % (2.0 * PI)
            }
            written += seg.samples
        }
        return out
    }

    /** Encode [text] to 16-bit PCM (same waveform as [encode], scaled to Short). */
    fun encodeShort(text: String): ShortArray {
        val floats = encode(text)
        val out = ShortArray(floats.size)
        for (i in floats.indices) {
            val v = (floats[i] * Short.MAX_VALUE).roundToInt()
            out[i] = v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /**
     * Raised-cosine key envelope: ramp 0→1 over the first [rise] samples of a
     * key-down, hold at 1, then ramp 1→0 over the last [rise]. Returns 1.0 when
     * [rise] is 0 (hard keying) or the segment is too short to shape.
     */
    private fun envelope(i: Int, len: Int, rise: Int): Double {
        if (rise <= 0 || len < 2 * rise) return 1.0
        return when {
            i < rise -> 0.5 - 0.5 * cos(PI * i / rise)
            i >= len - rise -> 0.5 - 0.5 * cos(PI * (len - 1 - i) / rise)
            else -> 1.0
        }
    }
}
