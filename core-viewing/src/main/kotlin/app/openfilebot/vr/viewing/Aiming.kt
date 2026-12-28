package app.openfilebot.vr.viewing

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/** How the viewer points at things right now. */
enum class AimMode {
    /** Full 6DoF hand or controller tracking: the headset's own ray drives every surface. */
    SIX_DOF,

    /** Tracking is off or the room is dark, so only the controller's IMU turn is known. */
    WRIST_3DOF,

    /** No controller pose at all: looking aims, and the controller's buttons and stick act. */
    HEAD_GAZE,
}

/** A ray in world metres, with [direction] unit-length. */
data class AimRay(val origin: Vec3, val direction: Vec3)

/** Where a surface sits in the world, for testing a ray against it. */
data class PanelSurfaceSpec<Id>(
    val id: Id,
    val placement: Placement,
    /** World width and height in metres (arc width when [bent] is true). */
    val size: Size2,
    val bent: Boolean = false,
    /** Cylinder radius in world metres when [bent] is true. */
    val radius: Float = 0f,
)

/**
 * Where a ray met a surface.
 *
 * [u] and [v] run from 0 to 1 in Android view coordinates: (0, 0) is top-left, (1, 1) is bottom-right.
 * [normal] points from the surface back towards the viewer.
 */
data class PanelHit<Id>(
    val id: Id,
    val u: Float,
    val v: Float,
    val distance: Float,
    val point: Vec3,
    val normal: Vec3,
)

/** What the headset reported for one controller this frame. */
data class ControllerSample(
    val connected: Boolean = false,
    val isHand: Boolean = false,
    val position: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val positionValid: Boolean = false,
    val positionTracked: Boolean = false,
    val orientationValid: Boolean = false,
    val buttons: Int = 0,
)

/**
 * Settles two questions before anything is placed:
 * 1. Has the headset delivered a real head pose yet (including a 3DoF one whose position stays at zero)?
 * 2. Is 6DoF room tracking alive, or are we in the dark / with tracking turned off?
 */
class TrackingJudge(
    /** Wait at most this long for an untouched (0,0,0) + identity pose to move before accepting it as 3DoF. */
    private val startupWaitMs: Long = 250L,
    /** How long 6DoF tracking may drop before room passthrough yields to the dark. */
    private val lostAfterMs: Long = 500L,
) {
    private var firstSeenAt = -1L
    private var poseAccepted = false
    private var lastHeadPos: Vec3? = null
    private var lastHeadRot: Quat? = null
    private var frozenRotFrames = 0
    private var lastSixDofAt = -1L

    var roomTracked: Boolean = true
        private set

    /** True once the viewer pose is safe to place the world from, even if `position` is (0, 0, 0) in 3DoF. */
    fun acceptViewerPose(nowMs: Long, position: Vec3, rawRotation: Quat): Boolean {
        if (!position.isFinite || !rawRotation.isValidRotation) return false
        if (poseAccepted) return true
        if (firstSeenAt < 0L) firstSeenAt = nowMs
        val untouched = position == Vec3.ZERO &&
            rawRotation.w == 1f && rawRotation.x == 0f && rawRotation.y == 0f && rawRotation.z == 0f
        if (!untouched || nowMs - firstSeenAt >= startupWaitMs) {
            poseAccepted = true
            return true
        }
        return false
    }

    /** Updates [roomTracked] from the head pose and whatever the hands/controllers report. */
    fun update(
        nowMs: Long,
        headPosition: Vec3,
        headRotation: Quat,
        anyHandOrControllerSixDof: Boolean,
        anyControllerConnected: Boolean,
    ): Boolean {
        val prevPos = lastHeadPos
        val prevRot = lastHeadRot
        lastHeadPos = headPosition
        lastHeadRot = headRotation

        val movedPos = prevPos != null && (headPosition - prevPos).length > 1e-5f
        val movedRot = prevRot != null && headRotation.degreesTo(prevRot) > 0.12f
        if (movedRot && !movedPos) {
            frozenRotFrames = (frozenRotFrames + 1).coerceAtMost(1_000)
        } else if (movedPos) {
            frozenRotFrames = 0
        }

        // In LOCAL_FLOOR a 6DoF head sits well above y = 0; stuck near (0, 0, 0) means no floor / 3DoF space.
        val nearZeroOrigin = headPosition.length < 0.22f
        val headTranslating = !nearZeroOrigin && frozenRotFrames < 35

        if (anyHandOrControllerSixDof || (!anyControllerConnected && headTranslating && movedPos)) {
            lastSixDofAt = nowMs
        }

        roomTracked = when {
            anyHandOrControllerSixDof -> true
            nearZeroOrigin -> false
            frozenRotFrames >= 35 -> false
            anyControllerConnected -> lastSixDofAt >= 0L && nowMs - lastSixDofAt <= lostAfterMs
            lastSixDofAt >= 0L -> true
            else -> headPosition.length >= 0.35f
        }
        return roomTracked
    }
}

