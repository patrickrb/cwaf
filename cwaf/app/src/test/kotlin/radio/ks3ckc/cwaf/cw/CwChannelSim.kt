package radio.ks3ckc.cwaf.cw

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How one operator sends: the speed, and the ways a hand on a key departs from
 * the textbook. Durations are in dits of [wpm].
 *
 * @param wpm           element speed
 * @param dahDits       length of a dah (3 by the book; 2.5 "light" to 4 "heavy")
 * @param elementJitter spread of each mark and each gap inside a character, as the
 *                      standard deviation of the natural log of its length
 *                      (0.1 is a steady fist, 0.2 a rough one)
 * @param charGapDits   gap between characters (3 by the book)
 * @param wordGapDits   gap between words (7 by the book)
 * @param gapJitter     spread of the character and word gaps, same measure
 */
internal data class Fist(
    val wpm: Double,
    val dahDits: Double = 3.0,
    val elementJitter: Double = 0.0,
    val charGapDits: Double = 3.0,
    val wordGapDits: Double = 7.0,
    val gapJitter: Double = 0.0,
)

/** One stretch of key-down or key-up. */
internal data class KeySegment(val on: Boolean, val samples: Int)

/**
 * A simulated CW channel for decoder tests: a keyed tone as a person sends it,
 * and what a receiver and a band do to it before it reaches the decoder. Pure
 * arithmetic on float buffers; every random choice comes from a seeded
 * [Random], so a test's audio is the same on every run.
 */
internal object CwChannelSim {

    /** [text] keyed by [fist], with [leadDits] of silence before and [tailDits] after. */
    fun keying(
        text: String,
        fist: Fist,
        sampleRate: Int,
        random: Random,
        leadDits: Double = 12.0,
        tailDits: Double = 24.0,
    ): List<KeySegment> {
        val dit = sampleRate * 1.2 / fist.wpm
        fun length(dits: Double, sigma: Double): Int {
            val factor = if (sigma > 0.0) exp(random.nextGaussian() * sigma) else 1.0
            return (dits * dit * factor).roundToInt().coerceAtLeast(1)
        }
        val out = ArrayList<KeySegment>()
        out.add(KeySegment(false, (leadDits * dit).roundToInt()))
        val words = text.trim().uppercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        for ((wi, word) in words.withIndex()) {
            val patterns = word.mapNotNull { Morse.encode(it) }
            for ((ci, pattern) in patterns.withIndex()) {
                for ((ei, element) in pattern.withIndex()) {
                    out.add(KeySegment(true, length(if (element == '-') fist.dahDits else 1.0, fist.elementJitter)))
                    if (ei != pattern.lastIndex) out.add(KeySegment(false, length(1.0, fist.elementJitter)))
                }
                if (ci != patterns.lastIndex) out.add(KeySegment(false, length(fist.charGapDits, fist.gapJitter)))
            }
            if (wi != words.lastIndex) out.add(KeySegment(false, length(fist.wordGapDits, fist.gapJitter)))
        }
        out.add(KeySegment(false, (tailDits * dit).roundToInt()))
        return out
    }

    /**
     * [segments] as audio: a tone of [toneHz] and peak [amplitude], each key-down
     * shaped by a raised-cosine edge of [riseMs]. [driftHzPerSecond] slides the
     * tone, as a warming transmitter does.
     */
    fun tone(
        segments: List<KeySegment>,
        toneHz: Double,
        amplitude: Double,
        sampleRate: Int,
        riseMs: Double = 5.0,
        driftHzPerSecond: Double = 0.0,
    ): FloatArray {
        val out = FloatArray(segments.sumOf { it.samples })
        val rise = (sampleRate * riseMs / 1000.0).toInt()
        var phase = 0.0
        var at = 0
        for (segment in segments) {
            for (i in 0 until segment.samples) {
                val n = at + i
                val hz = toneHz + driftHzPerSecond * n / sampleRate
                if (segment.on) {
                    val edge = min(i, segment.samples - 1 - i)
                    val shape = if (rise > 0 && edge < rise && segment.samples >= 2 * rise) {
                        0.5 - 0.5 * cos(PI * edge / rise)
                    } else {
                        1.0
                    }
                    out[n] = (amplitude * shape * sin(phase)).toFloat()
                }
                phase += 2.0 * PI * hz / sampleRate
                if (phase >= 2.0 * PI) phase -= 2.0 * PI
            }
            at += segment.samples
        }
        return out
    }

