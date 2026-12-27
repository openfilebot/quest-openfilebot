package app.openfilebot.vr.look

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Text. Everything on a surface goes through here, so nothing can end up in the wrong face or white. */
@Composable
fun Txt(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = Type.Body,
    color: Color = Look.Paper,
    maxLines: Int = Int.MAX_VALUE,
    align: TextAlign = TextAlign.Start,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = style.copy(color = color, textAlign = align),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
fun Glyph(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 24.dp, color: Color = Look.Paper) {
    // Named by whatever it sits in: an icon here is never the only thing that says what a control is.
    Image(icon, contentDescription = null, modifier = modifier.size(size), colorFilter = ColorFilter.tint(color))
}

/** A surface in the room: a dark rounded slab with the faintest edge. */
@Composable
fun Slab(modifier: Modifier = Modifier, shape: Shape = Look.Surface, content: @Composable BoxScope.() -> Unit) {
    Box(
        modifier = modifier.clip(shape).background(Look.Ink).border(1.dp, Look.Edge, shape),
        content = content,
    )
}

/** Where the hand is in relation to something. */
class Hand(val over: Boolean, val down: Boolean) {
    val on: Boolean get() = over || down
}

/**
 * Anything that can be pressed. It turns no colour by itself: [content] is told where the hand is
 * and draws accordingly. With look-and-pinch the headset draws hover itself and tells the app
 * nothing, so every control must also make sense with [Hand.over] always false.
 */
@Composable
fun Pressable(
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    name: String? = null,
    enabled: Boolean = true,
    role: Role = Role.Button,
    /** Null leaves it unclipped, for a control that draws outside its own box. */
    shape: Shape? = Look.Round,
    onHold: (() -> Unit)? = null,
    holdName: String? = null,
    content: @Composable BoxScope.(Hand) -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val down by source.collectIsPressedAsState()
    val touch = LocalTouch.current
    LaunchedEffect(over, enabled) { if (over && enabled) touch.onPoint() }
    Box(
        modifier = modifier
            .graphicsLayer {
                val scale = if (down && enabled) 0.97f else 1f
                scaleX = scale
                scaleY = scale
                alpha = if (enabled) 1f else 0.38f
            }
            .then(if (shape != null) Modifier.clip(shape) else Modifier)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = role,
                onLongClickLabel = holdName,
                onLongClick = onHold?.let { hold ->
                    {
                        touch.onPress()
                        hold()
                    }
                },
                onClick = {
                    touch.onPress()
                    onPress()
                },
            )
            .semantics {
                if (name != null) contentDescription = name
                if (!enabled) disabled()
            },
        contentAlignment = Alignment.Center,
    ) {
        content(Hand(over = over && enabled, down = down && enabled))
    }
}

/** Colour that follows the hand quickly in, slowly out: the last thing touched fades rather than blinks. */
@Composable
internal fun followHand(on: Boolean, lit: Color, unlit: Color): Color {
    val colour by animateColorAsState(
        targetValue = if (on) lit else unlit,
        animationSpec = tween(durationMillis = if (on) 60 else 220),
        label = "hand",
    )
    return colour
}

/** A ring that turns: something is on its way. It never says how long, because nothing here knows. */
@Composable
fun Ring(modifier: Modifier = Modifier, size: Dp = 28.dp, color: Color = Look.Ash) {
    val angle by rememberTurning()
    Canvas(modifier.size(size)) {
        val stroke = this.size.minDimension * 0.1f
        val inset = stroke / 2f
        drawTurningArc(angle, stroke, inset, color)
    }
}

/** How much of something has arrived. */
@Composable
fun Meter(fraction: Float, modifier: Modifier = Modifier, color: Color = Look.Paper) {
    Canvas(modifier) {
        drawMeter(fraction.coerceIn(0f, 1f), Look.RaisedMore, color)
    }
}

/** One short fact beside a name: `180° 3D`, `Kept`. */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, color: Color = Look.Ash) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Glyph(icon, size = 16.dp, color = color)
            Box(Modifier.size(5.dp))
        }
        Txt(text, style = Type.Small, color = color, maxLines = 1)
    }
}
