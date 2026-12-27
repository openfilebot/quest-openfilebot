package app.openfilebot.vr.viewing

import kotlin.math.PI

/** Linear-ish red, green, blue, 0 to 1. */
data class Rgb(val r: Float, val g: Float, val b: Float) {
    operator fun plus(o: Rgb) = Rgb(r + o.r, g + o.g, b + o.b)
    operator fun times(s: Float) = Rgb(r * s, g * s, b * s)
    fun towards(o: Rgb, t: Float) = Rgb(lerp(r, o.r, t), lerp(g, o.g, t), lerp(b, o.b, t))
    fun clamped() = Rgb(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f))

    /** The largest channel difference: whether a repaint would be visible. */
    fun distance(o: Rgb): Float =
        maxOf(kotlin.math.abs(r - o.r), kotlin.math.abs(g - o.g), kotlin.math.abs(b - o.b))

    companion object {
        val BLACK = Rgb(0f, 0f, 0f)
    }
}

/** The screen as a source of light, in the room's own metres. It shines back towards the seats. */
data class LightScreen(val centre: Vec3, val width: Float, val height: Float)

/**
 * How a film lights a room.
 *
 * For a point on a wall, how much of the screen it sees decides how bright it gets, and which third
 * of the screen it sees most of decides whose colour. That never changes while the room stands, so
 * it is worked out once. What changes is three colours.
 */
object RoomLight {
    const val ZONES = 3
    private const val ACROSS = 3 // samples per zone
    private const val DOWN = 4

    /**
     * Light arriving at [point], facing [normal], from the left, centre and right of the screen, as
     * a share of what a surface pressed against the screen would get.
     */
    fun fromScreen(point: Vec3, normal: Vec3, screen: LightScreen): FloatArray {
        val out = FloatArray(ZONES)
        val towardsSeats = Vec3(0f, 0f, -1f)
        val cell = (screen.width / (ZONES * ACROSS)) * (screen.height / DOWN)
        for (zone in 0 until ZONES) {
            var sum = 0f
            for (i in 0 until ACROSS) for (j in 0 until DOWN) {
                val u = (zone * ACROSS + i + 0.5f) / (ZONES * ACROSS) - 0.5f
                val v = (j + 0.5f) / DOWN - 0.5f
                val source = screen.centre + Vec3(u * screen.width, v * screen.height, 0f)
                val path = point - source
                val distance = path.length.coerceAtLeast(0.35f)
                val along = path * (1f / distance)
                val leaving = along dot towardsSeats
                val arriving = -(along dot normal)
                if (leaving > 0f && arriving > 0f) sum += leaving * arriving * cell / (PI.toFloat() * distance * distance)
            }
            out[zone] = sum
        }
        return out
    }

    /** The colour a patch shows: its share of each third of the film, plus the house lights. */
    fun colourOf(shares: FloatArray, zones: List<Rgb>, filmStrength: Float, house: Rgb, houseShare: Float): Rgb {
        var colour = house * houseShare
        for (i in shares.indices) colour += (zones.getOrNull(i) ?: Rgb.BLACK) * (shares[i] * filmStrength)
        return colour.clamped()
    }
}