/**
 * Turns a controller with no 6DoF position (or no pose at all) into a steady pointer ray.
 *
 * When the controller still reports its 3DoF IMU orientation, an arm model places the ray comfortably
 * below and to the side of the head, and [recentre] lines its forward direction up with the viewer's
 * front (including straight up at the ceiling when lying flat in bed). When no orientation is reported
 * either, the viewer's own gaze aims the ray.
 */
class FallbackAim {
    private var calibratedRight: Boolean? = null
    private var calibration: Quat = Quat.IDENTITY
    private var hasCalibration = false
    private var lastRawOrientation: Quat? = null
    private var sawTransformSpin = false

    var mode: AimMode = AimMode.SIX_DOF
        private set

    /**
     * Lines the 3DoF controller up with [forward] (usually the anchor or head orientation).
     * Sitting or standing, only horizontal yaw is shifted so gravity pitch stays true to the wrist.
     * Lying back looking at the ceiling, the whole resting angle of the hand maps to [forward].
     */
    fun recentre(forward: Quat, rawController: Quat?, rightHand: Boolean) {
        if (rawController == null || !rawController.isValidRotation) {
            hasCalibration = false
            return
        }
        calibration = alignmentBetween(forward.normalized(), rawController.normalized())
        calibratedRight = rightHand
        hasCalibration = true
    }

    fun resolve(
        nowMs: Long,
        headPosition: Vec3,
        headRotation: Quat,
        anchorRotation: Quat,
        sample: ControllerSample,
        rightHand: Boolean,
    ): AimRay {
        if (!sample.connected) {
            lastRawOrientation = null
            sawTransformSpin = false
        }
        if (sample.connected && sample.isHand && sample.positionValid) {
            mode = AimMode.SIX_DOF
            val dir = (sample.position - headPosition).normalized(headRotation.forward)
            return AimRay(sample.position, dir)
        }

        val reasonableDistance = (sample.position - headPosition).length <= MAX_ARM_METRES
        val sixDof = sample.connected && sample.positionValid && sample.orientationValid &&
            (sample.positionTracked || (sample.position != Vec3.ZERO && reasonableDistance))
        if (sixDof) {
            mode = AimMode.SIX_DOF
            hasCalibration = false
            return AimRay(sample.position, sample.rotation.normalized().forward)
        }

        // Track whether an unmarked transform rotation is actually alive rather than a frozen startup quaternion.
        val raw = sample.rotation.normalized()
        val prevRaw = lastRawOrientation
        if (sample.connected) {
            if (prevRaw != null && raw.degreesTo(prevRaw) > 0.04f) sawTransformSpin = true
            if (prevRaw == null || raw.degreesTo(prevRaw) > 0.04f) lastRawOrientation = raw
        }
        val hasWrist = sample.connected && !sample.isHand && (sample.orientationValid || sawTransformSpin)

        if (hasWrist) {
            mode = AimMode.WRIST_3DOF
            if (!hasCalibration || calibratedRight != rightHand) {
                recentre(anchorRotation, raw, rightHand)
            }
            val aimed = (calibration * raw).normalized()
            val side = if (rightHand) SHOULDER_SIDE else -SHOULDER_SIDE
            val shoulder = headPosition + headRotation * Vec3(side, SHOULDER_DROP, SHOULDER_FORWARD)
            val origin = shoulder + aimed.forward * ELBOW_REACH
            return AimRay(origin, aimed.forward)
        }

        mode = AimMode.HEAD_GAZE
        return AimRay(headPosition, headRotation.forward)
    }

