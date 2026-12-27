package app.openfilebot.vr.scene

import app.openfilebot.vr.viewing.Anchor
import app.openfilebot.vr.viewing.PadFrame
import app.openfilebot.vr.viewing.Quat
import app.openfilebot.vr.viewing.Vec3
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
import com.meta.spatial.isdk.IsdkSystem
import com.meta.spatial.runtime.ButtonBits
import com.meta.spatial.runtime.PointerEvent
import com.meta.spatial.runtime.PointerEventType
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Controller
import com.meta.spatial.toolkit.ControllerType
import com.meta.spatial.toolkit.PlayerBodyAttachmentSystem
import com.meta.spatial.toolkit.getAbsoluteTransform
import timber.log.Timber

/**
 * Reads both hands, whatever is in them, and reduces them to one [PadFrame].
 *
 * Controllers and tracked hands arrive through the same bits: an index pinch reads as A (right) or, on
 * the left, X in the documentation and Y in a sample, so either is taken. Nothing else a bare hand does
 * counts: a fist or a ring-finger pinch is usually just a hand at rest. Whichever hand did something
 * last is the one that points.
 */
class PadReader(private val activity: AppSystemActivity, private val rig: PaneRig) {

    private class Pointer(val right: Boolean) {
        var active = false
        var buttons = 0
        var origin = Vec3.ZERO
        var direction = Vec3.FORWARD
        var over: Pane? = null
        var tracked = false

        val primary: Boolean get() = buttons and (if (tracked) PINCH else PRIMARY) != 0
        val back: Boolean get() = !tracked && buttons and BACK != 0
        val grip: Boolean get() = !tracked && buttons and GRIP != 0
    }

    private val left = Pointer(right = false)
    private val right = Pointer(right = true)
    private var leading = right

    /** Bare hands lead. A single pinch then means nothing in the dark. */
    var hands = false
        private set

    /** The surface under the leading ray. */
    var over: Pane? = null
        private set

    val rightLeads: Boolean get() = leading.right

    /**
     * What the aim is measured against. It holds still while something is pressed, because dragging
     * the picture turns the very thing the aim would otherwise be measured from.
     */
    private var reference = Quat.IDENTITY

    /** Surfaces the Interaction SDK says are pointed at. It knows about hands, whose ray it draws itself. */
    private val pointed = HashMap<Pane, Int>()
    private var listening = false
    private val observer: (PointerEvent) -> Unit = { event -> if (listening) onPointer(event) }

    fun start() {
        listening = true
        runCatching { activity.systemManager.findSystem<IsdkSystem>().registerObserver(observer) }
            .onFailure { Timber.w(it, "no interaction system: only controller rays are followed") }
    }

    private fun onPointer(event: PointerEvent) {
        val pane = event.hitInfo.entity?.let(rig::paneOf) ?: return
        when (event.type) {
            PointerEventType.Hover.id -> pointed[pane] = (pointed[pane] ?: 0) + 1
            PointerEventType.Unhover.id -> {
                val left = (pointed[pane] ?: 0) - 1
                if (left > 0) pointed[pane] = left else pointed.remove(pane)
            }
            else -> Unit
        }
    }

    fun read(now: Long, anchor: Anchor, head: Vec3): PadFrame {
        val body = activity.systemManager.tryFindSystem<PlayerBodyAttachmentSystem>()?.tryGetLocalPlayerAvatarBody()
        follow(left, body?.leftHand)
        follow(right, body?.rightHand)

        // A surface that went away while it was pointed at never says "unhover".
        pointed.keys.retainAll { rig.takesPresses(it) }

        val doing = listOf(right, left).firstOrNull { it.active && it.buttons != 0 }
        if (doing != null) leading = doing
        if (!leading.active) leading = if (right.active) right else left
        hands = leading.active && leading.tracked

        val both = left.buttons or right.buttons
        val primary = left.primary || right.primary
        if (!primary) reference = anchor.rotation
        over = leading.over ?: pointed.keys.firstOrNull()

        val aim = Anchor(head, reference).anglesOf(aimOf(leading, head))
        return PadFrame(
            timeMs = now,
            primary = primary,
            back = left.back || right.back,
            menu = both and ButtonBits.ButtonMenu != 0,
            grip = left.grip || right.grip,
            stickX = when {
                hands -> 0
                both and SdkByName.stickRight != 0 -> 1
                both and SdkByName.stickLeft != 0 -> -1
                else -> 0
            },
            stickY = when {
                hands -> 0
                both and STICK_UP != 0 -> 1
                both and STICK_DOWN != 0 -> -1
                else -> 0
            },
            overSurface = over != null,
            overScroller = over?.scrolls == true,
            aimYaw = aim.yaw,
            aimPitch = aim.pitch,
        )
    }

    /** A controller is aimed by turning the wrist. A pinching hand is moved, so its place is the aim. */
    private fun aimOf(pointer: Pointer, head: Vec3): Vec3 =
        if (pointer.tracked) (pointer.origin - head).normalized() else pointer.direction

    private fun follow(pointer: Pointer, hand: Entity?) {
        pointer.active = false
        pointer.buttons = 0
        pointer.over = null
        val controller = hand?.tryGetComponent<Controller>() ?: return
        if (!controller.isActive) return
        pointer.active = true
        pointer.buttons = controller.buttonState
        pointer.tracked = controller.type == ControllerType.HAND
        val pose = getAbsoluteTransform(hand)
        val end = pose * Vector3(0f, 0f, REACH)
        pointer.origin = pose.t.toVec()
        pointer.direction = (end.toVec() - pose.t.toVec()).normalized()
        val hit = runCatching { activity.scene.lineSegmentIntersect(pose.t, end)?.entity }.getOrNull()
        pointer.over = hit?.let(rig::paneOf)?.takeIf(rig::takesPresses)
    }

    fun stop() {
        // No sample shows how to take an observer back, so it stays and goes quiet; it dies with the scene.
        listening = false
        pointed.clear()
    }

    private companion object {
        /** Past the farthest surface that takes presses. */
        const val REACH = 7f

        val PRIMARY = ButtonBits.ButtonA or ButtonBits.ButtonX or ButtonBits.ButtonTriggerL or ButtonBits.ButtonTriggerR
        val PINCH = ButtonBits.ButtonA or ButtonBits.ButtonX or ButtonBits.ButtonY
        val BACK = ButtonBits.ButtonB or ButtonBits.ButtonY
        val GRIP = ButtonBits.ButtonSqueezeL or ButtonBits.ButtonSqueezeR
        val STICK_UP = ButtonBits.ButtonThumbLU or ButtonBits.ButtonThumbRU
        val STICK_DOWN = ButtonBits.ButtonThumbLD or ButtonBits.ButtonThumbRD
    }
}
