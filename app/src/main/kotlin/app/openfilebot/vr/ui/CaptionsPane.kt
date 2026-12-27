package app.openfilebot.vr.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.watch.CaptionPicture
import kotlin.math.roundToInt

/**
 * What is being said. White with a dark outline and nothing behind it, because a box would hide more
 * of the picture than the words do. The surface itself moves and grows with the film.
 */
@Composable
fun CaptionsPane() {
    val app = LocalApp.current
    val captions = app.session.captions
    val prefs by app.parts.prefs().state.collectAsState()
    if (captions.isEmpty) return
    Box(Modifier.fillMaxSize()) {
        for (picture in captions.pictures) Drawn(picture)
        if (captions.lines.isNotEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val size = 34 * prefs.captionSize.scale
                val base = TextStyle(
                    fontFamily = Type.Inter, fontWeight = FontWeight.SemiBold, fontSize = size.sp, lineHeight = (size * 1.24f).sp,
                    textAlign = TextAlign.Center,
                )
                for (line in captions.lines) {
                    Box {
                        BasicText(
                            line,
                            style = base.copy(
                                color = Color.Black,
                                drawStyle = Stroke(width = size * 0.28f, join = StrokeJoin.Round),
                                shadow = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 14f),
                            ),
                        )
                        BasicText(line, style = base.copy(color = Color(0xFFF4F1EC)))
                    }
                }
            }
        }
    }
}

/** Captions that came as drawings keep their place in the lower part of the picture, whatever it was. */
@Composable
private fun Drawn(picture: CaptionPicture) {
    val image = remember(picture.bitmap) { picture.bitmap.asImageBitmap() }
    Canvas(Modifier.fillMaxSize()) {
        val width = (size.width * picture.width).coerceAtLeast(1f)
        val height = width * image.height / image.width.coerceAtLeast(1)
        val fit = minOf(1f, size.height / height)
        val left = size.width * picture.left + width * (1f - fit) / 2f
        drawImage(
            image,
            dstOffset = IntOffset(left.roundToInt(), (size.height - height * fit).roundToInt()),
            dstSize = IntSize((width * fit).roundToInt().coerceAtLeast(1), (height * fit).roundToInt().coerceAtLeast(1)),
            filterQuality = FilterQuality.Medium,
        )
    }
}
