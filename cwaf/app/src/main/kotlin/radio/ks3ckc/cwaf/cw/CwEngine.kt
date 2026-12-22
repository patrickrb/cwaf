package radio.ks3ckc.cwaf.cw

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.k1af.ft8af.GeneralVariables
import com.k1af.ft8af.ft8transmit.FT8TransmitSignal
import com.k1af.ft8af.wave.HamRecorder

/**
 * Runtime glue between the reused FT8AF audio capture ([HamRecorder]) and the
 * pure-Kotlin CW modem ([CwDecoder] / [CwEncoder]).
 *
 * It registers a *looping* voice-data monitor on the recorder (the same funnel
 * FT8 decode uses, but continuous), feeds each audio chunk to the decoder,
 * appends decoded characters to [rxText], and computes a waterfall column via
 * [SimpleFft]. All observable fields are Compose snapshot state so the Operate
 * screen recomposes as text and spectra arrive.
 *
 * Mirrors the shape of the former RTTY engine so the shared UI chrome (waterfall,
 * RX pane, TX buffer, logging) plugs in unchanged.
 *
 * State updates happen on the recorder's callback thread; Compose snapshot state
 * is safe to write off the main thread.
 */
class CwEngine(
    private val hamRecorder: HamRecorder?,
    private val transmitSignal: FT8TransmitSignal? = null,
) {

    // Stable fallback so [transmittingLive] is non-null (and safe to observe
    // unconditionally in Compose) even when no TX backend is wired — e.g. tests
    // or previews that construct the engine without a transmitSignal.
    private val noTxState = MutableLiveData(false)

    /** Live TX state (true while an over is on the air), for the UI to observe. */
    val transmittingLive: LiveData<Boolean>
        get() = transmitSignal?.mutableIsKeyedAudioTransmitting ?: noTxState

    var config by mutableStateOf(CwConfig())
        private set

    /** Rolling decoded text (capped at [MAX_RX] chars). */
    var rxText by mutableStateOf("")
        private set

    /**
     * Latest waterfall row, DC..[DISPLAY_MAX_HZ]: one 0..1 brightness per bin,
     * 0 at the band's noise floor (see [WaterfallScaler]).
     */
    var spectrum by mutableStateOf(FloatArray(0))
        private set

    /** Whether the decoder's squelch is open, i.e. it is treating the channel as carrying a signal. */
    var squelchOpen by mutableStateOf(false)
        private set

    /** The level in the decoder's passband in dB relative to a full-scale tone; see [CwDecoder.levelDb]. */
    var levelDb by mutableStateOf(CwDecoder.MIN_LEVEL_DB)
        private set

    /** The noise floor the squelch is tracking, on the same scale as [levelDb]. */
    var noiseFloorDb by mutableStateOf(CwDecoder.MIN_LEVEL_DB)
        private set

    /**
     * The station the decoder is following, or null when it has none and is
     * simply listening on the configured tone. See [CwCopy].
     */
    var copy by mutableStateOf<CwCopy?>(null)
        private set

    var listening by mutableStateOf(false)
        private set

    private var decoder = CwDecoder(config)
    private var monitor: HamRecorder.VoiceDataMonitor? = null
    private val fft = SimpleFft(FFT_SIZE)
    private val waterfall = WaterfallScaler()

    // The decoder and fft carry mutable per-sample state and reuse internal
    // buffers, so every path that touches them — the audio callback, the config
    // swap, and the loopback self-test — must be mutually exclusive.
    private val audioLock = Any()

    private val rxBuffer = StringBuilder()

    /** Begin continuous RX: tap the recorder and decode every chunk. Idempotent. */
    fun start() {
        if (listening) return
        val hr = hamRecorder ?: return
        decoder = CwDecoder(config)
        copy = null
        monitor = hr.getVoiceData(CHUNK_MS, false) { data -> onAudio(data) }
        listening = true
    }

    /** Stop continuous RX and unregister the monitor. Idempotent. */
    fun stop() {
        val m = monitor
        if (m != null) hamRecorder?.deleteVoiceDataMonitor(m)
        monitor = null
        listening = false
    }

    private fun onAudio(data: FloatArray) {
        // The recorder reuses one buffer across looping callbacks and zeroes its
        // counter after we return, so copy before we do any work on another thread.
        val chunk = data.copyOf()
        synchronized(audioLock) {
            val decoded = decoder.process(chunk)
            if (decoded.isNotEmpty()) appendRx(decoded)
            squelchOpen = decoder.squelchOpen
            levelDb = decoder.levelDb
            noiseFloorDb = decoder.noiseFloorDb
            copy = cwCopy(decoder.toneLocked, decoder.toneHz, decoder.speedWpm)
            spectrum = waterfall.scale(fft.powerDb(chunk, config.sampleRate, DISPLAY_MAX_HZ))
        }
    }

    /** Append decoded text, trimming the front in place. Callers hold [audioLock]. */
    private fun appendRx(s: String) {
        rxBuffer.append(s)
        val over = rxBuffer.length - MAX_RX
        if (over > 0) rxBuffer.delete(0, over)
        rxText = rxBuffer.toString()
    }

    fun clearRx() {
        synchronized(audioLock) {
            rxBuffer.setLength(0)
            rxText = ""
        }
    }

    /**
     * Key [text] as CW and transmit it over the air (key → send → unkey),
     * delegating keying + audio routing to the shared [FT8TransmitSignal].
     * Returns false when there is no TX backend, nothing to send, or the backend
     * blocks the audio route.
     *
     * The waveform is generated at [GeneralVariables.audioSampleRate] (not the
     * RX rate) so the AudioTrack plays the tone at the correct pitch.
     */
    fun transmit(text: String): Boolean {
        val tx = transmitSignal ?: return false
        val msg = cwTxMessage(text)
        if (msg.isEmpty()) return false
        val rate = cwTxSampleRate(GeneralVariables.audioSampleRate, config.sampleRate)
        val pcm = CwEncoder(config.copy(sampleRate = rate)).encode(msg)
        return tx.transmitKeyedAudio(pcm, rate)
    }

    /** Abort an in-progress transmission (STOP). No-op if not transmitting. */
    fun stopTx() {
        transmitSignal?.stopKeyedAudioTx()
    }

    /** Swap keyer/decoder parameters (WPM/tone); rebuilds the decoder and re-taps if live. */
    fun applyConfig(newConfig: CwConfig) {
        synchronized(audioLock) {
            config = newConfig
            if (listening) {
                stop()
                start()
            } else {
                decoder = CwDecoder(newConfig)
                copy = null
            }
        }
    }

    /**
     * Developer self-test that proves the modem end-to-end without a rig: key
     * [text] to a tone with the current config and run it straight back through
     * a decoder, so the decoded result lands in [rxText] exactly as an off-air
     * signal would. Wired to a dev affordance on the Operate screen, which
     * signs the text with the operator's own callsign when one is set; the
     * default carries no callsign at all.
     *
     * The decoder is one built for the test, with the live one's settings, not
     * the live one itself. The test tone is clean synthetic audio with digital
     * silence between elements; fed to the live decoder it would teach that
     * decoder's squelch a noise floor far below the band's, and leave it open
     * on plain noise for seconds afterwards. For the same reason the test's
     * waterfall row does not move the waterfall's noise floor.
     */
    fun injectLoopbackTest(text: String = LOOPBACK_TEST_TEXT) {
        val samples = CwEncoder(config).encode(cwTxMessage(text))
        synchronized(audioLock) {
            // The decoder runs a little behind its input, and the test signal
            // ends with barely a word gap: finish() brings out the last character.
            val test = CwDecoder(config)
            val out = test.process(samples) + test.finish()
            if (out.isNotEmpty()) appendRx(out)
            spectrum = waterfall.scale(fft.powerDb(samples, config.sampleRate, DISPLAY_MAX_HZ), track = false)
        }
    }

    companion object {
        /** Audio accumulated per looping callback (ms). Short enough for a lively waterfall. */
        const val CHUNK_MS = 120
        const val MAX_RX = 4000
        const val FFT_SIZE = 1024
        const val DISPLAY_MAX_HZ = 3000.0

        /** Default loopback self-test text: the traditional CW test signal, no callsign. */
        const val LOOPBACK_TEST_TEXT = "VVV VVV TEST"
    }
}

