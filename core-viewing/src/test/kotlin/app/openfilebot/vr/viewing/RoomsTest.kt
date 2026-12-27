package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RoomsTest {

    private val halls = listOf(Hall.CINEMA, Hall.GRAND)

    @Test
    fun `every surface is a mesh the headset can take`() {
        for (scene in SceneKind.entries) for (patch in Rooms.build(scene)) {
            val mesh = patch.mesh
            assertEquals(mesh.positions.size, mesh.normals.size, patch.name)
            assertEquals(mesh.vertexCount * 2, mesh.uvs.size, patch.name)
            assertEquals(0, mesh.indices.size % 3, patch.name)
            assertTrue(mesh.indices.all { it in 0 until mesh.vertexCount }, patch.name)
            assertTrue(mesh.positions.all { it.isFinite() }, patch.name)
            assertTrue(mesh.uvs.all { it in 0f..1f }, patch.name)
        }
    }

    @Test
    fun `light maps are whole and between black and full`() {
        for (scene in SceneKind.entries) for (patch in Rooms.build(scene)) {
            assertEquals(patch.map.width * patch.map.height, patch.map.values.size, patch.name)
            assertTrue(patch.map.values.all { it in 0f..1f }, patch.name)
            assertEquals(RoomLight.ZONES, patch.film.size, patch.name)
            assertTrue(patch.film.all { it.isFinite() && it >= 0f }, patch.name)
        }
    }

    @Test
    fun `nothing is built for the void`() {
        assertTrue(Rooms.build(SceneKind.VOID).isEmpty())
    }

    @Test
    fun `no seat back ever hides the picture`() {
        for (hall in halls) for (seat in Seat.entries) {
            val here = seat.distanceTo(hall.screen.width)
            val eye = hall.eyeAt(here)
            val foot = -hall.screen.height / 2f
            for (row in hall.rows.filter { it < here - 0.5f }) {
                val sightLine = foot + (eye - foot) * row / here
                assertTrue(hall.floorAt(row) + 0.99f < sightLine, "$seat, row at $row")
            }
        }
    }

    @Test
    fun `every seat is inside the hall and looks across, not up`() {
        for (hall in halls) for (seat in Seat.entries) {
            val here = seat.distanceTo(hall.screen.width)
            assertTrue(here < hall.depth - 1f)
            val rise = Sizes.degreesOf(2f * kotlin.math.abs(hall.eyeAt(here)), here) / 2f
            assertTrue(rise < 12f, "$seat looks up or down $rise degrees")
        }
    }

    @Test
    fun `the left of the film lights the left of the ceiling most`() {
        val ceiling = Rooms.build(SceneKind.CINEMA).filter { it.name.startsWith("ceiling") }
        assertEquals(3, ceiling.size)
        assertTrue(ceiling[0].film[0] > ceiling[0].film[2])
        assertTrue(ceiling[2].film[2] > ceiling[2].film[0])
        assertEquals(ceiling[0].film[0], ceiling[2].film[2], 1e-3f)
    }

    @Test
    fun `the board around the film is black whatever happens`() {
        val board = Rooms.build(SceneKind.CINEMA).single { it.name == "board" }
        val white = List(RoomLight.ZONES) { Rgb(1f, 1f, 1f) }
        assertEquals(Rgb.BLACK, RoomLight.colourOf(board.film, white, 10f, Rgb(1f, 1f, 1f), board.house))
    }

    @Test
    fun `you stand on the moon, not in it`() {
        val hall = Hall.MOON
        val ground = Rooms.build(SceneKind.MOON).single { it.name == "ground" }
        val here = Seat.MIDDLE.distanceTo(hall.screen.width)
        val mesh = ground.mesh
        val nearby = (0 until mesh.vertexCount).filter { k ->
            val x = mesh.positions[k * 3]
            val z = mesh.positions[k * 3 + 2] + here
            x * x + z * z < 4f
        }
        assertTrue(nearby.isNotEmpty())
        assertTrue(nearby.all { mesh.positions[it * 3 + 1] < hall.eyeAt(here) - 0.6f })
    }

    @Test
    fun `the sky is the same every night`() {
        val stars = Stars.field(200)
        assertEquals(stars, Stars.field(200))
        assertTrue(stars.all { it.brightness in 0f..1f })
        assertTrue(stars.all { kotlin.math.abs(it.direction.length - 1f) < 1e-3f })
        // All round, not all on one side.
        val middle = stars.fold(Vec3.ZERO) { sum, star -> sum + star.direction } * (1f / stars.size)
        assertTrue(middle.length < 0.15f)
    }
}
