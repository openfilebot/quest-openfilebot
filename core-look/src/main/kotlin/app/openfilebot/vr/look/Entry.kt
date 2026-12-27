package app.openfilebot.vr.look

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp

/** One line of text. The headset brings its own keyboard when this takes focus. */
@Composable
fun Entry(
    value: String,
    onChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    action: ImeAction = ImeAction.Done,
    capitals: Boolean = false,
    takeFocus: Boolean = false,
    onDone: () -> Unit = {},
) {
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val typing by source.collectIsFocusedAsState()
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    if (takeFocus) LaunchedEffect(Unit) { runCatching { requester.requestFocus() } }
    val rim = followHand(over, Look.Amber, if (typing) Look.Paper else Color.Transparent)
    Row(
        modifier.background(Look.Raised, Look.Round).border(2.dp, rim, Look.Round).heightIn(min = 52.dp)
            .padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Glyph(icon, size = 22.dp, color = Look.Ash)
            Spacer(Modifier.width(12.dp))
        }
        BasicTextField(
            value = value,
            onValueChange = { onChange(it.replace("\n", "")) },
            modifier = Modifier.weight(1f).focusRequester(requester).semantics { contentDescription = hint },
            singleLine = true,
            textStyle = Type.Body.copy(color = Look.Paper),
            cursorBrush = SolidColor(Look.Paper),
            interactionSource = source,
            keyboardOptions = KeyboardOptions(
                capitalization = if (capitals) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
                imeAction = action,
            ),
            keyboardActions = KeyboardActions(
                onAny = {
                    onDone()
                    focus.clearFocus()
                },
            ),
            decorationBox = { field ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Txt(hint, color = Look.Ash, maxLines = 1)
                    field()
                }
            },
        )
        if (value.isNotEmpty()) {
            IconButton(Icons.Close, "Clear", { onChange("") }, size = 44.dp, glyph = 20.dp)
        } else {
            Spacer(Modifier.width(14.dp))
        }
    }
}
