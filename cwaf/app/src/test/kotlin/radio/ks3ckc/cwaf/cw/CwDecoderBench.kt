package radio.ks3ckc.cwaf.cw

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random

/**
 * A bench for working on the decoder, not a test: it asserts nothing. It runs
 * the decoder over some forty channel conditions from [CwChannelSim] — noise,
 * speeds, fists, offsets, fading, neighbours, receiver AGC — and writes each
 * one's character error rate, and the worst copy, to `app/build/cw-bench.txt`.
 * Change the decoder, run it, and compare the table with the one before.
 *
 * It takes a minute or two, so it only runs when asked:
 *
 * ```
 * CW_BENCH=1 ./gradlew testDebugUnitTest --tests "*CwDecoderBench"
 * ```
 *
 * The conditions the decoder must keep handling are pinned by [CwOffAirTest].
 */
class CwDecoderBench {

    private val rate = 12000
    private val tone = 700.0
    private val noiseRms = 0.05
    private val texts = listOf(
        "CQ CQ CQ DE K1ABC K1ABC K1ABC PSE K",
        "W9XYZ DE K1ABC GM OM TNX FER CALL UR RST 579 579 NAME BOB BOB QTH BOSTON HW CPY? BK",
        "R R TNX BOB UR 599 5NN IN CHICAGO RIG TX500 PWR 10W ANT DIPOLE WX SUNNY 22C 73 ES GL SK",
    )

    private class Case(
        val name: String,
        val snrDb: Double? = 20.0,
        val fist: Fist = Fist(20.0),
        val offsetHz: Double = 0.0,
        val configWpm: Int = 20,
        val qsbDb: Double = 0.0,
        val qsbPeriod: Double = 4.0,
        val qrmOffsetHz: Double? = null,
        val qrmRelDb: Double = 0.0,
        val agc: Boolean = false,
        val squelch: CwSquelchMode = CwSquelchMode.AUTO,
        val driftHz: Double = 0.0,
    )

    private fun run(case: Case, seeds: Int = 4): Triple<Double, Double, String> {
        var total = 0.0
        var worst = 0.0
        var sample = ""
        var n = 0
        for (seed in 0 until seeds) {
            for ((ti, text) in texts.withIndex()) {
                val random = Random(1000L * seed + ti)
                val amplitude = if (case.snrDb == null) 0.3 else CwChannelSim.amplitudeForSnr(case.snrDb, noiseRms, rate)
                var signal = CwChannelSim.tone(
                    CwChannelSim.keying(text, case.fist, rate, random),
                    tone + case.offsetHz, amplitude, rate, driftHzPerSecond = case.driftHz,
                )
                if (case.qsbDb > 0.0) signal = CwChannelSim.fade(signal, case.qsbDb, case.qsbPeriod, rate, phase = 0.13 * seed)
                var audio = signal
                if (case.qrmOffsetHz != null) {
                    val other = CwChannelSim.tone(
                        CwChannelSim.keying("TEST DE N0CALL N0CALL 5NN 14 TU QRZ? UP 1 NW QRV 5NN TU", Fist(27.0), rate, random),
                        tone + case.qrmOffsetHz, amplitude * Math.pow(10.0, case.qrmRelDb / 20.0), rate,
                    )
                    audio = CwChannelSim.mix(audio, other.copyOf(minOf(other.size, audio.size)))
                }
                if (case.snrDb != null) audio = CwChannelSim.mix(audio, CwChannelSim.noise(audio.size, noiseRms, random))
                // Two seconds of band noise first: a decoder never starts on a signal.
                if (case.snrDb != null) audio = CwChannelSim.mix(CwChannelSim.noise(2 * rate, noiseRms, random), audio, 2 * rate)
                if (case.agc) audio = CwChannelSim.receiverAgc(audio, rate)
                val config = CwConfig(
                    charWpm = case.configWpm, farnsworthWpm = case.configWpm, toneHz = tone,
                    sampleRate = rate, squelchMode = case.squelch,
                )
                val got = CwChannelSim.decode(CwDecoder(config), audio)
                val rateOfErrors = CwChannelSim.errorRate(text, got)
                total += rateOfErrors
                n++
                if (rateOfErrors >= worst) { worst = rateOfErrors; sample = got.trim() }
            }
        }
        return Triple(total / n, worst, sample)
    }

