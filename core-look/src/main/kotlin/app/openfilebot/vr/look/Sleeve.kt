package app.openfilebot.vr.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale

/**
 * The picture that stands for something.
 *
 * Uploads carry no picture of their own. Until one has been watched, it gets two blooms of light on
 * black, their colour and place worked out from its id: always the same for the same film, so it is
 * recognisable, and plainly not pretending to be a frame of it.
 */
@Composable
fun Sleeve(seed: String, picture: ImageBitmap?, modifier: Modifier = Modifier, fit: ContentScale = ContentScale.Crop) {
    Box(modifier, contentAlignment = Alignment.Center) {
        if (picture != null) {
            Image(picture, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = fit)
        } else {
            val blooms = remember(seed) { Blooms.of(seed) }
            Canvas(Modifier.fillMaxSize()) { drawBlooms(blooms) }
        }
    }
}

internal class Bloom(val x: Float, val y: Float, val radius: Float, val color: Color)

internal object Blooms {
    /** Colours light has on film: tungsten, dusk, sodium, sea, neon, leaf. None is [Look.Amber]. */
    private val PAIRS = listOf(
        Color(0xFFD9743F) to Color(0xFF3E5C8A),
        Color(0xFFB4475A) to Color(0xFF3B4C7D),
        Color(0xFF4C8C8A) to Color(0xFFC96F4A),
        Color(0xFF7A5AA6) to Color(0xFF2F6E8C),
        Color(0xFF5F8F5C) to Color(0xFF2E5A6B),
        Color(0xFFC25B7C) to Color(0xFFD08A4E),
        Color(0xFF4668A8) to Color(0xFF8B4E8E),
        Color(0xFFCF6A4A) to Color(0xFF7C3B4E),
        Color(0xFF3F7F9E) to Color(0xFF6C9A6B),
        Color(0xFF9A5B3D) to Color(0xFF46708F),
    )

    fun of(seed: String): List<Bloom> {
        var state = 1469598103934665603L
        for (c in seed) state = (state xor c.code.toLong()) * 1099511628211L
        fun next(): Float {
            state = state xor (state shl 13)
            state = state xor (state ushr 7)
            state = state xor (state shl 17)
            return ((state ushr 40) and 0xFFFF).toFloat() / 0xFFFF
        }
        val (first, second) = PAIRS[(next() * PAIRS.size).toInt().coerceAtMost(PAIRS.size - 1)]
        val x = 0.18f + 0.64f * next()
        val y = 0.2f + 0.6f * next()
        return listOf(
            Bloom(x, y, 0.55f + 0.35f * next(), first),
            // Kept on the far side of the first, so the two never sit on top of each other.
            Bloom(if (x < 0.5f) x + 0.45f else x - 0.45f, 1f - y, 0.45f + 0.35f * next(), second),
        )
    }
}

private fun DrawScope.drawBlooms(blooms: List<Bloom>) {
    drawRect(Color(0xFF121110))
    for (bloom in blooms) {
        val centre = Offset(size.width * bloom.x, size.height * bloom.y)
        val radius = size.maxDimension * bloom.radius
        drawCircle(
            brush = Brush.radialGradient(
                0f to bloom.color.copy(alpha = 0.95f),
                0.18f to bloom.color.copy(alpha = 0.62f),
                0.5f to bloom.color.copy(alpha = 0.2f),
                1f to bloom.color.copy(alpha = 0f),
                center = centre,
                radius = radius,
            ),
            radius = radius,
            center = centre,
        )
    }
}
