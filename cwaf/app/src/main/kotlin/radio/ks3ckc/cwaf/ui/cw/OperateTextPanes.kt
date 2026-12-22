package radio.ks3ckc.cwaf.ui.cw

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import radio.ks3ckc.cwaf.theme.BgSurface
import radio.ks3ckc.cwaf.theme.Border
import radio.ks3ckc.cwaf.theme.GeistMonoFamily
import radio.ks3ckc.cwaf.theme.Signal
import radio.ks3ckc.cwaf.theme.SignalSoft
import radio.ks3ckc.cwaf.theme.TextDim
import radio.ks3ckc.cwaf.theme.TextFaint
import radio.ks3ckc.cwaf.theme.TextMuted

/** The colour of a message waiting in the keyer. */
private val KeyerTextColor = Color(0xFFFFD7A0)

/**
 * The strip along the top of Operate's RX pane: its label, and CLEAR while
 * there is text to clear.
 *
 * A strip above the text rather than a button over it: it stays put while the
 * text scrolls, and never covers a character of copy — a button in a corner
 * would sit on the end of the first line while that line is being printed.
 * The strip is there with or without CLEAR, so the text does not jump when
 * the first character arrives.
 */
@Composable
internal fun RxPaneHeader(hasText: Boolean, onClear: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            RX_PANE_LABEL, color = TextFaint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        if (hasText) {
            Box(
                Modifier.fillMaxHeight()
                    .clickable(role = Role.Button, onClick = onClear)
                    .semantics { contentDescription = RX_CLEAR_DESCRIPTION }
                    .padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                // The description above says it all; "CLEAR" on top of it would be read twice.
                Text(
                    "CLEAR", color = Signal, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clearAndSetSemantics { },
                )
            }
        }
    }
}

/**
 * Operate's keyer: the message the TX button sends ([CwAppState.txPreview]),
 * in a field the operator can type in.
 *
 * A macro still loads its text here, where it can now be changed before it is
 * sent; an empty field takes any message at all. What is typed is tidied as it
 * goes in (see [keyerEdit]). The keyboard's Send key does what the TX button
 * does and puts the keyboard away, which uncovers the bottom of the screen:
 * the STOP button, or the reason nothing was sent. During an over
 * ([transmitting]) the field shows what is being keyed and cannot be changed.
 */
@Composable
internal fun KeyerRow(state: CwAppState, transmitting: Boolean) {
    val focusManager = LocalFocusManager.current
    val message = state.txPreview
    // The field's own record of the text carries the cursor. When the message
    // was changed from outside the field — a macro tap, the variables filled
    // in at send time, the × — that record is out of date, and the cursor goes
    // to the end of the new text, where typing carries on from.
    var typed by remember { mutableStateOf(TextFieldValue(message, TextRange(message.length))) }
    val shown = if (typed.text == message) typed else TextFieldValue(message, TextRange(message.length))

    Row(
        Modifier.height(46.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (transmitting) SignalSoft else BgSurface)
            .border(1.dp, if (transmitting) Signal else Border, RoundedCornerShape(12.dp))
            .padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (transmitting) "TX" else "KEYER",
            color = if (transmitting) Signal else TextFaint, fontSize = 10.sp, fontWeight = FontWeight.SemiBold,
        )
        BasicTextField(
            value = shown,
            onValueChange = { next ->
                if (next.text == shown.text) {
                    typed = next // only the cursor moved
                } else {
                    val edit = keyerEdit(shown.text, next.text, next.selection.end)
                    typed = when {
                        edit == null -> shown // refused: the field stays as it was
                        edit.text == next.text -> next
                        else -> TextFieldValue(edit.text, TextRange(edit.cursor))
                    }
                    if (edit != null) state.txPreview = edit.text
                }
            },
            // The whole height of the row, so a tap anywhere along it lands in the field.
            modifier = Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = KEYER_FIELD_DESCRIPTION },
            readOnly = transmitting,
            singleLine = true,
            textStyle = TextStyle(color = KeyerTextColor, fontSize = 13.sp, fontFamily = GeistMonoFamily),
            cursorBrush = SolidColor(Signal),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Send,
            ),
            keyboardActions = KeyboardActions(
                onSend = {
                    state.pressKeyboardSend(transmitting)
                    focusManager.clearFocus()
                },
            ),
            decorationBox = { field ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    if (shown.text.isEmpty()) {
                        Text(
                            KEYER_PLACEHOLDER, color = TextDim, fontSize = 13.sp, fontFamily = GeistMonoFamily,
                            maxLines = 1, softWrap = false,
                        )
                    }
                    field()
                }
            },
        )
        if (keyerClearShown(message, transmitting)) {
            Box(
                Modifier.width(40.dp).fillMaxHeight()
                    .clickable(role = Role.Button) { state.txPreview = "" }
                    .semantics { contentDescription = KEYER_CLEAR_DESCRIPTION },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", color = TextMuted, fontSize = 18.sp, modifier = Modifier.clearAndSetSemantics { })
            }
        } else {
            Spacer(Modifier.width(2.dp))
        }
    }
}
