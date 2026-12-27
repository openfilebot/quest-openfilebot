package app.openfilebot.vr.look

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

@Composable
internal fun rememberTurning(): State<Float> = rememberInfiniteTransition(label = "ring").animateFloat(
    initialValue = 0f,
    targetValue = 360f,
    animationSpec = infiniteRepeatable(tween(1_100, easing = LinearEasing), RepeatMode.Restart),
    label = "angle",
)

internal fun DrawScope.drawTurningArc(angle: Float, stroke: Float, inset: Float, color: Color) {
    val box = Size(size.width - stroke, size.height - stroke)
    val corner = Offset(inset, inset)
    drawArc(color.copy(alpha = color.alpha * 0.2f), 0f, 360f, false, corner, box, style = Stroke(stroke))
    drawArc(color, angle, 90f, false, corner, box, style = Stroke(stroke, cap = StrokeCap.Round))
}

internal fun DrawScope.drawMeter(fraction: Float, rest: Color, done: Color) {
    val radius = CornerRadius(size.height / 2f)
    drawRoundRect(rest, cornerRadius = radius)
    if (fraction > 0f) {
        val width = (size.width * fraction).coerceAtLeast(size.height)
        drawRoundRect(done, size = Size(width, size.height), cornerRadius = radius)
    }
}
