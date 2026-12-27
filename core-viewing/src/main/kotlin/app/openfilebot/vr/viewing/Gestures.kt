package app.openfilebot.vr.viewing

import kotlin.math.hypot

/** One frame of what the hands are doing, already reduced to what the theatre cares about. */
data class PadFrame(
    val timeMs: Long,
    /** A, X, a trigger, or a pinch. */
    val primary: Boolean = false,
    /** B or Y. */
    val back: Boolean = false,
    val menu: Boolean = false,
    val grip: Boolean = false,
    /** -1, 0 or 1. Right and up are positive. */
    val stickX: Int = 0,
    val stickY: Int = 0,
    /** The ray rests on a surface that takes presses itself. */
    val overSurface: Boolean = false,
    /** That surface also scrolls, so the stick belongs to it. The bar does not scroll: skipping still works there. */
    val overScroller: Boolean = false,
    /** Where the ray points, in degrees. Only differences are used. */
    val aimYaw: Float = 0f,
    val aimPitch: Float = 0f,
)

sealed interface Gesture {
    data object Click : Gesture
    data object DoubleClick : Gesture
    data object DragStart : Gesture

    /** Degrees since the last move. */
    data class DragMove(val yaw: Float, val pitch: Float) : Gesture
    data object DragEnd : Gesture

    data object Back : Gesture

    /** Back was held: this way is forward. */
    data object Recentre : Gesture
    data object Menu : Gesture

    data class Stick(val x: Int, val y: Int, val grip: Boolean, val repeat: Boolean) : Gesture
}

data class GestureTiming(
    /** How long a click waits to see whether it is half of a double click. */
    val doubleClickMs: Long = 280,
    /** A press this long is a hold even if nothing has moved. */
    val holdMs: Long = 350,
    /** A press that wanders this far is a drag, however short. */
    val dragDegrees: Float = 1.2f,
    /** A slow click by a shaky hand is still a click. */
    val forgivingMs: Long = 700,
    val forgivingDegrees: Float = 0.8f,
    val recentreMs: Long = 600,
    val stickFirstRepeatMs: Long = 420,
    val stickRepeatMs: Long = 170,
)

/**
 * Turns button states into what the viewer meant.
 *
 * One rule carries most of the weight: a press belongs to whatever it started on, for its whole
 * life. So pressing Pause on the bar can never also be half of a double click on the film, and
 * sliding off a button never becomes a drag of the screen.
 */
class Gestures(private val timing: GestureTiming = GestureTiming()) {

    private enum class Press { NONE, SURFACE, CANDIDATE, DRAGGING, SPENT }

    private var press = Press.NONE
    private var pressedAt = 0L
    private var pressYaw = 0f
    private var pressPitch = 0f
    private var lastYaw = 0f
    private var lastPitch = 0f
    private var wandered = 0f
    private var clickAt: Long? = null

    private var backAt: Long? = null
    private var backSpent = false
    private var menuDown = false

    private var stickX = 0
    private var stickY = 0
    private var stickNextAt = 0L

    fun update(frame: PadFrame): List<Gesture> {
        val out = ArrayList<Gesture>(2)
        primary(frame, out)
        back(frame, out)
        if (frame.menu && !menuDown) out += Gesture.Menu
        menuDown = frame.menu
        stick(frame, out)
        return out
    }

    /** Forgets anything half done: used when input stops being ours (system menu, headset off). */
    fun reset() {
        press = Press.SPENT
        clickAt = null
        backAt = null
        backSpent = true
        stickX = 0
        stickY = 0
    }

    private fun primary(frame: PadFrame, out: MutableList<Gesture>) {
        val waiting = clickAt
        if (waiting != null && press == Press.NONE && !frame.primary && frame.timeMs - waiting >= timing.doubleClickMs) {
            out += Gesture.Click
            clickAt = null
        }
        if (frame.primary) {
            when (press) {
                Press.NONE -> begin(frame, out)
                Press.CANDIDATE -> consider(frame, out)
                Press.DRAGGING -> move(frame, out)
                Press.SURFACE, Press.SPENT -> Unit
            }
        } else {
            release(frame, out)
        }
    }

    private fun begin(frame: PadFrame, out: MutableList<Gesture>) {
        val waiting = clickAt
        clickAt = null
        val soon = waiting != null && frame.timeMs - waiting < timing.doubleClickMs
        // The window closed on the very frame the next press began: the first was a click of its own.
        if (waiting != null && !soon) out += Gesture.Click
        press = when {
            frame.overSurface -> Press.SURFACE
            soon -> {
                out += Gesture.DoubleClick
                Press.SPENT
            }
            else -> Press.CANDIDATE
        }
        pressedAt = frame.timeMs
        pressYaw = frame.aimYaw
        pressPitch = frame.aimPitch
        lastYaw = frame.aimYaw
        lastPitch = frame.aimPitch
        wandered = 0f
    }

    private fun consider(frame: PadFrame, out: MutableList<Gesture>) {
        track(frame)
        if (wandered >= timing.dragDegrees || frame.timeMs - pressedAt >= timing.holdMs) {
            press = Press.DRAGGING
            out += Gesture.DragStart
            move(frame, out)
        }
    }

    private fun move(frame: PadFrame, out: MutableList<Gesture>) {
        track(frame)
        val yaw = turn(lastYaw, frame.aimYaw)
        val pitch = frame.aimPitch - lastPitch
        lastYaw = frame.aimYaw
        lastPitch = frame.aimPitch
        if (yaw != 0f || pitch != 0f) out += Gesture.DragMove(yaw, pitch)
    }

    private fun release(frame: PadFrame, out: MutableList<Gesture>) {
        when (press) {
            Press.CANDIDATE -> clickAt = frame.timeMs
            Press.DRAGGING -> {
                out += Gesture.DragEnd
                val slowClick = wandered < timing.forgivingDegrees && frame.timeMs - pressedAt < timing.forgivingMs
                if (slowClick) clickAt = frame.timeMs
            }
            else -> Unit
        }
        press = Press.NONE
    }

    private fun track(frame: PadFrame) {
        wandered = maxOf(wandered, hypot(turn(pressYaw, frame.aimYaw), frame.aimPitch - pressPitch))
    }

    private fun back(frame: PadFrame, out: MutableList<Gesture>) {
        val since = backAt
        if (frame.back) {
            if (since == null && !backSpent) {
                backAt = frame.timeMs
            } else if (since != null && frame.timeMs - since >= timing.recentreMs) {
                out += Gesture.Recentre
                backAt = null
                backSpent = true
            }
        } else {
            if (since != null) out += Gesture.Back
            backAt = null
            backSpent = false
        }
    }

    private fun stick(frame: PadFrame, out: MutableList<Gesture>) {
        val x = frame.stickX
        // One direction at a time: a thumb pushing sideways always leans up or down a little.
        val y = if (x != 0) 0 else frame.stickY
        if (frame.overScroller || (x == 0 && y == 0)) {
            stickX = 0
            stickY = 0
            return
        }
        if (x != stickX || y != stickY) {
            stickX = x
            stickY = y
            stickNextAt = frame.timeMs + timing.stickFirstRepeatMs
            out += Gesture.Stick(x, y, frame.grip, repeat = false)
        } else if (frame.timeMs >= stickNextAt) {
            stickNextAt = frame.timeMs + timing.stickRepeatMs
            out += Gesture.Stick(x, y, frame.grip, repeat = true)
        }
    }

    /** Degrees from one heading to another, the short way. */
    private fun turn(from: Float, to: Float): Float {
        var d = (to - from) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }
}
