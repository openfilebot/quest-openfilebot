package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SizesTest {

    @Test
    fun `width and angle are each other's inverse`() {
        assertEquals(14.0f, Sizes.flatWidth(70f, 10f), 0.01f)
        assertEquals(55f, Sizes.degreesOf(Sizes.flatWidth(55f, 13.4f), 13.4f), 0.01f)
    }

    @Test
    fun `a dp is the same angle at any distance`() {
        for (distance in listOf(1.12f, 1.25f, 1.6f)) {
            val dpWide = Sizes.arcWidth(1f, distance) * Sizes.dpPerMeter(distance)
            assertEquals(Sizes.DP_PER_DEGREE, dpWide, 0.01f)
        }
    }

    @Test
    fun `seats put a 14 metre screen where the design says`() {
        assertEquals(10.0f, Seat.FRONT.distanceTo(14f), 0.05f)
        assertEquals(13.4f, Seat.MIDDLE.distanceTo(14f), 0.1f)
        assertEquals(16.9f, Seat.BACK.distanceTo(14f), 0.05f)
    }

    @Test
    fun `a picture is fitted inside the board, never cut`() {
        val board = Size2(14f, 7.875f) // 16:9
        val wide = fitInside(board, 2.35f)
        assertEquals(14f, wide.width, 1e-3f)
        assertEquals(5.957f, wide.height, 1e-2f)
        val tall = fitInside(board, 4f / 3f)
        assertEquals(7.875f, tall.height, 1e-3f)
        assertEquals(10.5f, tall.width, 1e-2f)
    }

    @Test
    fun `a shape that makes no sense fills the board`() {
        val board = Size2(16f, 9f)
        assertEquals(board, fitInside(board, Float.NaN))
        assertEquals(board, fitInside(board, 0f))
    }
}