    companion object {
        private const val MAX_ARM_METRES = 1.75f
        private const val SHOULDER_SIDE = 0.16f
        private const val SHOULDER_DROP = -0.22f
        private const val SHOULDER_FORWARD = 0.12f
        private const val ELBOW_REACH = 0.08f
        private const val CEILING_VERTICAL = 0.85f

        internal fun alignmentBetween(target: Quat, rawController: Quat): Quat {
            val tf = target.forward
            val rf = rawController.forward
            // Reclined past ~58° (e.g. lying in bed looking at the ceiling) or holding the controller straight up:
            // map the hand's full resting orientation onto target so the arm can rest comfortably on the chest.
            if (abs(tf.y) > CEILING_VERTICAL || abs(rf.y) > 0.96f) {
                return (target * rawController.inverse).normalized()
            }
            val targetYaw = atan2(tf.x, tf.z).toDegrees()
            val rawYaw = atan2(rf.x, rf.z).toDegrees()
            return Quat.about(Vec3.UP, targetYaw - rawYaw).normalized()
        }
    }
}

/**
 * Stabilizes clicks and holds on scrollable VR surfaces so a tiny wrist twitch while pulling the
 * trigger does not get mistaken for a scroll drag and cancel the press.
 */
class PressStabilizer(private val unlockDegrees: Float = 1.6f) {
    private var lockedU = 0f
    private var lockedV = 0f
    private var unlocked = false
    private var active = false

    fun reset() {
        active = false
        unlocked = false
    }

    /** Returns stabilized `(u, v)` while [down] is true on a panel [wideDegrees] by [tallDegrees]. */
    fun filter(down: Boolean, u: Float, v: Float, wideDegrees: Float, tallDegrees: Float): Pair<Float, Float> {
        val cu = u.coerceIn(0f, 1f)
        val cv = v.coerceIn(0f, 1f)
        if (!down) {
            reset()
            return cu to cv
        }
        if (!active) {
            active = true
            unlocked = false
            lockedU = cu
            lockedV = cv
            return cu to cv
        }
        if (!unlocked) {
            val degX = (cu - lockedU) * wideDegrees.coerceAtLeast(1f)
            val degY = (cv - lockedV) * tallDegrees.coerceAtLeast(1f)
            if (hypot(degX, degY) < unlockDegrees) return lockedU to lockedV
            unlocked = true
        }
        return cu to cv
    }
}

/** Analytical ray intersection against flat quad and curved cylindrical UI panels. */
object PanelRays {
    private const val MIN_DISTANCE = 0.05f

    /** Nearest surface hit by [ray], or null when it misses all of [surfaces]. */
    fun <Id> nearestHit(ray: AimRay, surfaces: Iterable<PanelSurfaceSpec<Id>>, maxDistance: Float = 8f): PanelHit<Id>? {
        var best: PanelHit<Id>? = null
        for (surface in surfaces) {
            val hit = intersect(ray, surface, maxDistance) ?: continue
            if (best == null || hit.distance < best.distance) best = hit
        }
        return best
    }

    /**
     * Projects [ray] onto [surface]. When [clampToEdges] is true (used while dragging a slider or
     * timeline after pressing down on the surface), rays that overshoot the border clamp cleanly to 0..1.
     */
    fun <Id> intersect(
        ray: AimRay,
        surface: PanelSurfaceSpec<Id>,
        maxDistance: Float = 8f,
        clampToEdges: Boolean = false,
    ): PanelHit<Id>? {
        val width = surface.size.width
        val height = surface.size.height
        if (width <= 1e-4f || height <= 1e-4f) return null
        return if (surface.bent && surface.radius > 0.1f) {
            intersectCylinder(ray, surface, maxDistance, clampToEdges)
        } else {
            intersectFlat(ray, surface, maxDistance, clampToEdges)
        }
    }

