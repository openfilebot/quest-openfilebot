package app.openfilebot.vr.scene

import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import app.openfilebot.vr.viewing.AimMode
import app.openfilebot.vr.viewing.AimRay
import app.openfilebot.vr.viewing.Anchor
import app.openfilebot.vr.viewing.ControllerSample
import app.openfilebot.vr.viewing.FallbackAim
import app.openfilebot.vr.viewing.PadFrame
import app.openfilebot.vr.viewing.PanelHit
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
 *
 * When 6DoF tracking is turned off or lost in a dark room, the controller's 3DoF IMU orientation (or, if
 * none is reported, the viewer's own gaze) takes over aiming and feeds [PanelPointer] directly, while
 * hardware key and motion events back up the button and thumbstick bits.
 */
class PadReader(private val activity: AppSystemActivity, private val rig: PaneRig) {

    private class Pointer(val right: Boolean) {
        var active = false
        var buttons = 0
        var origin = Vec3.ZERO
        var direction = Vec3.FORWARD
        var over: Pane? = null
        var tracked = false
        var sample = ControllerSample()

        val primary: Boolean get() = buttons and (if (tracked) PINCH else PRIMARY) != 0
        val back: Boolean get() = !tracked && buttons and BACK != 0
        val grip: Boolean get() = !tracked && buttons and GRIP != 0
    }

    private val left = Pointer(right = false)
    private val right = Pointer(right = true)
    private var leading = right

    private val fallbackAim = FallbackAim()
    private val panelPointer = PanelPointer(rig)
    private var poseReader: SdkByName.ControllerPoseReader? = null

    /** Bare hands lead. A single pinch then means nothing in the dark. */
    var hands = false
        private set

    /** The surface under the leading ray. */
    var over: Pane? = null
        private set

    val rightLeads: Boolean get() = leading.right

    val aimMode: AimMode get() = fallbackAim.mode

    var aimRay: AimRay = AimRay(Vec3.ZERO, Vec3.FORWARD)
        private set

    var panelHit: PanelHit<Pane>? = null
        private set

    var primaryDown: Boolean = false
        private set

    var anySixDof: Boolean = false
        private set

    var anyController: Boolean = false
        private set

    // Hardware controller fallback, for when OpenXR marks the controller inactive in 3DoF mode.
    private var hwButtons = 0
    private var hwTriggerPrimary = false
    private var hwGrip = false
    private var hwStickX = 0
    private var hwStickY = 0
    private var hwSeen = false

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
        poseReader = SdkByName.controllerPoseReader(activity.scene)
        runCatching {
            val isdk = activity.systemManager.findSystem<IsdkSystem>()
            SdkByName.disableGazeFallback(isdk)
            isdk.registerObserver(observer)
        }.onFailure { Timber.w(it, "no interaction system: only controller rays are followed") }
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

    /** Re-aligns the 3DoF wrist laser with [forward] whenever the viewer re-centres. */
    fun recentre(forward: Quat) {
        val raw = leading.sample.rotation.takeIf { leading.sample.connected && !leading.sample.isHand }
        fallbackAim.recentre(forward, raw, leading.right)
    }

    fun onKeyEvent(event: KeyEvent) {
        if (!isControllerSource(event.source)) return
        val bit = when (event.keyCode) {
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_R2,
            KeyEvent.KEYCODE_DPAD_CENTER,
            -> ButtonBits.ButtonA
            KeyEvent.KEYCODE_BUTTON_X,
            KeyEvent.KEYCODE_BUTTON_L2,
            -> ButtonBits.ButtonX
            KeyEvent.KEYCODE_BUTTON_R1 -> ButtonBits.ButtonSqueezeR
            KeyEvent.KEYCODE_BUTTON_L1 -> ButtonBits.ButtonSqueezeL
            KeyEvent.KEYCODE_BUTTON_B -> ButtonBits.ButtonB
            KeyEvent.KEYCODE_BUTTON_Y -> ButtonBits.ButtonY
            KeyEvent.KEYCODE_BUTTON_START,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_MENU,
            -> ButtonBits.ButtonMenu
            KeyEvent.KEYCODE_DPAD_UP -> ButtonBits.ButtonThumbRU
            KeyEvent.KEYCODE_DPAD_DOWN -> ButtonBits.ButtonThumbRD
            KeyEvent.KEYCODE_DPAD_LEFT -> SdkByName.stickLeft
            KeyEvent.KEYCODE_DPAD_RIGHT -> SdkByName.stickRight
            else -> 0
        }
        if (bit == 0) return
        hwSeen = true
        hwButtons = when (event.action) {
            KeyEvent.ACTION_DOWN -> hwButtons or bit
            KeyEvent.ACTION_UP -> hwButtons and bit.inv()
            else -> hwButtons
        }
    }

