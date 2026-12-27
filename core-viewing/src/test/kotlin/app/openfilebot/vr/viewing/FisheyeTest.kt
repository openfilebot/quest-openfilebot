package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot

class FisheyeTest {

    private val lens = 200
    private val radius = 60f
    private val dome = Fisheye.dome(lens, radius)
    private val points = 0 until dome.vertexCount

    private fun at(k: Int) = Vec3(dome.positions[k * 3], dome.positions[k * 3 + 1], dome.positions[k * 3 + 2])
    private fun u(k: Int, mesh: MeshPlan = dome) = mesh.uvs[k * 2]
    private fun v(k: Int, mesh: MeshPlan = dome) = mesh.uvs[k * 2 + 1]

    @Test
    fun `it is a mesh the headset can take`() {
        assertEquals(dome.positions.size, dome.normals.size)
        assertEquals(dome.vertexCount * 2, dome.uvs.size)
        assertEquals(0, dome.indices.size % 3)
        assertTrue(dome.indices.all { it in points })
        assertTrue(points.all { abs(at(it).length - radius) < 0.01f })
    }

    @Test
    fun `straight ahead is the middle of the picture`() {
        assertEquals(Vec3(0f, 0f, radius), at(0))
        assertEquals(0.5f, u(0), 1e-6f)
        assertEquals(0.5f, v(0), 1e-6f)
    }

    @Test
    fun `right is right and up is up`() {
        for (k in points) {
            if (abs(at(k).x) > 1f) assertEquals(at(k).x > 0f, u(k) > 0.5f)
            // v is counted from the top of the picture.
            if (abs(at(k).y) > 1f) assertEquals(at(k).y > 0f, v(k) < 0.5f)
        }
    }

    @Test
    fun `every step out from the middle is as many degrees further round`() {
        for (k in points) {
            val out = hypot(u(k) - 0.5f, v(k) - 0.5f) / 0.5f
            val degrees = acos((at(k).z / radius).coerceIn(-1f, 1f)).toDegrees()
            assertEquals(out * lens / 2f, degrees, 0.1f)
        }
    }

    @Test
    fun `a wide lens sees a little behind you, and the rim is left out`() {
        assertTrue(points.minOf { at(it).z } < 0f)
        // Past 0 or 1 is the other eye's picture.
        assertTrue(dome.uvs.all { it in 0.004f..0.996f })
    }

    @Test
    fun `one eye for both stays in its own half`() {
        val left = Fisheye.dome(lens, radius, Stereo.SIDE_BY_SIDE)
        val upper = Fisheye.dome(lens, radius, Stereo.TOP_BOTTOM)
        for (k in points) {
            assertEquals(u(k) / 2f, u(k, left), 1e-6f)
            assertEquals(v(k), v(k, left), 1e-6f)
            assertEquals(u(k), u(k, upper), 1e-6f)
            assertEquals(v(k) / 2f, v(k, upper), 1e-6f)
        }
    }
}
