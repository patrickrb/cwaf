package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import radio.ks3ckc.cwaf.cw.CwCopy
import radio.ks3ckc.cwaf.cw.CwSquelchMode

// The waterfall keeps its own colours in both themes. It is a picture of
// signal strength — black for nothing, through blue and cyan to white — and
// that reads the same way on a light screen; drawn in theme colours, the
// strongest signals came out white on a white card.

/** Behind the waterfall: no signal. */
internal val WaterfallBackground = Color(0xFF05070C)

/** The frequency labels along the waterfall's bottom edge. */
internal val WaterfallLabel = Color(0xFF8A94A6)

/**
 * The tune marker. Amber, because nothing in the waterfall's own blue-to-white
 * ramp is: the marker used to be drawn in the same colour as the signals it sat
 * on, and could not be seen.
 */
internal val TuneMarkerColor = Color(0xFFFFB454)

private val WATERFALL_RAMP = listOf(
    0f to WaterfallBackground,
    0.3f to Color(0xFF1B4E8A),
    0.65f to Color(0xFF5CD6E8),
    1f to Color.White,
)

/** Bins dimmer than this are left as background rather than drawn. */
internal const val WATERFALL_MIN_LEVEL = 0.02f

/** The colour of a bin at [level], 0 (the noise floor) to 1 (full brightness). */
internal fun waterfallColor(level: Float): Color {
    val v = level.coerceIn(0f, 1f)
    for (i in 1 until WATERFALL_RAMP.size) {
        val (lowAt, low) = WATERFALL_RAMP[i - 1]
        val (highAt, high) = WATERFALL_RAMP[i]
        if (v <= highAt) return lerp(low, high, (v - lowAt) / (highAt - lowAt))
    }
    return WATERFALL_RAMP.last().second
}

/**
 * Where the tune marker goes on a waterfall [widthPx] wide:
 * [passbandLeft]..[passbandRight] is the window the decoder looks for a station
 * in, and [centerX] where it is listening inside it.
 */
internal data class TuneMarker(val centerX: Float, val passbandLeft: Float, val passbandRight: Float)

/**
 * The marker for a tone of [toneHz] with a window [halfWidthHz] either side, on
 * a waterfall spanning 0..[spanHz]. The pointer sits on [listeningHz]: the
 * station the decoder has found in the window, or the tone itself when it has
 * none. Everything is held inside the waterfall, so a tone near an edge still
 * gets a marker, and the pointer never leaves its window.
 */
internal fun tuneMarker(
    toneHz: Double,
    halfWidthHz: Double,
    spanHz: Double,
    widthPx: Float,
    listeningHz: Double = toneHz,
): TuneMarker {
    fun x(hz: Double): Float = ((hz / spanHz).coerceIn(0.0, 1.0) * widthPx).toFloat()
    val left = x(toneHz - halfWidthHz)
    val right = x(toneHz + halfWidthHz)
    return TuneMarker(x(listeningHz).coerceIn(left, right), left, right)
}

/**
 * What the waterfall says about the station being copied — where it is and how
 * fast it is sending — or null when the decoder is not following one.
 */
internal fun copyLabel(copy: CwCopy?): String? = when {
    copy == null -> null
    copy.wpm == null -> "${copy.toneHz} Hz"
    else -> "${copy.toneHz} Hz · ${copy.wpm} WPM"
}

/** What the Operate header's receive chip says. */
internal enum class RxChip(val label: String) {
    /** Not listening. */
    IDLE("IDLE"),

    /** Listening, and the decoder is printing what it hears. */
    RX("RX"),

    /** Listening, with the squelch holding the decoder shut: nothing stands clear of the noise. */
    SQUELCHED("SQL"),
}

/** The receive chip for the engine's state. With the squelch off the decoder is never held shut. */
internal fun rxChip(listening: Boolean, squelchOpen: Boolean, squelchMode: CwSquelchMode): RxChip = when {
    !listening -> RxChip.IDLE
    squelchOpen || squelchMode == CwSquelchMode.OFF -> RxChip.RX
    else -> RxChip.SQUELCHED
}
