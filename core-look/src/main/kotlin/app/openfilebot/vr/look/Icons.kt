package app.openfilebot.vr.look

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * Drawn for this app on a 24-unit grid: one line two units wide with round ends, so every icon has
 * the same weight at the same distance. Filled only where the thing itself is solid (play, a full
 * heart).
 */
object Icons {

    // ── Playing ─────────────────────────────────────────────────────────────────────────────
    val Play = drawn { solid("M8 5.5 V18.5 L18.5 12 Z") }
    val Pause = drawn { line("M8.5 6.5 V17.5", 3.4f); line("M15.5 6.5 V17.5", 3.4f) }
    val Next = drawn { solid("M6 6.5 V17.5 L14 12 Z"); line("M17.5 6.5 V17.5") }
    val Previous = drawn { solid("M18 6.5 V17.5 L10 12 Z"); line("M6.5 6.5 V17.5") }
    val Forward = drawn { line("M6 6 L12 12 L6 18"); line("M12.5 6 L18.5 12 L12.5 18") }
    val Rewind = drawn { line("M18 6 L12 12 L18 18"); line("M11.5 6 L5.5 12 L11.5 18") }
    val Restart = drawn { line("M5 12 A7 7 0 1 0 7.2 6.9"); line("M4.5 4 V8 H8.5") }
    val Loop = drawn {
        line("M17 3.5 L20 6.5 L17 9.5"); line("M4 11 V9.5 A3 3 0 0 1 7 6.5 H20")
        line("M7 20.5 L4 17.5 L7 14.5"); line("M20 13 V14.5 A3 3 0 0 1 17 17.5 H4")
    }
    val Speed = drawn { line("M5 17.5 A8.5 8.5 0 1 1 19 17.5"); line("M12 13.5 L16 9") }
    val Between = drawn { line("M5 6 V18"); line("M19 6 V18"); line("M8.5 12 H15.5") }

    // ── The bar ─────────────────────────────────────────────────────────────────────────────
    val Leave = drawn {
        line("M13 5 H6.5 A1.5 1.5 0 0 0 5 6.5 V17.5 A1.5 1.5 0 0 0 6.5 19 H13")
        line("M10.5 12 H20"); line("M16.5 8.5 L20 12 L16.5 15.5")
    }
    val LineUp = drawn { line("M4 5.5 H9 V10 H4 Z"); line("M4 14 H9 V18.5 H4 Z"); line("M13 7.7 H20"); line("M13 16.2 H20") }
    val Recentre = drawn {
        line("M12 5.5 A6.5 6.5 0 1 0 12 18.5 A6.5 6.5 0 1 0 12 5.5 Z")
        line("M12 2.5 V5.5"); line("M12 18.5 V21.5"); line("M2.5 12 H5.5"); line("M18.5 12 H21.5"); dot(12f, 12f)
    }
    private const val HEART =
        "M12 19.5 C7 15.8 4 12.9 4 9.3 A4.3 4.3 0 0 1 8.3 5 C9.9 5 11.2 5.8 12 7 C12.8 5.8 14.1 5 15.7 5 " +
            "A4.3 4.3 0 0 1 20 9.3 C20 12.9 17 15.8 12 19.5 Z"
    val Heart = drawn { line(HEART) }
    val HeartFull = drawn { solid(HEART) }
    val Scene = drawn {
        line("M4.5 4.5 H19.5 V13 H4.5 Z")
        line("M5 19.5 V18.5 A1.5 1.5 0 0 1 8 18.5 V19.5")
        line("M10.5 19.5 V18.5 A1.5 1.5 0 0 1 13.5 18.5 V19.5")
        line("M16 19.5 V18.5 A1.5 1.5 0 0 1 19 18.5 V19.5")
    }
    private const val SPEAKER = "M4 9.5 V14.5 H7.5 L12 18.5 V5.5 L7.5 9.5 Z"
    val Volume = drawn { line(SPEAKER); line("M15.5 9.2 A4 4 0 0 1 15.5 14.8"); line("M18 6.5 A7.8 7.8 0 0 1 18 17.5") }
    val VolumeLow = drawn { line(SPEAKER); line("M15.5 9.2 A4 4 0 0 1 15.5 14.8") }
    val VolumeOff = drawn { line(SPEAKER); line("M16 9.5 L21 14.5"); line("M21 9.5 L16 14.5") }
    val Captions = drawn {
        line("M4.5 5.5 H19.5 A1.5 1.5 0 0 1 21 7 V17 A1.5 1.5 0 0 1 19.5 18.5 H4.5 A1.5 1.5 0 0 1 3 17 V7 A1.5 1.5 0 0 1 4.5 5.5 Z")
        line("M7 11 H10"); line("M13 11 H17"); line("M7 14.7 H13"); line("M16 14.7 H17")
    }
    val Sliders = drawn {
        line("M4 7 H13"); line("M17 7 H20"); line("M4 17 H7"); line("M11 17 H20"); ring(15f, 7f, 2f); ring(9f, 17f, 2f)
    }
    val Glasses = drawn {
        line("M3.5 8.5 H20.5 V14 A2 2 0 0 1 18.5 16 H15.5 L13.5 13 H10.5 L8.5 16 H5.5 A2 2 0 0 1 3.5 14 Z")
    }

