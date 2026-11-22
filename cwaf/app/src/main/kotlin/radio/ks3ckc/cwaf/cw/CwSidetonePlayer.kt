package radio.ks3ckc.cwaf.cw

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * Plays a CW waveform locally as a *sidetone* — straight out the device speaker,
 * never keying the rig. Used by the trainer and by local "hear it" affordances,
 * where the operator wants to listen to code without transmitting.
 *
 * Deliberately separate from the on-air TX path ([CwEngine.transmit], which
 * delegates to the shared keyed-audio transmitter with PTT): practice must not
 * put a signal on the air. Single-flight — a new [play] cancels the previous
 * one. All playback runs on a short-lived worker thread.
 */
class CwSidetonePlayer {

    @Volatile private var track: AudioTrack? = null
    @Volatile private var cancelled = false

    /** True while a sidetone is sounding. */
    val playing: Boolean get() = track != null

    /**
     * Play [pcm] (mono float, -1..1) at [sampleRate]. Returns immediately;
     * playback happens on a worker. Cancels any sidetone already sounding.
     */
    fun play(pcm: FloatArray, sampleRate: Int) {
        if (pcm.isEmpty() || sampleRate <= 0) return
        stop()
        cancelled = false
        Thread({ run(pcm, sampleRate) }, "CwSidetone").start()
    }

    /** Stop the current sidetone, if any. */
    fun stop() {
        cancelled = true
        val t = track
        if (t != null) {
            try {
                if (t.state != AudioTrack.STATE_UNINITIALIZED &&
                    t.playState != AudioTrack.PLAYSTATE_STOPPED
                ) {
                    t.pause(); t.flush()
                }
            } catch (ignored: IllegalStateException) {
                // Worker already released the track between our read and here.
            }
        }
    }

    private fun run(pcm: FloatArray, sampleRate: Int) {
        var t: AudioTrack? = null
        try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
            val fmt = AudioFormat.Builder()
                .setSampleRate(sampleRate)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT,
            )
            val bufBytes = maxOf(minBuf, (sampleRate / 5) * 4) // ~200ms, 4 bytes/float
            t = AudioTrack(attrs, fmt, bufBytes, AudioTrack.MODE_STREAM, 0)
            track = t
            t.play()

            val chunk = maxOf(1, sampleRate / 20) // ~50ms
            var off = 0
            while (off < pcm.size && !cancelled) {
                val len = minOf(chunk, pcm.size - off)
                val r = t.write(pcm, off, len, AudioTrack.WRITE_BLOCKING)
                if (r < 0) break
                off += len
            }
        } catch (ignored: Exception) {
            // Best-effort playback; a failed sidetone must never crash the app.
        } finally {
            val done = t
            track = null
            if (done != null) {
                try {
                    done.stop()
                } catch (ignored: IllegalStateException) {
                }
                done.release()
            }
        }
    }
}
