package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AimingTest {

    private fun assertNear(expected: Vec3, actual: Vec3, within: Float = 1e-3f) =
        assertTrue((expected - actual).length < within, "expected $expected but was $actual")

    @Test
    fun `a 3DoF viewer pose at zero position is accepted as soon as its rotation is real`() {
        val judge = TrackingJudge(startupWaitMs = 250L)
        // Uninitialized zero quaternion is never a pose.
        assertFalse(judge.acceptViewerPose(0L, Vec3.ZERO, Quat(0f, 0f, 0f, 0f)))
        // Real 3DoF IMU orientation at (0, 0, 0) is accepted immediately on frame 1.
        assertTrue(judge.acceptViewerPose(10L, Vec3.ZERO, Quat.aim(3f, -1f)))
    }

    @Test
    fun `an untouched identity pose at zero waits briefly then unlocks for level 3DoF`() {
        val judge = TrackingJudge(startupWaitMs = 250L)
        assertFalse(judge.acceptViewerPose(100L, Vec3.ZERO, Quat.IDENTITY))
        assertFalse(judge.acceptViewerPose(300L, Vec3.ZERO, Quat.IDENTITY))
        assertTrue(judge.acceptViewerPose(360L, Vec3.ZERO, Quat.IDENTITY))
    }

    @Test
    fun `room tracking turns off in 3DoF and comes back when 6DoF returns`() {
        val judge = TrackingJudge(lostAfterMs = 500L)
        // Starts in 3DoF at origin with a controller that has no 6DoF position.
        assertFalse(
            judge.update(
                nowMs = 0L,
                headPosition = Vec3.ZERO,
                headRotation = Quat.aim(10f, 0f),
                anyHandOrControllerSixDof = false,
                anyControllerConnected = true,
            ),
        )
        // Lights come on: 6DoF tracking arrives.
        assertTrue(
            judge.update(
                nowMs = 100L,
                headPosition = Vec3(0f, 1.3f, 0f),
                headRotation = Quat.aim(10f, 0f),
                anyHandOrControllerSixDof = true,
                anyControllerConnected = true,
            ),
        )
        // Lights go out: brief grace period, then room tracking yields to the dark.
        assertTrue(
            judge.update(
                nowMs = 400L,
                headPosition = Vec3(0f, 1.3f, 0f),
                headRotation = Quat.aim(12f, 0f),
                anyHandOrControllerSixDof = false,
                anyControllerConnected = true,
            ),
        )
        assertFalse(
            judge.update(
                nowMs = 700L,
                headPosition = Vec3(0f, 1.3f, 0f),
                headRotation = Quat.aim(15f, 0f),
                anyHandOrControllerSixDof = false,
                anyControllerConnected = true,
            ),
        )
    }

    @Test
    fun `3DoF wrist orientation calibrates its yaw to forward and keeps wrist pitch`() {
        val aim = FallbackAim()
        val anchorRot = Quat.aim(30f, 0f)
        // Controller woke up on the nightstand facing -110° yaw, pitched up +12°.
        val rawController = Quat.aim(-110f, 12f)
        val ray = aim.resolve(
            nowMs = 100L,
            headPosition = Vec3.ZERO,
            headRotation = anchorRot,
            anchorRotation = anchorRot,
            sample = ControllerSample(
                connected = true,
                rotation = rawController,
                positionValid = false,
                orientationValid = true,
            ),
            rightHand = true,
        )
        assertEquals(AimMode.WRIST_3DOF, aim.mode)
        val angles = Anchor(Vec3.ZERO, anchorRot).anglesOf(ray.direction)
        assertEquals(0f, angles.yaw, 0.3f)
        assertEquals(12f, angles.pitch, 0.3f)

        // Turning the wrist 18° right moves the ray 18° right.
        val turned = aim.resolve(
            nowMs = 120L,
            headPosition = Vec3.ZERO,
            headRotation = anchorRot,
            anchorRotation = anchorRot,
            sample = ControllerSample(
                connected = true,
                rotation = Quat.aim(-92f, 12f),
                positionValid = false,
                orientationValid = true,
            ),
            rightHand = true,
        )
        val turnedAngles = Anchor(Vec3.ZERO, anchorRot).anglesOf(turned.direction)
        assertEquals(18f, turnedAngles.yaw, 0.3f)
    }

    @Test
    fun `recentring while lying flat in bed aims a resting controller at the ceiling`() {
        val aim = FallbackAim()
        val ceiling = Quat.aim(0f, 88f)
        // Hand resting comfortably on the chest at +25° pitch.
        val restingHand = Quat.aim(40f, 25f)
        aim.recentre(ceiling, restingHand, rightHand = true)
        val ray = aim.resolve(
            nowMs = 200L,
            headPosition = Vec3.ZERO,
            headRotation = ceiling,
            anchorRotation = ceiling,
            sample = ControllerSample(
                connected = true,
                rotation = restingHand,
                positionValid = false,
                orientationValid = true,
            ),
            rightHand = true,
        )
        assertEquals(AimMode.WRIST_3DOF, aim.mode)
        assertNear(ceiling.forward, ray.direction, within = 1e-2f)
    }

    @Test
    fun `head gaze takes over when the controller has no orientation pose at all`() {
        val aim = FallbackAim()
        val headRot = Quat.aim(-22f, 14f)
        val ray = aim.resolve(
            nowMs = 500L,
            headPosition = Vec3(0f, 1.2f, 0f),
            headRotation = headRot,
            anchorRotation = Quat.IDENTITY,
            sample = ControllerSample(connected = true, positionValid = false, orientationValid = false),
            rightHand = true,
        )
        assertEquals(AimMode.HEAD_GAZE, aim.mode)
        assertNear(Vec3(0f, 1.2f, 0f), ray.origin)
        assertNear(headRot.forward, ray.direction)
    }

    @Test
    fun `an unmarked 3DoF transform rotation stays in wrist mode even while held still`() {
        val aim = FallbackAim()
        val first = Quat.aim(10f, 0f)
        val second = Quat.aim(12f, 0f)
        aim.resolve(0L, Vec3.ZERO, Quat.IDENTITY, Quat.IDENTITY, ControllerSample(connected = true, rotation = first), rightHand = true)
        aim.resolve(20L, Vec3.ZERO, Quat.IDENTITY, Quat.IDENTITY, ControllerSample(connected = true, rotation = second), rightHand = true)
        assertEquals(AimMode.WRIST_3DOF, aim.mode)

        // Held completely still for 60 seconds: stays in wrist mode instead of jumping to head gaze.
        aim.resolve(60_000L, Vec3.ZERO, Quat.IDENTITY, Quat.IDENTITY, ControllerSample(connected = true, rotation = second), rightHand = true)
        assertEquals(AimMode.WRIST_3DOF, aim.mode)
    }

    @Test
    fun `flat panel ray hits map cleanly to Android view coordinates and clamp while dragging`() {
        val anchor = Anchor(Vec3.ZERO, Quat.IDENTITY)
        val card = PanelSurfaceSpec(
            id = "card",
            placement = anchor.place(0f, 0f, 2f),
            size = Size2(2f, 1f),
            bent = false,
        )
        val center = PanelRays.intersect(AimRay(Vec3.ZERO, Vec3.FORWARD), card)
        assertNotNull(center)
        assertEquals(0.5f, center!!.u, 1e-3f)
        assertEquals(0.5f, center.v, 1e-3f)
        assertEquals(2f, center.distance, 1e-3f)

        // Aiming right (+x) and up (+y) lands towards u > 0.5 and v < 0.5 (top-right in Android view coordinates).
        val topRight = PanelRays.intersect(AimRay(Vec3.ZERO, Vec3(0.5f, 0.25f, 2f).normalized()), card)
        assertNotNull(topRight)
        assertEquals(0.75f, topRight!!.u, 1e-3f)
        assertEquals(0.25f, topRight.v, 1e-3f)

        // Outside the edge misses normally, but clamps to 1.0 when scrubbing a slider.
        val pastRight = AimRay(Vec3.ZERO, Vec3(3f, 0f, 2f).normalized())
        assertNull(PanelRays.intersect(pastRight, card, clampToEdges = false))
        val clamped = PanelRays.intersect(pastRight, card, clampToEdges = true)
        assertNotNull(clamped)
        assertEquals(1f, clamped!!.u, 1e-3f)
    }

    @Test
    fun `curved wing ray hits follow the cylinder arc and a nearer card wins over the wall behind it`() {
        val anchor = Anchor(Vec3.ZERO, Quat.IDENTITY)
        val distance = 1.6f
        val wall = PanelSurfaceSpec(
            id = "wall",
            placement = anchor.place(0f, 0f, distance),
            size = Size2(Sizes.arcWidth(44f, distance), Sizes.flatWidth(30f, distance)),
            bent = true,
            radius = distance,
        )
        // Turning 11° right is halfway from the centre (0°) to the right edge (+22°), so u = 0.75.
        val quarterRight = PanelRays.intersect(AimRay(Vec3.ZERO, Quat.aim(11f, 0f).forward), wall)
        assertNotNull(quarterRight)
        assertEquals(0.75f, quarterRight!!.u, 1e-3f)
        assertEquals(0.5f, quarterRight.v, 1e-3f)
        assertEquals(distance, quarterRight.distance, 1e-2f)

        // A nearer card in front of the wall takes the hit.
        val card = PanelSurfaceSpec(
            id = "card",
            placement = anchor.place(0f, 0f, 1.25f),
            size = Size2(1.1f, 0.8f),
            bent = false,
        )
        val nearest = PanelRays.nearestHit(AimRay(Vec3.ZERO, Vec3.FORWARD), listOf(wall, card))
        assertEquals("card", nearest?.id)
    }

    @Test
    fun `press stabilizer absorbs small trigger jitter then unlocks for deliberate scrubbing`() {
        val stabilizer = PressStabilizer(unlockDegrees = 1.6f)
        val down = stabilizer.filter(down = true, u = 0.4f, v = 0.5f, wideDegrees = 44f, tallDegrees = 30f)
        assertEquals(0.4f to 0.5f, down)

        // 0.9° vertical twitch while pulling trigger stays locked so LazyVerticalGrid does not cancel the click.
        val twitched = stabilizer.filter(down = true, u = 0.4f, v = 0.5f + 0.9f / 30f, wideDegrees = 44f, tallDegrees = 30f)
        assertEquals(0.4f to 0.5f, twitched)

        // 4° horizontal scrub across the timeline unlocks and follows smoothly.
        val scrubbed = stabilizer.filter(down = true, u = 0.4f + 4f / 44f, v = 0.5f, wideDegrees = 44f, tallDegrees = 30f)
        assertEquals(0.4f + 4f / 44f, scrubbed.first, 1e-4f)
    }
}
