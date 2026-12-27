package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class AnchorTest {

    private fun assertNear(expected: Vec3, actual: Vec3, within: Float = 1e-3f) =
        assertTrue((expected - actual).length < within, "expected $expected but was $actual")

    private fun assertSameTurn(expected: Quat, actual: Quat) =
        assertTrue(expected.degreesTo(actual) < 0.2f, "expected $expected but was $actual")

    @Test
    fun `yaw turns right and pitch turns up`() {
        assertNear(Vec3.RIGHT, Quat.aim(90f, 0f).forward)
        assertNear(Vec3.UP, Quat.aim(0f, 90f).forward)
        assertNear(Vec3(0f, 0f, -1f), Quat.aim(180f, 0f).forward)
    }

    @Test
    fun `the axes keep their handedness`() {
        assertNear(Vec3.RIGHT, Vec3.UP cross Vec3.FORWARD)
        assertNear(Vec3.UP, Vec3.FORWARD cross Vec3.RIGHT)
    }

    @Test
    fun `a rotation survives being taken apart into axes`() {
        for (yaw in listOf(-170f, -90f, 0f, 45f, 179f)) for (pitch in listOf(-80f, 0f, 30f, 89f)) {
            val q = Quat.aim(yaw, pitch) * Quat.about(Vec3.FORWARD, 25f)
            assertSameTurn(q, Quat.fromAxes(q.right, q.up, q.forward))
        }
    }

    @Test
    fun `facing points where it is told and keeps its head up`() {
        val direction = Vec3(1f, 0.5f, -2f).normalized()
        val q = Quat.facing(direction)
        assertNear(direction, q.forward)
        assertEquals(0f, q.right.y, 1e-4f)
        assertTrue(q.up.y > 0f)
    }

    @Test
    fun `facing straight up still gives a rotation`() {
        val q = Quat.facing(Vec3.UP)
        assertNear(Vec3.UP, q.forward)
        assertEquals(1f, q.right.length, 1e-3f)
        assertEquals(0f, q.right dot q.forward, 1e-3f)
    }

    @Test
    fun `slerp goes the short way and ends where it should`() {
        val from = Quat.aim(10f, 0f)
        val to = Quat.aim(50f, 0f)
        assertSameTurn(from, from.slerp(to, 0f))
        assertSameTurn(to, from.slerp(to, 1f))
        assertSameTurn(Quat.aim(30f, 0f), from.slerp(to, 0.5f))
        val flipped = Quat(-to.w, -to.x, -to.y, -to.z)
        assertSameTurn(Quat.aim(30f, 0f), from.slerp(flipped, 0.5f))
    }

    @Test
    fun `a room stays level when you sit a little crooked`() {
        val head = Quat.aim(40f, 15f) * Quat.about(Vec3.FORWARD, 12f)
        val anchor = Anchor.from(Vec3(0f, 1.2f, 0f), head, AnchorStyle.ROOM)
        assertNear(Vec3.UP, anchor.rotation.up)
        assertEquals(40f, Anchor(Vec3.ZERO, Quat.IDENTITY).anglesOf(anchor.rotation.forward).yaw, 2f)
    }

    @Test
    fun `a room tips with you when you recline`() {
        val head = Quat.aim(0f, 50f)
        val anchor = Anchor.from(Vec3.ZERO, head, AnchorStyle.ROOM)
        assertSameTurn(head, anchor.rotation)
    }

    @Test
    fun `lying on your back puts the picture on the ceiling`() {
        val head = Quat.aim(0f, 90f)
        val anchor = Anchor.from(Vec3(0f, 0.5f, 0f), head, AnchorStyle.ROOM)
        assertNear(Vec3(0f, 2.5f, 0f), anchor.place(0f, 0f, 2f).position)
    }

    @Test
    fun `lying on your side keeps the picture upright for you`() {
        val head = Quat.about(Vec3.FORWARD, 85f)
        val anchor = Anchor.from(Vec3.ZERO, head, AnchorStyle.EXACT)
        assertSameTurn(head, anchor.rotation)
    }

    @Test
    fun `a slight lean is not meant`() {
        val head = Quat.aim(20f, 30f) * Quat.about(Vec3.FORWARD, 5f)
        val anchor = Anchor.from(Vec3.ZERO, head, AnchorStyle.EXACT)
        assertEquals(0f, Anchor.leanOf(anchor.rotation), 0.1f)
        assertNear(head.forward, anchor.rotation.forward)
    }

    @Test
    fun `lean is measured in degrees and has a sign`() {
        assertEquals(30f, abs(Anchor.leanOf(Quat.about(Vec3.FORWARD, 30f))), 0.1f)
        assertEquals(
            -Anchor.leanOf(Quat.about(Vec3.FORWARD, 30f)),
            Anchor.leanOf(Quat.about(Vec3.FORWARD, -30f)),
            0.1f,
        )
    }

    @Test
    fun `placing and measuring agree`() {
        val anchor = Anchor(Vec3(1f, 1.4f, -2f), Quat.aim(130f, 25f))
        for (yaw in listOf(-60f, 0f, 34f)) for (pitch in listOf(-22f, 0f, 40f)) {
            val placed = anchor.place(yaw, pitch, 1.6f)
            assertEquals(1.6f, (placed.position - anchor.position).length, 1e-3f)
            val angles = anchor.anglesOf(placed.position - anchor.position)
            assertEquals(yaw, angles.yaw, 0.05f)
            assertEquals(pitch, angles.pitch, 0.05f)
        }
    }

    @Test
    fun `a surface faces along the line of sight`() {
        val anchor = Anchor(Vec3.ZERO, Quat.aim(-70f, 10f))
        val placed = anchor.place(34f, -8f, 2f)
        assertNear(placed.position.normalized(), placed.rotation.forward)
    }

    @Test
    fun `looking down at the button does not bring the picture down with it`() {
        val opened = Quat.aim(100f, 5f)
        val atTheButton = Quat.aim(108f, -24f)
        assertSameTurn(opened, Anchor.meantBy(opened, atTheButton))
    }

    @Test
    fun `the ceiling can be chosen from the bar`() {
        val opened = Quat.aim(0f, 80f)
        val atTheButton = Quat.aim(0f, 56f)
        val way = Anchor.meantBy(opened, atTheButton)
        assertNear(opened.forward, Anchor.from(Vec3.ZERO, way, AnchorStyle.EXACT).rotation.forward)
    }

    @Test
    fun `turning round or lying down after the bar opened is meant`() {
        val opened = Quat.aim(0f, 0f)
        val behind = Quat.aim(170f, -20f)
        assertSameTurn(behind, Anchor.meantBy(opened, behind))
        val onYourSide = Quat.about(Vec3.FORWARD, 85f)
        assertSameTurn(onYourSide, Anchor.meantBy(opened, onYourSide))
    }

    @Test
    fun `turning the anchor carries everything with it`() {
        val anchor = Anchor(Vec3.ZERO, Quat.IDENTITY)
        assertNear(anchor.place(12f, 0f, 5f).position, anchor.turned(12f, 0f).place(0f, 0f, 5f).position)
        assertNear(anchor.place(0f, -9f, 5f).position, anchor.turned(0f, -9f).place(0f, 0f, 5f).position)
    }
}