    private fun <Id> intersectFlat(
        ray: AimRay,
        surface: PanelSurfaceSpec<Id>,
        maxDistance: Float,
        clampToEdges: Boolean,
    ): PanelHit<Id>? {
        val rot = surface.placement.rotation
        val inv = rot.inverse
        val relOrigin = inv * (ray.origin - surface.placement.position)
        val relDir = inv * ray.direction
        if (abs(relDir.z) < 1e-5f) return null
        val t = -relOrigin.z / relDir.z
        if (t < MIN_DISTANCE || t > maxDistance) return null

        val hx = relOrigin.x + t * relDir.x
        val hy = relOrigin.y + t * relDir.y
        val rawU = hx / surface.size.width + 0.5f
        val rawV = 0.5f - hy / surface.size.height
        if (!clampToEdges && (rawU !in 0f..1f || rawV !in 0f..1f)) return null

        val u = rawU.coerceIn(0f, 1f)
        val v = rawV.coerceIn(0f, 1f)
        val clampedLocal = Vec3((u - 0.5f) * surface.size.width, (0.5f - v) * surface.size.height, 0f)
        val point = surface.placement.position + rot * clampedLocal
        val normal = if (relOrigin.z <= 0f) -rot.forward else rot.forward
        return PanelHit(surface.id, u, v, t, point, normal)
    }

    private fun <Id> intersectCylinder(
        ray: AimRay,
        surface: PanelSurfaceSpec<Id>,
        maxDistance: Float,
        clampToEdges: Boolean,
    ): PanelHit<Id>? {
        val r = surface.radius
        val halfAngle = (surface.size.width / r) * 0.5f
        if (halfAngle <= 1e-5f) return intersectFlat(ray, surface, maxDistance, clampToEdges)

        val rot = surface.placement.rotation
        val inv = rot.inverse
        val relOrigin = inv * (ray.origin - surface.placement.position)
        val relDir = inv * ray.direction

        // In panel-local space the panel centre sits at (0, 0, 0) and wraps around the vertical axis (0, *, -r).
        val ox = relOrigin.x
        val oz = relOrigin.z + r
        val dx = relDir.x
        val dz = relDir.z

        val a = dx * dx + dz * dz
        if (a < 1e-7f) return null
        val b = 2f * (ox * dx + oz * dz)
        val c = ox * ox + oz * oz - r * r
        val disc = b * b - 4f * a * c
        if (disc < 0f) return null
        val root = sqrt(disc)
        val candidates = floatArrayOf((-b - root) / (2f * a), (-b + root) / (2f * a))

        var bestHit: PanelHit<Id>? = null
        for (t in candidates) {
            if (t < MIN_DISTANCE || t > maxDistance) continue
            val cx = ox + t * dx
            val cz = oz + t * dz
            // Only the front arc of the cylinder (towards +z from the axis) belongs to the panel.
            if (!clampToEdges && cz <= 0f) continue
            val theta = atan2(cx, cz)
            val hy = relOrigin.y + t * relDir.y
            val rawU = theta / (2f * halfAngle) + 0.5f
            val rawV = 0.5f - hy / surface.size.height
            if (!clampToEdges && (rawU !in 0f..1f || rawV !in 0f..1f)) continue

            val u = rawU.coerceIn(0f, 1f)
            val v = rawV.coerceIn(0f, 1f)
            val clampedTheta = (u - 0.5f) * 2f * halfAngle
            val localPoint = Vec3(
                r * kotlin.math.sin(clampedTheta),
                (0.5f - v) * surface.size.height,
                r * kotlin.math.cos(clampedTheta) - r,
            )
            // Inward normal of the cylinder points back towards the axis (0, y, -r).
            val inwardLocal = Vec3(-kotlin.math.sin(clampedTheta), 0f, -kotlin.math.cos(clampedTheta))
            val hit = PanelHit(
                id = surface.id,
                u = u,
                v = v,
                distance = t,
                point = surface.placement.position + rot * localPoint,
                normal = (rot * inwardLocal).normalized(-rot.forward),
            )
            if (bestHit == null || hit.distance < bestHit.distance) bestHit = hit
        }
        return bestHit
    }
}

private val Vec3.isFinite: Boolean
    get() = x.isFinite() && y.isFinite() && z.isFinite()

private val Quat.isValidRotation: Boolean
    get() {
        val lenSq = this dot this
        return w.isFinite() && x.isFinite() && y.isFinite() && z.isFinite() && lenSq > 1e-6f
    }
