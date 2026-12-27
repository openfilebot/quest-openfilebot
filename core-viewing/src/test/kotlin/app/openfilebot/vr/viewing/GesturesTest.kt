package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GesturesTest {

    private val gestures = Gestures()

    /** Runs frames 10 ms apart from [from] until just before [until], and collects what was meant. */
    private fun play(from: Long, until: Long, frame: (Long) -> PadFrame): List<Gesture> =
        (from until until step 10).flatMap { gestures.update(frame(it)) }

    private fun idle(from: Long, until: Long) = play(from, until) { PadFrame(it) }
    private fun hold(from: Long, until: Long) = play(from, until) { PadFrame(it, primary = true) }

    @Test
    fun `a click waits to see whether it is half of two`() {
        assertEquals(emptyList<Gesture>(), hold(0, 100) + idle(100, 370))
        assertEquals(listOf(Gesture.Click), idle(370, 500))
    }

    @Test
    fun `two quick clicks are one double click and nothing else`() {
        val all = hold(0, 80) + idle(80, 200) + hold(200, 280) + idle(280, 1_000)
        assertEquals(listOf(Gesture.DoubleClick), all)
    }

    @Test
    fun `two slow clicks are two clicks`() {
        val all = hold(0, 80) + idle(80, 600) + hold(600, 680) + idle(680, 1_200)
        assertEquals(listOf(Gesture.Click, Gesture.Click), all)
    }

    @Test
    fun `no click is lost when the next press lands as the wait ends`() {
        val all = hold(0, 80) + idle(80, 360) + hold(360, 420) + idle(420, 1_000)
        assertEquals(listOf(Gesture.Click, Gesture.Click), all)
    }

    @Test
    fun `holding and moving drags by what the hand moved`() {
        val all = play(0, 200) { PadFrame(it, primary = true, aimYaw = it / 20f) } + idle(200, 1_000)
        assertEquals(Gesture.DragStart, all.first())
        assertEquals(Gesture.DragEnd, all.last())
        val moved = all.filterIsInstance<Gesture.DragMove>().map { it.yaw }.sum()
        assertEquals(9.5f, moved, 0.01f)
    }

    @Test
    fun `a drag across the back of the room does not spin all the way round`() {
        gestures.update(PadFrame(0, primary = true, aimYaw = 179f))
        val all = gestures.update(PadFrame(10, primary = true, aimYaw = -179f))
        assertEquals(2f, all.filterIsInstance<Gesture.DragMove>().single().yaw, 0.01f)
    }

    @Test
    fun `a slow click with a steady hand is still a click`() {
        val all = hold(0, 500) + idle(500, 1_000)
        assertEquals(listOf(Gesture.DragStart, Gesture.DragEnd, Gesture.Click), all)
    }

    @Test
    fun `a long steady hold is a hold`() {
        val all = hold(0, 1_500) + idle(1_500, 2_500)
        assertEquals(listOf(Gesture.DragStart, Gesture.DragEnd), all)
    }

    @Test
    fun `a press belongs to the surface it began on`() {
        val pressed = play(0, 100) { PadFrame(it, primary = true, overSurface = true) }
        val slidOff = play(100, 600) { PadFrame(it, primary = true, aimYaw = it / 10f) }
        assertEquals(emptyList<Gesture>(), pressed + slidOff + idle(600, 1_200))
    }

    @Test
    fun `pressing a surface after empty space is not a double click`() {
        val all = hold(0, 80) + idle(80, 150) +
            play(150, 230) { PadFrame(it, primary = true, overSurface = true) } + idle(230, 1_000)
        assertEquals(emptyList<Gesture>(), all)
    }

    @Test
    fun `back is a tap and recentre is a hold, never both`() {
        val tap = play(0, 100) { PadFrame(it, back = true) } + idle(100, 300)
        assertEquals(listOf(Gesture.Back), tap)
        val held = play(300, 1_500) { PadFrame(it, back = true) } + idle(1_500, 1_700)
        assertEquals(listOf(Gesture.Recentre), held)
        val again = play(1_700, 1_800) { PadFrame(it, back = true) } + idle(1_800, 1_900)
        assertEquals(listOf(Gesture.Back), again)
    }

    @Test
    fun `menu fires once per press`() {
        assertEquals(listOf(Gesture.Menu), play(0, 500) { PadFrame(it, menu = true) } + idle(500, 600))
    }

    @Test
    fun `the stick fires, waits, then repeats`() {
        val all = play(0, 1_000) { PadFrame(it, stickX = 1) }.map { it as Gesture.Stick }
        assertEquals(false, all.first().repeat)
        assertTrue(all.drop(1).all { it.repeat && it.x == 1 && it.y == 0 })
        // 0, 420, then every 170: 590, 760, 930.
        assertEquals(5, all.size)
    }

    @Test
    fun `sideways wins over a thumb that leans`() {
        val all = play(0, 50) { PadFrame(it, stickX = -1, stickY = 1, grip = true) }
        assertEquals(listOf(Gesture.Stick(-1, 0, grip = true, repeat = false)), all)
    }

    @Test
    fun `a list keeps the stick, the bar does not`() {
        val overList = play(0, 300) { PadFrame(it, stickY = 1, overSurface = true, overScroller = true) }
        assertEquals(emptyList<Gesture>(), overList)
        val overBar = play(300, 350) { PadFrame(it, stickX = 1, overSurface = true) }
        assertEquals(1, overBar.size)
    }

    @Test
    fun `reset forgets a press that never ended here`() {
        hold(0, 200)
        gestures.reset()
        assertEquals(emptyList<Gesture>(), hold(200, 900) + idle(900, 1_500))
        assertEquals(listOf(Gesture.Click), hold(1_500, 1_580) + idle(1_580, 2_000))
    }
}