    @Test
    fun bench() {
        assumeTrue("set CW_BENCH=1 to run the decoder bench", System.getenv("CW_BENCH") != null)
        val cases = ArrayList<Case>()
        cases += Case("clean, no noise", snrDb = null)
        for (snr in listOf(20.0, 10.0, 5.0, 0.0, -5.0, -10.0)) cases += Case("snr ${snr.toInt()} dB", snrDb = snr)
        for (wpm in listOf(10.0, 13.0, 16.0, 25.0, 30.0, 35.0)) cases += Case("sender ${wpm.toInt()} wpm (cfg 20)", fist = Fist(wpm))
        cases += Case("sender 30 wpm (cfg 12)", fist = Fist(30.0), configWpm = 12)
        cases += Case("sender 12 wpm (cfg 30)", fist = Fist(12.0), configWpm = 30)
        cases += Case("sender 45 wpm (cfg 20)", fist = Fist(45.0))
        cases += Case("sender 8 wpm (cfg 25) snr 0", fist = Fist(8.0), configWpm = 25, snrDb = 0.0)
        cases += Case("farnsworth 20/10 (gaps 6/14)", fist = Fist(20.0, charGapDits = 6.0, wordGapDits = 14.0))
        cases += Case("farnsworth 18/6 (gaps 9/21) jit", fist = Fist(18.0, charGapDits = 9.0, wordGapDits = 21.0, elementJitter = 0.08, gapJitter = 0.1))
        for (off in listOf(20.0, 40.0, 60.0, 100.0, -100.0, 150.0)) cases += Case("offset ${off.toInt()} Hz", offsetHz = off)
        for (off in listOf(40.0, 100.0)) cases += Case("offset ${off.toInt()} Hz snr 5", offsetHz = off, snrDb = 5.0)
        cases += Case("fist jitter 0.10", fist = Fist(20.0, elementJitter = 0.10, gapJitter = 0.10))
        cases += Case("fist jitter 0.20", fist = Fist(20.0, elementJitter = 0.20, gapJitter = 0.20))
        cases += Case("fist light dah 2.5", fist = Fist(20.0, dahDits = 2.5, elementJitter = 0.08, gapJitter = 0.1))
        cases += Case("fist heavy dah 3.8", fist = Fist(20.0, dahDits = 3.8, elementJitter = 0.08, gapJitter = 0.1))
        cases += Case("fist wide gaps 4.5/10", fist = Fist(20.0, charGapDits = 4.5, wordGapDits = 10.0, elementJitter = 0.08, gapJitter = 0.15))
        cases += Case("qsb 10 dB / 4 s", qsbDb = 10.0)
        cases += Case("qsb 20 dB / 4 s", qsbDb = 20.0)
        cases += Case("qsb 20 dB / 1.5 s", qsbDb = 20.0, qsbPeriod = 1.5)
        cases += Case("qsb 15 dB snr 10", qsbDb = 15.0, snrDb = 10.0)
        cases += Case("qrm +250 Hz equal", qrmOffsetHz = 250.0)
        cases += Case("qrm +250 Hz 10 dB stronger", qrmOffsetHz = 250.0, qrmRelDb = 10.0)
        cases += Case("qrm -150 Hz equal", qrmOffsetHz = -150.0)
        cases += Case("rig agc snr 20", agc = true)
        cases += Case("rig agc snr 5", agc = true, snrDb = 5.0)
        cases += Case("drift 1 Hz/s", driftHz = 1.0)
        cases += Case("drift 3 Hz/s (leaves the window)", driftHz = 3.0)
        cases += Case(
            "typical: 24wpm jit .1 off 35 snr 10 qsb 10",
            fist = Fist(24.0, elementJitter = 0.10, gapJitter = 0.12), offsetHz = 35.0, snrDb = 10.0, qsbDb = 10.0, agc = true,
        )
        cases += Case(
            "hard: 17wpm jit .15 off -60 snr 3 qsb 12",
            fist = Fist(17.0, dahDits = 3.4, elementJitter = 0.15, gapJitter = 0.2), offsetHz = -60.0, snrDb = 3.0, qsbDb = 12.0, agc = true,
        )
        cases += Case("squelch off snr 5", snrDb = 5.0, squelch = CwSquelchMode.OFF)
        cases += Case("squelch off snr 0", snrDb = 0.0, squelch = CwSquelchMode.OFF)

        val out = StringBuilder()
        out.append(String.format("%-44s %7s %7s  %s%n", "case", "mean", "worst", "worst copy"))
        for (case in cases) {
            val (mean, worst, sample) = run(case)
            out.append(String.format("%-44s %6.1f%% %6.1f%%  %s%n", case.name, 100 * mean, 100 * worst, sample.take(70)))
        }
        // Noise alone: what the level and the floor read, and whether anything prints.
        for (wpm in listOf(5, 20, 40)) {
            val config = CwConfig(charWpm = wpm, farnsworthWpm = wpm, toneHz = tone, sampleRate = rate)
            val decoder = CwDecoder(config)
            val audio = CwChannelSim.noise(120 * rate, noiseRms, Random(77L + wpm))
            var printed = ""
            var open = 0
            var locked = 0
            var chunks = 0
            var sumLevel = 0.0
            var sumFloor = 0.0
            var maxOver = -99.0
            var at = 0
            while (at < audio.size) {
                val end = minOf(at + 1440, audio.size)
                printed += decoder.process(audio.copyOfRange(at, end))
                at = end
                if (at < 2 * rate) continue
                chunks++
                if (decoder.squelchOpen) open++
                if (decoder.toneLocked) locked++
                sumLevel += decoder.levelDb
                sumFloor += decoder.noiseFloorDb
                maxOver = maxOf(maxOver, decoder.levelDb - decoder.noiseFloorDb)
            }
            out.append(
                String.format(
                    "noise only %2d wpm: printed '%s' open %.1f%% locked %.1f%% peak level %.1f floor %.1f max over %.1f%n",
                    wpm, printed, 100.0 * open / chunks, 100.0 * locked / chunks, sumLevel / chunks, sumFloor / chunks, maxOver,
                ),
            )
        }
        File("build").mkdirs()
        File("build/cw-bench.txt").writeText(out.toString())
    }
}