    // ── Moving about ────────────────────────────────────────────────────────────────────────
    val Search = drawn { ring(10.5f, 10.5f, 6f); line("M15 15 L20 20") }
    val Sort = drawn { line("M7 5 V19"); line("M4 16 L7 19 L10 16"); line("M13.5 7 H20"); line("M13.5 12 H18.5"); line("M13.5 17 H16.5") }
    val Grid = drawn { line("M4.5 4.5 H10.5 V10.5 H4.5 Z"); line("M13.5 4.5 H19.5 V10.5 H13.5 Z"); line("M4.5 13.5 H10.5 V19.5 H4.5 Z"); line("M13.5 13.5 H19.5 V19.5 H13.5 Z") }
    val Close = drawn { line("M6 6 L18 18"); line("M18 6 L6 18") }
    val Check = drawn { line("M5 12.5 L9.5 17 L19 7.5") }
    val Plus = drawn { line("M12 5 V19"); line("M5 12 H19") }
    val Minus = drawn { line("M5 12 H19") }
    val Left = drawn { line("M14.5 5.5 L8 12 L14.5 18.5") }
    val Right = drawn { line("M9.5 5.5 L16 12 L9.5 18.5") }
    val Up = drawn { line("M5.5 14.5 L12 8 L18.5 14.5") }
    val More = drawn { dot(5.5f, 12f); dot(12f, 12f); dot(18.5f, 12f) }
    val Refresh = drawn { line("M19 12 A7 7 0 1 1 16.8 6.9"); line("M19.5 4 V8 H15.5") }