/**
 * A station the decoder has found and is following.
 *
 * @param toneHz where it is, to the nearest hertz: within
 *               [CwConfig.CAPTURE_RANGE_HZ] of the configured tone
 * @param wpm    its speed, or null until enough of it has been heard to tell
 */
data class CwCopy(val toneHz: Int, val wpm: Int?)

/** The decoder's tracking state as the UI shows it: null unless it is [locked] on a station. Pure — unit-tested. */
internal fun cwCopy(locked: Boolean, toneHz: Double, speedWpm: Double?): CwCopy? =
    if (locked) CwCopy(Math.round(toneHz).toInt(), speedWpm?.let { Math.round(it).toInt() }) else null

/**
 * Normalise outgoing operator text for keying: trim and collapse internal runs of
 * whitespace to single spaces (CW word gaps), so a sloppy buffer doesn't key
 * absurdly long inter-word silences. Pure — unit-tested.
 */
internal fun cwTxMessage(text: String): String =
    text.trim().replace(Regex("\\s+"), " ")

/**
 * Resolve the sample rate to key a transmission at: prefer the sound-card rate
 * ([GeneralVariables.audioSampleRate]), but fall back to the modem's own
 * [fallback] rate if the reported audio rate is implausibly low (misconfig), so
 * we never build an AudioTrack at, say, 0 Hz. Pure — unit-tested.
 */
internal fun cwTxSampleRate(audioRate: Int, fallback: Int): Int =
    if (audioRate >= 8000) audioRate else fallback