    fun onMotionEvent(event: MotionEvent) {
        if (!isControllerSource(event.source)) return
        hwSeen = true
        val lTrig = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_BRAKE))
        val rTrig = maxOf(event.getAxisValue(MotionEvent.AXIS_RTRIGGER), event.getAxisValue(MotionEvent.AXIS_GAS))
        hwTriggerPrimary = lTrig > AXIS_THRESHOLD || rTrig > AXIS_THRESHOLD

        val sx = firstDeflected(
            event.getAxisValue(MotionEvent.AXIS_X),
            event.getAxisValue(MotionEvent.AXIS_Z),
            event.getAxisValue(MotionEvent.AXIS_HAT_X),
        )
        // Android joystick Y is negative when pushed up.
        val sy = -firstDeflected(
            event.getAxisValue(MotionEvent.AXIS_Y),
            event.getAxisValue(MotionEvent.AXIS_RZ),
            event.getAxisValue(MotionEvent.AXIS_HAT_Y),
        )
        hwStickX = when {
            sx > AXIS_THRESHOLD -> 1
            sx < -AXIS_THRESHOLD -> -1
            else -> 0
        }
        hwStickY = when {
            sy > AXIS_THRESHOLD -> 1
            sy < -AXIS_THRESHOLD -> -1
            else -> 0
        }
    }

    fun clearFallback(nowMs: Long = SystemClock.uptimeMillis()) {
        hwButtons = 0
        hwTriggerPrimary = false
        hwGrip = false
        hwStickX = 0
        hwStickY = 0
        panelPointer.releaseAll(nowMs)
        panelHit = null
        primaryDown = false
    }

    fun read(
        now: Long,
        deltaMs: Float,
        focused: Boolean,
        anchor: Anchor,
        headPosition: Vec3,
        headRotation: Quat,
    ): PadFrame {
        val body = activity.systemManager.tryFindSystem<PlayerBodyAttachmentSystem>()?.tryGetLocalPlayerAvatarBody()
        follow(left, body?.leftHand)
        follow(right, body?.rightHand)

        // If hardware events arrived while neither OpenXR hand marked itself active, keep the right hand awake.
        if (!left.active && !right.active && hwSeen) {
            right.active = true
            right.sample = ControllerSample(connected = true, buttons = hwButtons)
        }

        anySixDof = listOf(left.sample, right.sample).any {
            it.connected && (it.isHand || (it.positionTracked && it.orientationValid))
        }
        anyController = (left.sample.connected && !left.sample.isHand) ||
            (right.sample.connected && !right.sample.isHand) || hwSeen

        // A surface that went away while it was pointed at never says "unhover".
        pointed.keys.retainAll { rig.takesPresses(it) }

        val doing = listOf(right, left).firstOrNull { it.active && it.buttons != 0 }
        if (doing != null) leading = doing
        if (!leading.active) leading = if (right.active) right else left
        hands = leading.active && leading.tracked

        val both = left.buttons or right.buttons or (if (hands) 0 else hwButtons)
        val primary = left.primary || right.primary || (!hands && (hwTriggerPrimary || (hwButtons and PRIMARY != 0)))
        val back = left.back || right.back || (!hands && (hwButtons and BACK != 0))
        val grip = left.grip || right.grip || (!hands && hwGrip)
        val stickX = when {
            hands -> 0
            both and SdkByName.stickRight != 0 -> 1
            both and SdkByName.stickLeft != 0 -> -1
            else -> hwStickX
        }
        val stickY = when {
            hands -> 0
            both and STICK_UP != 0 -> 1
            both and STICK_DOWN != 0 -> -1
            else -> hwStickY
        }

        aimRay = fallbackAim.resolve(
            nowMs = now,
            headPosition = headPosition,
            headRotation = headRotation,
            anchorRotation = anchor.rotation,
            sample = leading.sample,
            rightHand = leading.right,
        )
        primaryDown = primary && focused

        val aimVector: Vec3
        if (fallbackAim.mode == AimMode.SIX_DOF) {
            panelPointer.releaseAll(now)
            panelHit = null
            over = leading.over ?: pointed.keys.firstOrNull()
            aimVector = aimOf(leading, headPosition)
        } else {
            panelHit = panelPointer.update(
                nowMs = now,
                deltaMs = deltaMs,
                active = focused,
                ray = aimRay,
                primary = primary && focused,
                stickX = if (focused) stickX else 0,
                stickY = if (focused) stickY else 0,
            )
            over = panelHit?.id
            aimVector = aimRay.direction
        }

        if (!primary) reference = anchor.rotation
        val aim = Anchor(headPosition, reference).anglesOf(aimVector)
        return PadFrame(
            timeMs = now,
            primary = primary,
            back = back,
            menu = both and ButtonBits.ButtonMenu != 0,
            grip = grip,
            stickX = stickX,
            stickY = stickY,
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
        pointer.tracked = false
        pointer.sample = ControllerSample()

        val controller = hand?.tryGetComponent<Controller>()
        val rawPose = poseReader?.read(leftHand = !pointer.right)
        val transformPose = hand?.let { runCatching { getAbsoluteTransform(it) }.getOrNull() }

        val isHand = controller?.type == ControllerType.HAND && controller.isActive
        val buttons = controller?.buttonState ?: 0
        val hasRawPose = rawPose != null && (rawPose.locationValid || rawPose.orientationValid)
        val connected = controller?.isActive == true || buttons != 0 || hasRawPose
        if (!connected) return

        val pose = when {
            isHand -> transformPose
            hasRawPose -> rawPose?.pose ?: transformPose
            else -> transformPose
        }
        val position = pose?.t?.toVec() ?: Vec3.ZERO
        val rotation = pose?.q?.toQuat()?.normalized() ?: Quat.IDENTITY

        val posValid = when {
            isHand -> transformPose != null && position != Vec3.ZERO
            rawPose != null -> rawPose.locationValid
            else -> controller?.isActive == true && transformPose != null && position != Vec3.ZERO
        }
        val posTracked = when {
            isHand -> posValid
            rawPose != null -> rawPose.locationTracked
            else -> posValid
        }
        val rotValid = when {
            isHand -> posValid
            rawPose != null -> rawPose.orientationValid
            else -> false
        }

        pointer.active = true
        pointer.buttons = buttons
        pointer.tracked = isHand
        pointer.sample = ControllerSample(
            connected = true,
            isHand = isHand,
            position = position,
            rotation = rotation,
            positionValid = posValid,
            positionTracked = posTracked,
            orientationValid = rotValid,
            buttons = buttons,
        )

        if (transformPose != null && (isHand || posValid)) {
            val end = transformPose * Vector3(0f, 0f, REACH)
            pointer.origin = transformPose.t.toVec()
            pointer.direction = (end.toVec() - transformPose.t.toVec()).normalized()
            val hit = runCatching { activity.scene.lineSegmentIntersect(transformPose.t, end)?.entity }.getOrNull()
            pointer.over = hit?.let(rig::paneOf)?.takeIf(rig::takesPresses)
        } else {
            pointer.origin = position
            pointer.direction = rotation.forward
        }
    }

    fun stop() {
        // No sample shows how to take an observer back, so it stays and goes quiet; it dies with the scene.
        listening = false
        pointed.clear()
        clearFallback()
    }

    private fun isControllerSource(source: Int): Boolean =
        (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
            (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK

    private fun firstDeflected(vararg values: Float): Float =
        values.firstOrNull { kotlin.math.abs(it) > AXIS_THRESHOLD } ?: 0f

    private companion object {
        /** Past the farthest surface that takes presses. */
        const val REACH = 7f
        const val AXIS_THRESHOLD = 0.45f

        val PRIMARY = ButtonBits.ButtonA or ButtonBits.ButtonX or ButtonBits.ButtonTriggerL or ButtonBits.ButtonTriggerR
        val PINCH = ButtonBits.ButtonA or ButtonBits.ButtonX or ButtonBits.ButtonY
        val BACK = ButtonBits.ButtonB or ButtonBits.ButtonY
        val GRIP = ButtonBits.ButtonSqueezeL or ButtonBits.ButtonSqueezeR
        val STICK_UP = ButtonBits.ButtonThumbLU or ButtonBits.ButtonThumbRU
        val STICK_DOWN = ButtonBits.ButtonThumbLD or ButtonBits.ButtonThumbRD
    }
}