    /** White Gaussian noise of RMS amplitude [rms], as an SSB receiver's audio carries it. */
    fun noise(samples: Int, rms: Double, random: Random): FloatArray =
        FloatArray(samples) { (random.nextGaussian() * rms).toFloat() }

    /**
     * The peak amplitude a tone needs for a signal-to-noise ratio of [snrDb] in a
     * 2.5 kHz bandwidth, the convention weak-signal modes quote, over white noise
     * of RMS [noiseRms] spread across the whole sampled band. In the roughly
     * 100 Hz a CW filter passes, the same signal stands 14 dB higher.
     */
    fun amplitudeForSnr(snrDb: Double, noiseRms: Double, sampleRate: Int): Double {
        val noiseIn2500 = noiseRms * noiseRms * 2500.0 / (sampleRate / 2.0)
        return sqrt(2.0 * noiseIn2500 * 10.0.pow(snrDb / 10.0))
    }

    /** [a] with [b] added from sample [offset] on; the result is long enough for both. */
    fun mix(a: FloatArray, b: FloatArray, offset: Int = 0): FloatArray {
        val out = a.copyOf(max(a.size, offset + b.size))
        for (i in b.indices) out[offset + i] += b[i]
        return out
    }

    /**
     * Slow fading (QSB): the level swings between full and [depthDb] down, once
     * every [periodSeconds], starting [phase] of the way through a swing.
     */
    fun fade(x: FloatArray, depthDb: Double, periodSeconds: Double, sampleRate: Int, phase: Double = 0.0): FloatArray =
        FloatArray(x.size) { i ->
            val swing = 0.5 - 0.5 * cos(2.0 * PI * (i / (sampleRate * periodSeconds) + phase))
            (x[i] * 10.0.pow(-depthDb * swing / 20.0)).toFloat()
        }

    /**
     * A receiver's AGC: it follows the audio's level, quickly up and slowly down,
     * and scales the audio toward [target]. Between a strong station's elements
     * the gain creeps back up, so the noise in the gaps is louder than the noise
     * with nobody there.
     */
    fun receiverAgc(
        x: FloatArray,
        sampleRate: Int,
        attackMs: Double = 3.0,
        decayMs: Double = 500.0,
        target: Double = 0.2,
        maxGain: Double = 50.0,
    ): FloatArray {
        val attack = 1.0 - exp(-1.0 / (sampleRate * attackMs / 1000.0))
        val decay = 1.0 - exp(-1.0 / (sampleRate * decayMs / 1000.0))
        var level = 0.0
        return FloatArray(x.size) { i ->
            val magnitude = abs(x[i].toDouble())
            level += (if (magnitude > level) attack else decay) * (magnitude - level)
            (x[i] * min(maxGain, target / max(level, 1e-9))).toFloat()
        }
    }

    /** Feeds [audio] to [decoder] in recorder-sized chunks, as the engine does. */
    fun decode(decoder: CwDecoder, audio: FloatArray, chunk: Int = 1440): String {
        val out = StringBuilder()
        var at = 0
        while (at < audio.size) {
            val end = min(at + chunk, audio.size)
            out.append(decoder.process(audio.copyOfRange(at, end)))
            at = end
        }
        return out.toString()
    }

    /**
     * Character error rate of [actual] against [expected]: the fewest single
     * character insertions, deletions and substitutions that turn one into the
     * other, over the length of [expected]. Case and runs of spaces are ignored.
     * 0.0 is perfect copy; it can exceed 1.0 when a decoder prints a lot of junk.
     */
    fun errorRate(expected: String, actual: String): Double {
        val want = normalise(expected)
        val got = normalise(actual)
        if (want.isEmpty()) return if (got.isEmpty()) 0.0 else 1.0
        var previous = IntArray(got.length + 1) { it }
        for (i in 1..want.length) {
            val current = IntArray(got.length + 1)
            current[0] = i
            for (j in 1..got.length) {
                val substitute = previous[j - 1] + if (want[i - 1] == got[j - 1]) 0 else 1
                current[j] = min(substitute, min(previous[j] + 1, current[j - 1] + 1))
            }
            previous = current
        }
        return previous[got.length].toDouble() / want.length
    }

    private fun normalise(text: String): String = text.trim().uppercase().replace(Regex("\\s+"), " ")
}
