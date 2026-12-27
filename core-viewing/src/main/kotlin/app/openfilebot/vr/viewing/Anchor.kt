package app.openfilebot.vr.viewing

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/** How closely "forward" follows the head when re-centring. */
enum class AnchorStyle {
    /**
     * For a room. Near level it keeps the floor level and takes only the direction, because a tilted
     * building is unpleasant. Reclined past [Anchor.LEVEL_DEGREES] the whole room tips with you, so
     * a cinema works lying on your back.
     */
    ROOM,

    /** For everything with no floor: exactly the way the head points, ignoring a slight lean. */
    EXACT,
}

/**
 * The origin of everything on show: where the head was, and which way was forward, when the viewer
 * last re-centred. Surfaces are placed from it by angle and distance, so moving it moves them all.
 */
data class Anchor(val position: Vec3, val rotation: Quat) {

    /**
     * A surface [distance] metres away, [yaw] degrees to the right and [pitch] degrees up, turned to
     * face the viewer square on.
     */
    fun place(yaw: Float, pitch: Float, distance: Float): Placement {
        val facing = (rotation * Quat.aim(yaw, pitch)).normalized()
        return Placement(position + facing.forward * distance, facing)
    }

    /** A point given in the anchor's own axes, in metres. */
    fun at(local: Vec3): Vec3 = position + rotation * local

    /** The yaw and pitch, in degrees, of a direction in the world. */
    fun anglesOf(direction: Vec3): Angles {
        val local = (rotation.inverse * direction).normalized()
        return Angles(
            yaw = atan2(local.x, local.z).toDegrees(),
            pitch = asin(local.y.coerceIn(-1f, 1f)).toDegrees(),
        )
    }

    /** Turned by hand: [yaw] right about the viewer's own up, [pitch] up about their right. */
    fun turned(yaw: Float, pitch: Float): Anchor =
        copy(rotation = (rotation * Quat.aim(yaw, pitch)).normalized())

    companion object {
        /** Within this much of level, a room stays level. */
        const val LEVEL_DEGREES = 20f

        /** A head is never held perfectly straight. A lean smaller than this is not meant. */
        const val LEAN_DEGREES = 7f

        /** Looking this close to straight up or down, "level" has no meaning. */
        private const val NEARLY_VERTICAL = 0.9f

        fun from(position: Vec3, head: Quat, style: AnchorStyle): Anchor {
            val forward = head.forward
            if (abs(forward.y) > NEARLY_VERTICAL) return Anchor(position, head.normalized())
            val pitch = asin(forward.y.coerceIn(-1f, 1f)).toDegrees()
            val lean = leanOf(head)
            if (style == AnchorStyle.ROOM && abs(pitch) <= LEVEL_DEGREES && abs(lean) <= LEVEL_DEGREES) {
                return Anchor(position, Quat.facing(Vec3(forward.x, 0f, forward.z)))
            }
            return Anchor(position, if (abs(lean) < LEAN_DEGREES) Quat.facing(forward) else head.normalized())
        }

        /** Reaching for a button turns the head no further than this. */
        const val REACH_DEGREES = 45f

        /**
         * Which way was meant when Re-centre is pressed on the bar. The head has gone down to the
         * button by then, so it is where the viewer was looking when the bar opened, [opened], that
         * counts. Somebody who has turned or lain down since means the way they are now, [head].
         */
        fun meantBy(opened: Quat, head: Quat): Quat = if (opened.degreesTo(head) <= REACH_DEGREES) opened else head

        /** Degrees the head is tipped to one side, relative to level for the way it is looking. */
        internal fun leanOf(head: Quat): Float {
            val forward = head.forward
            val levelRight = (Vec3.UP cross forward).normalized(Vec3.RIGHT)
            val levelUp = forward cross levelRight
            val up = head.up
            return atan2(up dot levelRight, up dot levelUp).toDegrees()
        }
    }
}

data class Angles(val yaw: Float, val pitch: Float)
