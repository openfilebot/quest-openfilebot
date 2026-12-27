package app.openfilebot.vr.viewing

import kotlin.math.atan
import kotlin.math.tan

/**
 * The degree rule: one degree of view is [DP_PER_DEGREE] dp on every surface, whatever its
 * distance, so one type scale and one target size work everywhere.
 */
object Sizes {
    const val DP_PER_DEGREE = 17.3f

    /** Density that makes the rule true for a surface [distance] metres away. */
    fun dpPerMeter(distance: Float): Float = DP_PER_DEGREE * 57.29578f / distance

    /** Width in metres of something [degrees] wide seen square on. */
    fun flatWidth(degrees: Float, distance: Float): Float = 2f * distance * tan(degrees.toRadians() / 2f)

    /** The same for a surface bent around the viewer, which is as long as its arc. */
    fun arcWidth(degrees: Float, distance: Float): Float = distance * degrees.toRadians()

    fun degreesOf(width: Float, distance: Float): Float = 2f * atan(width / (2f * distance)).toDegrees()
}

data class Size2(val width: Float, val height: Float) {
    operator fun times(s: Float) = Size2(width * s, height * s)
    val aspect: Float get() = if (height > 0f) width / height else 1f
}

/** The largest picture of shape [aspect] that fits inside [board]. What is left over stays black. */
fun fitInside(board: Size2, aspect: Float): Size2 {
    val shape = aspect.takeIf { it.isFinite() && it > 0.05f } ?: board.aspect
    return if (shape >= board.aspect) {
        Size2(board.width, board.width / shape)
    } else {
        Size2(board.height * shape, board.height)
    }
}

/** Where you sit. The screen does not change; how much of your view it fills does. */
enum class Seat(val label: String, val screenDegrees: Float) {
    FRONT("Front", 70f),
    MIDDLE("Middle", 55f),
    BACK("Back", 45f),
    ;

    /** Metres from a screen [boardWidth] wide. */
    fun distanceTo(boardWidth: Float): Float = boardWidth / (2f * tan(screenDegrees.toRadians() / 2f))
}

enum class SceneKind(val label: String) {
    CINEMA("Cinema"),
    GRAND("Grand"),
    MOON("Moon"),
    VOID("Void"),
    ;

    val hasRoom: Boolean get() = this != VOID
}

/** A shape forced on the picture, for files that carry the wrong one. */
enum class AspectChoice(val label: String, val ratio: Float?) {
    AS_FILMED("As filmed", null),
    R4_3("4:3", 4f / 3f),
    R3_2("3:2", 3f / 2f),
    R16_9("16:9", 16f / 9f),
    R2_1("2:1", 2f),
    R235("2.35:1", 2.35f),
}