    // ── Things ──────────────────────────────────────────────────────────────────────────────
    val Phone = drawn {
        line("M8.5 3 H15.5 A1.5 1.5 0 0 1 17 4.5 V19.5 A1.5 1.5 0 0 1 15.5 21 H8.5 A1.5 1.5 0 0 1 7 19.5 V4.5 A1.5 1.5 0 0 1 8.5 3 Z")
        line("M11 18 H13")
    }
    val Headset = drawn {
        line(
            "M4.5 8 H19.5 A1.5 1.5 0 0 1 21 9.5 V15.5 A2.5 2.5 0 0 1 18.5 18 H15.9 A2 2 0 0 1 14.3 17.2 L13.3 15.8 " +
                "A1.6 1.6 0 0 0 10.7 15.8 L9.7 17.2 A2 2 0 0 1 8.1 18 H5.5 A2.5 2.5 0 0 1 3 15.5 V9.5 A1.5 1.5 0 0 1 4.5 8 Z",
        )
        line("M7 8 C7 6 9 5 12 5 C15 5 17 6 17 8")
    }
    val Lens = drawn { ring(12f, 12f, 8.5f); ring(12f, 12f, 4f) }
    val Cast = drawn {
        line("M4 9 V7 A1.5 1.5 0 0 1 5.5 5.5 H18.5 A1.5 1.5 0 0 1 20 7 V17 A1.5 1.5 0 0 1 18.5 18.5 H14")
        line("M4 13 A5.5 5.5 0 0 1 9.5 18.5"); line("M4 18.4 V18.5")
    }
    val Link = drawn {
        line("M10 14 A3.5 3.5 0 0 0 15 14 L18.5 10.5 A3.5 3.5 0 0 0 13.5 5.5 L12.5 6.5")
        line("M14 10 A3.5 3.5 0 0 0 9 10 L5.5 13.5 A3.5 3.5 0 0 0 10.5 18.5 L11.5 17.5")
    }
    val Key = drawn { ring(8f, 12f, 3.5f); line("M11.5 12 H21"); line("M18 12 V15.5"); line("M14.8 12 V14.5") }
    val Token = drawn { ring(12f, 12f, 8.5f); line("M12 7.5 L16 12 L12 16.5 L8 12 Z") }
    val Lock = drawn { line("M6 11 H18 V19.5 H6 Z"); line("M8.5 11 V8 A3.5 3.5 0 0 1 15.5 8 V11") }
    val Person = drawn { ring(12f, 8.2f, 3.7f); line("M5 19.5 C5.4 15.9 8.2 14 12 14 C15.8 14 18.6 15.9 19 19.5") }
    val Group = drawn {
        ring(9f, 8f, 3f); line("M3.5 19 C3.8 15.8 6 14 9 14 C12 14 14.2 15.8 14.5 19")
        line("M15.5 5.3 A3 3 0 0 1 15.5 10.7"); line("M17.5 14.4 C19.3 15.1 20.4 16.7 20.5 19")
    }
    val Eye = drawn {
        line("M2.5 12 C5 8 8.2 5.8 12 5.8 C15.8 5.8 19 8 21.5 12 C19 16 15.8 18.2 12 18.2 C8.2 18.2 5 16 2.5 12 Z")
        ring(12f, 12f, 3f)
    }
    val EyeOff = drawn {
        line("M2.5 12 C5 8 8.2 5.8 12 5.8 C15.8 5.8 19 8 21.5 12 C19 16 15.8 18.2 12 18.2 C8.2 18.2 5 16 2.5 12 Z")
        line("M4.5 4.5 L19.5 19.5")
    }
    val Keep = drawn { line("M12 4 V14.5"); line("M7.5 10.5 L12 15 L16.5 10.5"); line("M5 19.5 H19") }
    val Kept = drawn { ring(12f, 12f, 8f); line("M8.5 12.2 L11 14.7 L15.5 9.7") }
    val Clock = drawn { ring(12f, 12f, 8f); line("M12 7.5 V12 L15 14") }
    val Music = drawn { line("M9 17.5 V6 L19 4 V15.5"); ring(6.5f, 17.5f, 2.5f); ring(16.5f, 15.5f, 2.5f) }
    val Film = drawn { line("M4 5.5 H20 V18.5 H4 Z"); line("M8 5.5 V18.5"); line("M16 5.5 V18.5"); line("M4 12 H8"); line("M16 12 H20") }
    val New = drawn { line("M12 4 L13.8 10.2 L20 12 L13.8 13.8 L12 20 L10.2 13.8 L4 12 L10.2 10.2 Z") }
    val List = drawn {
        line("M9 6.5 H20"); line("M9 12 H20"); line("M9 17.5 H20"); dot(4.8f, 6.5f); dot(4.8f, 12f); dot(4.8f, 17.5f)
    }
    val Trash = drawn { line("M5 7 H19"); line("M9.5 7 V4.5 H14.5 V7"); line("M6.5 7 L7.3 19.5 H16.7 L17.5 7") }
    val Pencil = drawn { line("M5 19 L6 15 L16.5 4.5 L19.5 7.5 L9 18 Z") }
    val Moon = drawn { line("M19.5 14 A8 8 0 1 1 10 4.5 A6.5 6.5 0 0 0 19.5 14 Z") }
    val Light = drawn {
        ring(12f, 12f, 3.5f); line("M12 3 V5"); line("M12 19 V21"); line("M3 12 H5"); line("M19 12 H21")
        line("M5.6 5.6 L7 7"); line("M17 17 L18.4 18.4"); line("M5.6 18.4 L7 17"); line("M17 7 L18.4 5.6")
    }
    val Seat = drawn { line("M7.5 5.5 V13 H16.5 V5.5"); line("M4.5 11 V18.5"); line("M19.5 11 V18.5"); line("M4.5 16.5 H19.5") }
    val Warn = drawn { line("M12 4.5 L20.5 19 H3.5 Z"); line("M12 10 V14"); dot(12f, 16.6f, 1.1f) }
    val Info = drawn { ring(12f, 12f, 8.5f); line("M12 11 V16"); dot(12f, 8f, 1.1f) }
    val Offline = drawn { line("M4 10 A12 12 0 0 1 20 10"); line("M7.2 13.7 A7.5 7.5 0 0 1 16.8 13.7"); dot(12f, 17.5f); line("M5 4 L19 20") }
    val Stick = drawn { ring(12f, 12f, 3.2f); line("M5.5 9 L2.5 12 L5.5 15"); line("M18.5 9 L21.5 12 L18.5 15"); line("M9 5.5 L12 2.5 L15 5.5"); line("M9 18.5 L12 21.5 L15 18.5") }

    // ── Pen ─────────────────────────────────────────────────────────────────────────────────

    private class Pen(private val builder: ImageVector.Builder) {
        private val ink = SolidColor(Color.Black)

        fun line(path: String, width: Float = 2f) {
            builder.addPath(
                pathData = addPathNodes(path),
                stroke = ink,
                strokeLineWidth = width,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }

        fun solid(path: String) {
            builder.addPath(
                pathData = addPathNodes(path),
                fill = ink,
                stroke = ink,
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }

        fun ring(x: Float, y: Float, r: Float) = line(circle(x, y, r))

        fun dot(x: Float, y: Float, r: Float = 1.5f) {
            builder.addPath(pathData = addPathNodes(circle(x, y, r)), fill = ink)
        }

        private fun circle(x: Float, y: Float, r: Float) =
            "M$x ${y - r} A$r $r 0 1 0 $x ${y + r} A$r $r 0 1 0 $x ${y - r} Z"
    }

    private fun drawn(draw: Pen.() -> Unit): ImageVector {
        val builder = ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        Pen(builder).draw()
        return builder.build()
    }
}
