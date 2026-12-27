package app.openfilebot.vr.look

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.openfilebot.vr.handoff.QrMatrix
import kotlin.math.floor

/**
 * A code a phone has to read off a headset's displays, through its lenses. So: black on plain white,
 * a real quiet zone, and cells that land exactly on pixels, because a camera has little to spare here.
 */
@Composable
fun QrCard(matrix: QrMatrix?, name: String, modifier: Modifier = Modifier, corner: Dp = 20.dp) {
    Box(
        modifier.aspectRatio(1f).background(Color.White, RoundedCornerShape(corner)).padding(corner / 2)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        if (matrix == null) {
            Ring(size = 44.dp, color = Color(0xFF55504A))
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val cell = floor(size.minDimension / matrix.size).coerceAtLeast(1f)
                val left = floor((size.width - cell * matrix.size) / 2f)
                val top = floor((size.height - cell * matrix.size) / 2f)
                for (run in matrix.runs) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(left + run.x * cell, top + run.y * cell),
                        size = Size(run.length * cell, cell),
                    )
                }
            }
        }
    }
}
