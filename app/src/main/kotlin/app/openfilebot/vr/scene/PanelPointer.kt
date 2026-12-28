package app.openfilebot.vr.scene

import android.view.InputDevice
import android.view.MotionEvent
import app.openfilebot.vr.viewing.AimRay
import app.openfilebot.vr.viewing.PanelHit
import app.openfilebot.vr.viewing.PanelRays
import app.openfilebot.vr.viewing.PressStabilizer
import kotlin.math.abs

/**
 * Feeds Android hover, touch and scroll events into the Compose surfaces when 6DoF tracking is off
 * and the headset's own interaction ray has stopped reaching them.
 */
class PanelPointer(private val rig: PaneRig) {

    private val stabilizer = PressStabilizer()
    private var hoveredPane: Pane? = null
    private var hoverU = 0.5f
    private var hoverV = 0.5f

    private var lockedPane: Pane? = null
    private var lockedU = 0.5f
    private var lockedV = 0.5f
    private var downTime = 0L
    private var wasPrimary = false

    fun update(
        nowMs: Long,
        deltaMs: Float,
        active: Boolean,
        ray: AimRay,
        primary: Boolean,
        stickX: Int,
        stickY: Int,
    ): PanelHit<Pane>? {
        if (!active) {
            releaseAll(nowMs)
            return null
        }

        val locked = lockedPane
        if (locked != null) {
            val surface = rig.surfaceOf(locked)?.takeIf { rig.isShown(locked) }
            if (surface == null) {
                sendTouch(locked, MotionEvent.ACTION_CANCEL, downTime, nowMs, lockedU, lockedV)
                lockedPane = null
                stabilizer.reset()
            } else {
                val projected = PanelRays.intersect(ray, surface, clampToEdges = true)
                val rawU = projected?.u ?: lockedU
                val rawV = projected?.v ?: lockedV
                val (u, v) = stabilizer.filter(primary, rawU, rawV, locked.wide, locked.tall)
                lockedU = u
                lockedV = v
                if (primary) {
                    sendTouch(locked, MotionEvent.ACTION_MOVE, downTime, nowMs, u, v)
                    wasPrimary = true
                    return projected?.copy(u = u, v = v)
                        ?: PanelHit(locked, u, v, locked.distance, surface.placement.position, -surface.placement.rotation.forward)
                } else {
                    sendTouch(locked, MotionEvent.ACTION_UP, downTime, nowMs, u, v)
                    lockedPane = null
                    stabilizer.reset()
                }
            }
        }

        val hit = PanelRays.nearestHit(ray, rig.pressableSurfaces())
        if (primary && !wasPrimary) {
            wasPrimary = true
            if (hit != null) {
                exitHover(nowMs)
                val pane = hit.id
                lockedPane = pane
                downTime = nowMs
                val (u, v) = stabilizer.filter(true, hit.u, hit.v, pane.wide, pane.tall)
                lockedU = u
                lockedV = v
                sendTouch(pane, MotionEvent.ACTION_DOWN, downTime, nowMs, u, v)
                return hit.copy(u = u, v = v)
            }
            exitHover(nowMs)
            return null
        }

        if (!primary) {
            wasPrimary = false
            updateHover(nowMs, hit)
            if (hit != null && hit.id.scrolls && (stickX != 0 || stickY != 0)) {
                val seconds = (deltaMs / 1_000f).coerceIn(0.001f, 0.1f)
                sendScroll(
                    pane = hit.id,
                    nowMs = nowMs,
                    u = hit.u,
                    v = hit.v,
                    vScroll = stickY * seconds * SCROLL_TICKS_PER_SECOND,
                    hScroll = stickX * seconds * SCROLL_TICKS_PER_SECOND,
                )
            }
        }
        return hit
    }

    fun releaseAll(nowMs: Long) {
        val locked = lockedPane
        if (locked != null) {
            sendTouch(locked, MotionEvent.ACTION_CANCEL, downTime, nowMs, lockedU, lockedV)
            lockedPane = null
        }
        exitHover(nowMs)
        stabilizer.reset()
        wasPrimary = false
    }

    private fun updateHover(nowMs: Long, hit: PanelHit<Pane>?) {
        val next = hit?.id
        if (next != hoveredPane) {
            exitHover(nowMs)
            if (hit != null) {
                hoveredPane = hit.id
                hoverU = hit.u
                hoverV = hit.v
                sendHover(hit.id, MotionEvent.ACTION_HOVER_ENTER, nowMs, hit.u, hit.v)
                sendHover(hit.id, MotionEvent.ACTION_HOVER_MOVE, nowMs, hit.u, hit.v)
            }
        } else if (hit != null && (abs(hit.u - hoverU) > 0.0004f || abs(hit.v - hoverV) > 0.0004f)) {
            hoverU = hit.u
            hoverV = hit.v
            sendHover(hit.id, MotionEvent.ACTION_HOVER_MOVE, nowMs, hit.u, hit.v)
        }
    }

    private fun exitHover(nowMs: Long) {
        val previous = hoveredPane ?: return
        hoveredPane = null
        sendHover(previous, MotionEvent.ACTION_HOVER_EXIT, nowMs, hoverU, hoverV)
    }

    private fun sendTouch(pane: Pane, action: Int, downAt: Long, nowMs: Long, u: Float, v: Float) {
        val (px, py) = pixelsOf(pane, u, v)
        val event = MotionEvent.obtain(downAt.coerceAtLeast(1L), nowMs.coerceAtLeast(1L), action, px, py, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            rig.dispatch(pane, event, isGeneric = false)
        } finally {
            event.recycle()
        }
    }

    private fun sendHover(pane: Pane, action: Int, nowMs: Long, u: Float, v: Float) {
        val (px, py) = pixelsOf(pane, u, v)
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            x = px
            y = py
        })
        val event = MotionEvent.obtain(
            nowMs.coerceAtLeast(1L), nowMs.coerceAtLeast(1L), action,
            1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        try {
            rig.dispatch(pane, event, isGeneric = true)
        } finally {
            event.recycle()
        }
    }

    private fun sendScroll(pane: Pane, nowMs: Long, u: Float, v: Float, vScroll: Float, hScroll: Float) {
        val (px, py) = pixelsOf(pane, u, v)
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_MOUSE
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            x = px
            y = py
            setAxisValue(MotionEvent.AXIS_VSCROLL, vScroll)
            setAxisValue(MotionEvent.AXIS_HSCROLL, hScroll)
        })
        val event = MotionEvent.obtain(
            nowMs.coerceAtLeast(1L), nowMs.coerceAtLeast(1L), MotionEvent.ACTION_SCROLL,
            1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        try {
            rig.dispatch(pane, event, isGeneric = true)
        } finally {
            event.recycle()
        }
    }

    private fun pixelsOf(pane: Pane, u: Float, v: Float): Pair<Float, Float> {
        val (w, h) = rig.pixelSizeOf(pane)
        val px = (u.coerceIn(0f, 1f) * w).coerceIn(0f, (w - 1).coerceAtLeast(1).toFloat())
        val py = (v.coerceIn(0f, 1f) * h).coerceIn(0f, (h - 1).coerceAtLeast(1).toFloat())
        return px to py
    }

    private companion object {
        const val SCROLL_TICKS_PER_SECOND = 14f
    }
}
