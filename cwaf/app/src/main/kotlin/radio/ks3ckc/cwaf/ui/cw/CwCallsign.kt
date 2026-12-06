package radio.ks3ckc.cwaf.ui.cw

import radio.ks3ckc.cwaf.cw.CwEngine

/*
 * Rules for the operator's own callsign: how typed input is cleaned up, when a
 * callsign counts as set, and what that means for macros and the TX button.
 *
 * There is no default callsign. Until the operator sets one, nothing here
 * invents a call: macros keep their {MYCALL} token and TX stays blocked.
 *
 * Plain functions with no Android or Compose types, so they are unit-tested
 * directly (see CwCallsignTest).
 */

/** Shortest callsign TX accepts — the same floor the shared chassis uses (e.g. JY1, K1A). */
internal const val MIN_CALLSIGN_LENGTH = 3

/** Longest callsign accepted: room for a prefixed portable call such as VP2E/W1AW/QRP. */
internal const val MAX_CALLSIGN_LENGTH = 15

/** Macro token replaced by the operator's own callsign. */
internal const val MYCALL_TOKEN = "{MYCALL}"

/** Shown on Operate while TX is blocked for want of a callsign. */
internal const val SET_CALLSIGN_HINT = "Set your callsign in Settings"

/**
 * Clean up a typed or stored callsign: upper-case it and keep only A–Z, 0–9 and
 * '/', which also strips surrounding and embedded whitespace, then cap it at
 * [MAX_CALLSIGN_LENGTH]. Null (an unset chassis value) becomes "".
 */
internal fun normalizeCallsign(raw: String?): String {
    val out = StringBuilder()
    for (c in raw.orEmpty()) {
        if (out.length == MAX_CALLSIGN_LENGTH) break
        when (c) {
            in 'A'..'Z', in '0'..'9', '/' -> out.append(c)
            in 'a'..'z' -> out.append(c.uppercaseChar())
        }
    }
    return out.toString()
}

/**
 * True when [callsign], once normalised, is usable on the air: every
 * '/'-separated part is non-empty (so no leading, trailing or doubled '/'), and
 * at least one part is a base call of [MIN_CALLSIGN_LENGTH] or more characters
 * with both a letter and a digit — every amateur callsign has both. Blank is
 * never valid.
 *
 * Deliberately loose about national formats: it exists to tell "set" from
 * "blank or half-typed", not to police prefixes.
 */
internal fun isValidCallsign(callsign: String?): Boolean {
    val call = normalizeCallsign(callsign)
    if (call.length < MIN_CALLSIGN_LENGTH) return false
    val parts = call.split('/')
    if (parts.any { it.isEmpty() }) return false
    return parts.any { part ->
        part.length >= MIN_CALLSIGN_LENGTH &&
            part.any { it in 'A'..'Z' } &&
            part.any { it in '0'..'9' }
    }
}

/** How the Settings callsign field should present the current value. */
internal enum class CallsignStatus { UNSET, INCOMPLETE, SET }

internal fun callsignStatus(callsign: String?): CallsignStatus = when {
    normalizeCallsign(callsign).isEmpty() -> CallsignStatus.UNSET
    isValidCallsign(callsign) -> CallsignStatus.SET
    else -> CallsignStatus.INCOMPLETE
}

/** The line under the Settings callsign field. */
internal fun callsignHelp(status: CallsignStatus): String = when (status) {
    CallsignStatus.UNSET -> "Needed before you can transmit."
    CallsignStatus.INCOMPLETE -> "That is not a complete callsign yet."
    CallsignStatus.SET -> "Sent wherever a macro has $MYCALL_TOKEN."
}

/**
 * Expand the {VAR}/{PROSIGN} tokens of a macro.
 *
 * [MYCALL_TOKEN] is replaced only when [myCall] is a valid callsign. Without
 * one the token is left in place, visibly unfilled — never swapped for a
 * placeholder call — and is filled in by a later expansion once a callsign is
 * set (expanding already-expanded text is a no-op).
 */
internal fun expandCwMacro(text: String, myCall: String?, call: String, rstSent: String): String {
    val withOwnCall =
        if (isValidCallsign(myCall)) text.replace(MYCALL_TOKEN, normalizeCallsign(myCall)) else text
    return withOwnCall
        .replace("{CALL}", call.ifBlank { "…" })
        .replace("{RST}", rstSent)
        .replace("{AR}", "<AR>")
        .replace("{SK}", "<SK>")
        .replace("{BT}", "<BT>")
        .replace("{KN}", "<KN>")
}

/** True when an over may be sent: the operator has set a valid callsign. */
internal fun canTransmit(myCall: String?): Boolean = isValidCallsign(myCall)

/** What a press of the Operate TX button does. */
internal enum class TxButtonAction { STOP, SEND, BLOCKED }

/**
 * STOP always works while an over is on the air; otherwise the button sends
 * only when [canTransmit], and is [TxButtonAction.BLOCKED] without a callsign.
 */
internal fun txButtonAction(transmitting: Boolean, myCall: String?): TxButtonAction = when {
    transmitting -> TxButtonAction.STOP
    canTransmit(myCall) -> TxButtonAction.SEND
    else -> TxButtonAction.BLOCKED
}

/** Settings subtitle: the callsign (only when set) and the real app version. */
internal fun settingsSubtitle(myCall: String?, versionName: String): String {
    val app = "CWAF $versionName".trim()
    return if (isValidCallsign(myCall)) "${normalizeCallsign(myCall)} · $app" else app
}

/**
 * Text for the Operate screen's loopback self-test: signed with the operator's
 * callsign when one is set, otherwise the engine's callsign-free default.
 */
internal fun loopbackTestText(myCall: String?): String =
    if (isValidCallsign(myCall)) "CQ CQ DE ${normalizeCallsign(myCall)} K" else CwEngine.LOOPBACK_TEST_TEXT
