package app.openfilebot.vr.viewing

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
        val WHITE = Rgb(1f, 1f, 1f)
    }
}
