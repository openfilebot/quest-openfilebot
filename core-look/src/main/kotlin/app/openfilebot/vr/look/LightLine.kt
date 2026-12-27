package app.openfilebot.vr.look

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

/**
 * Time as a line of light: amber where you have been, dim where the film is already on the headset,
 * dark where it is not. The end of the amber glows a little, the way a bright edge does on
 * film.
 *
 * Pointing at it shows the time there. Pressing takes hold of it, and [onScrub] is told as the hand
 * moves; [onLand] once, when it lets go.
 *
 * @param position 0 to 1.
 * @param ready stretches already on the headset, 0 to 1.
 * @param notches where one thing ends and the next begins: the songs of an album.
 * @param label the time at a point on the line.
 */
@Composable
fun LightLine(
    position: Float,
    ready: List<ClosedFloatingPointRange<Float>>,
    label: (Float) -> String,
    onScrub: (Float) -> Unit,
    onLand: (Float) -> Unit,
    modifier: Modifier = Modifier,
    notches: List<Float> = emptyList(),
    enabled: Boolean = true,
) {
    var pointed by remember { mutableStateOf<Float?>(null) }
    var held by remember { mutableStateOf<Float?>(null) }
    var width by remember { mutableIntStateOf(1) }
    var bubble by remember { mutableIntStateOf(0) }
    val touch = LocalTouch.current
    val scrub by rememberUpdatedState(onScrub)
    val land by rememberUpdatedState(onLand)
    val lift by animateFloatAsState(if (pointed != null || held != null) 1f else 0f, tween(120), label = "lift")
    val at = held ?: position.coerceIn(0f, 1f)

    Box(
        modifier.fillMaxWidth().height(LINE_HEIGHT)
            .semantics {
                contentDescription = "Time"
                progressBarRangeInfo = ProgressBarRangeInfo(position.coerceIn(0f, 1f), 0f..1f)
                setProgress { target ->
                    land(target.coerceIn(0f, 1f))
                    true
                }
            },
    ) {
        Canvas(
            Modifier.fillMaxWidth().height(TOUCH_HEIGHT).align(Alignment.BottomCenter)
                .onSizeChanged { width = it.width.coerceAtLeast(1) }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            val here = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    touch.onPress()
                                    held = here
                                    pointed = here
                                    scrub(here)
                                    change.consume()
                                }
                                PointerEventType.Move, PointerEventType.Enter -> {
                                    pointed = here
                                    if (held != null && change.pressed) {
                                        held = here
                                        scrub(here)
                                        change.consume()
                                    }
                                }
                                PointerEventType.Release -> if (held != null) {
                                    land(here)
                                    held = null
                                    change.consume()
                                }
                                PointerEventType.Exit -> if (held == null) pointed = null
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            val thick = 6.dp.toPx() + 3.dp.toPx() * lift
            line(0f..1f, thick, Look.RaisedMore)
            ready.forEach { line(it, thick, Look.Ash.copy(alpha = 0.42f)) }
            pointed?.takeIf { it > at && held == null }?.let { line(at..it, thick, Look.Amber.copy(alpha = 0.25f)) }
            line(0f..at, thick, Look.Amber)
            notches.forEach { notch ->
                if (notch in 0.002f..0.998f) {
                    drawRect(Look.Ink, Offset(size.width * notch - 1.5.dp.toPx(), (size.height - thick) / 2f - 1f), Size(3.dp.toPx(), thick + 2f))
                }
            }
            glow(at, 9.dp.toPx() + 5.dp.toPx() * lift)
        }
        val shown = held ?: pointed
        if (shown != null && enabled) {
            Box(
                Modifier
                    .onSizeChanged { bubble = it.width }
                    .offset {
                        val centre = (width * shown).roundToInt() - bubble / 2
                        IntOffset(centre.coerceIn(0, (width - bubble).coerceAtLeast(0)), 0)
                    }
                    .background(Look.RaisedMore, Look.Round)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                Txt(label(shown), style = Type.Digits, maxLines = 1)
            }
        }
    }
}

/** A stretch of the line with round ends. */
private fun DrawScope.line(part: ClosedFloatingPointRange<Float>, thick: Float, color: Color) {
    val from = size.width * part.start.coerceIn(0f, 1f)
    val to = size.width * part.endInclusive.coerceIn(0f, 1f)
    if (to - from < 0.5f) return
    drawRoundRect(
        color = color,
        topLeft = Offset(from, (size.height - thick) / 2f),
        size = Size(to - from, thick),
        cornerRadius = CornerRadius(minOf(thick, to - from) / 2f),
    )
}

/** Halation: the bright end of the line spreads into the dark around it. */
private fun DrawScope.glow(at: Float, radius: Float) {
    val centre = Offset((size.width * at).coerceIn(radius * 0.6f, size.width - radius * 0.6f), size.height / 2f)
    val spread = radius * 2.6f
    drawCircle(
        brush = Brush.radialGradient(listOf(Look.Amber.copy(alpha = 0.45f), Look.Amber.copy(alpha = 0f)), centre, spread),
        radius = spread,
        center = centre,
    )
    drawCircle(Look.Amber, radius * 0.6f, centre)
}

private val LINE_HEIGHT = 80.dp
private val TOUCH_HEIGHT = 48.dp

/**
 * A plain slider, for things whose exact value does not matter: light, dimming. Everything exact has
 * a [Stepper].
 */
@Composable
fun Slide(
    text: String,
    value: Float,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    shown: String? = null,
    enabled: Boolean = true,
) {
    var held by remember { mutableStateOf(false) }
    var own by remember { mutableFloatStateOf(value) }
    var over by remember { mutableStateOf(false) }
    val touch = LocalTouch.current
    val change by rememberUpdatedState(onChange)
    val at = if (held) own else value.coerceIn(0f, 1f)
    val lift by animateFloatAsState(if (over || held) 1f else 0f, tween(120), label = "lift")
    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Txt(text, Modifier.weight(1f), style = Type.Strong, maxLines = 1)
            if (shown != null) Txt(shown, style = Type.Digits, color = Look.Ash, maxLines = 1)
        }
        Canvas(
            Modifier.fillMaxWidth().height(44.dp)
                .semantics {
                    contentDescription = text
                    progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(0f, 1f), 0f..1f)
                    setProgress { target ->
                        change(target.coerceIn(0f, 1f))
                        true
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val first = event.changes.firstOrNull() ?: continue
                            val here = (first.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            when (event.type) {
                                PointerEventType.Press -> {
                                    touch.onPress()
                                    held = true
                                    own = here
                                    change(here)
                                    first.consume()
                                }
                                PointerEventType.Enter -> over = true
                                PointerEventType.Move -> if (held && first.pressed) {
                                    own = here
                                    change(here)
                                    first.consume()
                                }
                                PointerEventType.Release -> held = false
                                PointerEventType.Exit -> over = false
                                else -> Unit
                            }
                        }
                    }
                },
        ) {
            val thick = 8.dp.toPx() + 3.dp.toPx() * lift
            val lit = if (over || held) Look.Amber else Look.Paper
            line(0f..1f, thick, Look.RaisedMore)
            line(0f..at, thick, lit)
            val radius = 9.dp.toPx() + 3.dp.toPx() * lift
            drawCircle(lit, radius, Offset((size.width * at).coerceIn(radius, size.width - radius), size.height / 2f))
        }
    }
}
