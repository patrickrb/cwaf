package radio.ks3ckc.cwaf.ui.cw

import radio.ks3ckc.cwaf.cw.Morse

/*
 * The rules behind Operate's keyer field: what may be typed into it, when it
 * can be emptied, and what the keyboard's Send key does. The field itself is
 * KeyerRow, in OperateTextPanes.kt.
 */

/**
 * The longest message the keyer field takes: about two minutes on the key at
 * 20 WPM. An over, not a page — a pasted page would hold the transmitter keyed
 * for an hour.
 */
internal const val KEYER_TEXT_MAX = 200

/** Shown in the keyer field while it is empty. */
internal const val KEYER_PLACEHOLDER = "Type a message or tap a macro"

/** What a screen reader calls the keyer field and its ×; UI tests find them by it too. */
internal const val KEYER_FIELD_DESCRIPTION = "Message to send"
internal const val KEYER_CLEAR_DESCRIPTION = "Clear the message"

/**
 * The RX pane's label. Not "RX": the chip in Operate's header says that while
 * the decoder is listening, and it is a state there, not a name.
 */
internal const val RX_PANE_LABEL = "RECEIVED"

/** What a screen reader calls the RX pane's CLEAR; UI tests find it by it too. */
internal const val RX_CLEAR_DESCRIPTION = "Clear received text"

/**
 * Not Morse, but kept: the brackets a macro token ({CALL}, filled in at send
 * time) and a prosign's name (<SK>) are written in.
 */
private const val KEYER_TOKEN_CHARS = "{}<>"

/**
 * [raw] as the keyer field holds it: upper case, on one line, single-spaced,
 * and without anything Morse has no code for.
 *
 * The keyer skips a character it cannot send, so one left in the field would
 * be shown as part of the over and then not be in it. It is dropped as it is
 * typed instead, and the field shows what will be keyed. A space may end the
 * text, since the next word has to start somewhere; none may begin it.
 */
internal fun keyerText(raw: String): String {
    val out = StringBuilder(raw.length)
    for (ch in raw) {
        val c = if (ch.isWhitespace()) ' ' else ch.uppercaseChar()
        when {
            c == ' ' -> if (out.isNotEmpty() && out.last() != ' ') out.append(' ')
            c in KEYER_TOKEN_CHARS || Morse.encode(c) != null -> out.append(c)
        }
    }
    return out.toString()
}

/** The keyer field after an edit: its text, and where the cursor belongs in it. */
internal data class KeyerEdit(val text: String, val cursor: Int)

/**
 * What the keyer field holds after the keyboard turned [current] into [typed],
 * leaving its cursor at [cursor] — or null when the edit is refused and the
 * field stays as it was.
 *
 * The text is tidied by [keyerText], and the cursor moves back by as many
 * characters as were dropped ahead of it, so it stays where the operator is
 * typing.
 *
 * The field stops growing at [KEYER_TEXT_MAX], or at the length it already
 * has when a long macro left more than that in it (such a message can still
 * be edited and shortened). Text added at the end is cut to fit, which is what
 * a long paste gets; an insertion that would push the end of the message off
 * is refused, because that end would be lost unseen.
 */
internal fun keyerEdit(current: String, typed: String, cursor: Int): KeyerEdit? {
    val text = keyerText(typed)
    // keyerText reads left to right and never looks ahead, so what it makes of
    // the text before the cursor is the start of what it makes of all of it.
    val at = keyerText(typed.take(cursor.coerceIn(0, typed.length))).length
    val limit = maxOf(KEYER_TEXT_MAX, current.length)
    return when {
        text.length <= limit -> KeyerEdit(text, at)
        text.startsWith(current) -> KeyerEdit(text.take(limit), minOf(at, limit))
        else -> null
    }
}

/** The × that empties the keyer field: there when there is something to empty, and not during an over. */
internal fun keyerClearShown(text: String, transmitting: Boolean): Boolean = text.isNotEmpty() && !transmitting

/**
 * Act on the keyboard's Send key in the keyer field: the same press as the TX
 * button ([CwAppState.pressTx]), so it sends the same text and is blocked
 * without a callsign in the same way. The one difference is that it never
 * stops an over — during one the TX button reads STOP, but a key marked Send
 * must not end a transmission. Returns what was done, or null for nothing.
 */
internal fun CwAppState.pressKeyboardSend(transmitting: Boolean): TxButtonAction? =
    if (transmitting) null else pressTx(transmitting = false)
