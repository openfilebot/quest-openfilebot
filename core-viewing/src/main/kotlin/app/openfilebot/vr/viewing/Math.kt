package app.openfilebot.vr.viewing

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The little vector math this app needs, in the headset's own axes: x right, y up, z forward.
 *
 * It exists so that posture and placement can be tested without a headset, and so that no assumption
 * is made about the order the SDK applies Euler angles in. The SDK's types are converted at the edge
 * (`scene/Sdk.kt` in `:app`) and nowhere else.
 */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)

    infix fun dot(o: Vec3): Float = x * o.x + y * o.y + z * o.z

    /** By components: up × forward = right, and forward × right = up. */
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)

    val length: Float get() = sqrt(this dot this)

    fun normalized(fallback: Vec3 = FORWARD): Vec3 {
        val l = length
        return if (l < 1e-6f || !l.isFinite()) fallback else this * (1f / l)
    }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val RIGHT = Vec3(1f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
        val FORWARD = Vec3(0f, 0f, 1f)
    }
}

/** A rotation. Unit length is kept by [normalized] at every place one is built. */
data class Quat(val w: Float, val x: Float, val y: Float, val z: Float) {

    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w,
    )

    operator fun times(v: Vec3): Vec3 {
        val q = Vec3(x, y, z)
        val t = (q cross v) * 2f
        return v + t * w + (q cross t)
    }

    val inverse: Quat get() = Quat(w, -x, -y, -z)

    val forward: Vec3 get() = this * Vec3.FORWARD
    val up: Vec3 get() = this * Vec3.UP
    val right: Vec3 get() = this * Vec3.RIGHT

    infix fun dot(o: Quat): Float = w * o.w + x * o.x + y * o.y + z * o.z

    fun normalized(): Quat {
        val l = sqrt(this dot this)
        return if (l < 1e-6f || !l.isFinite()) IDENTITY else Quat(w / l, x / l, y / l, z / l)
    }

    /** The short way round, [t] of the distance. */
    fun slerp(target: Quat, t: Float): Quat {
        var to = target
        var d = this dot target
        if (d < 0f) {
            to = Quat(-target.w, -target.x, -target.y, -target.z)
            d = -d
        }
        if (d > 0.9995f) {
            return Quat(
                w + (to.w - w) * t,
                x + (to.x - x) * t,
                y + (to.y - y) * t,
                z + (to.z - z) * t,
            ).normalized()
        }
        val angle = acos(d.coerceIn(-1f, 1f))
        val s = sin(angle)
        val a = sin((1f - t) * angle) / s
        val b = sin(t * angle) / s
        return Quat(w * a + to.w * b, x * a + to.x * b, y * a + to.y * b, z * a + to.z * b).normalized()
    }

    /** Degrees between the two orientations. */
    fun degreesTo(o: Quat): Float = 2f * acos(abs(this dot o).coerceIn(0f, 1f)).toDegrees()

    companion object {
        val IDENTITY = Quat(1f, 0f, 0f, 0f)

        /** Positive about [Vec3.UP] turns forward to the right; positive about [Vec3.RIGHT] turns it down. */
        fun about(axis: Vec3, degrees: Float): Quat {
            val half = degrees.toRadians() / 2f
            val a = axis.normalized()
            val s = sin(half)
            return Quat(cos(half), a.x * s, a.y * s, a.z * s)
        }

        /** Turned [yaw] degrees to the right, then raised [pitch] degrees. */
        fun aim(yaw: Float, pitch: Float): Quat = about(Vec3.UP, yaw) * about(Vec3.RIGHT, -pitch)

        /** Facing [forward], with the top as near to [up] as that allows. */
        fun facing(forward: Vec3, up: Vec3 = Vec3.UP): Quat {
            val f = forward.normalized()
            var r = up cross f
            // Facing straight along `up` leaves "right" undefined; any horizontal axis will do.
            if (r.length < 1e-3f) r = (if (abs(f.x) < 0.9f) Vec3.RIGHT else Vec3.FORWARD).let { h -> h - f * (h dot f) }
            r = r.normalized(Vec3.RIGHT)
            return fromAxes(r, f cross r, f)
        }

        fun fromAxes(right: Vec3, up: Vec3, forward: Vec3): Quat {
            val trace = right.x + up.y + forward.z
            return when {
                trace > 0f -> {
                    val s = sqrt(trace + 1f) * 2f
                    Quat(0.25f * s, (up.z - forward.y) / s, (forward.x - right.z) / s, (right.y - up.x) / s)
                }
                right.x > up.y && right.x > forward.z -> {
                    val s = sqrt(1f + right.x - up.y - forward.z) * 2f
                    Quat((up.z - forward.y) / s, 0.25f * s, (up.x + right.y) / s, (forward.x + right.z) / s)
                }
                up.y > forward.z -> {
                    val s = sqrt(1f + up.y - right.x - forward.z) * 2f
                    Quat((forward.x - right.z) / s, (up.x + right.y) / s, 0.25f * s, (forward.y + up.z) / s)
                }
                else -> {
                    val s = sqrt(1f + forward.z - right.x - up.y) * 2f
                    Quat((right.y - up.x) / s, (forward.x + right.z) / s, (forward.y + up.z) / s, 0.25f * s)
                }
            }.normalized()
        }
    }
}

/** Where something is and which way it faces. A surface faces along its own forward, away from the viewer. */
data class Placement(val position: Vec3, val rotation: Quat)

fun Float.toRadians(): Float = this * (PI.toFloat() / 180f)

fun Float.toDegrees(): Float = this * (180f / PI.toFloat())

fun lerp(from: Float, to: Float, t: Float): Float = from + (to - from) * t
