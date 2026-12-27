package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DecodeLimitsTest {

    private val dome3d = FilmFormat(Projection.DOME_180, Stereo.SIDE_BY_SIDE)
    private val dome = FilmFormat(Projection.DOME_180, Stereo.MONO)
    private val sphere = FilmFormat(Projection.SPHERE_360, Stereo.MONO)
    private val sphere3d = FilmFormat(Projection.SPHERE_360, Stereo.TOP_BOTTOM)

    @Test
    fun `the published maximums fit`() {
        assertTrue(DecodeLimits.check(dome, 5760, 5760, 60f).fits)
        assertTrue(DecodeLimits.check(dome3d, 8192, 4096, 60f).fits)
        assertTrue(DecodeLimits.check(dome3d.copy(projection = Projection.FISHEYE), 8192, 4096, 60f).fits)
        assertTrue(DecodeLimits.check(sphere, 8192, 4096, 60f).fits)
        assertTrue(DecodeLimits.check(sphere3d, 5760, 5760, 60f).fits)
        assertTrue(DecodeLimits.check(FilmFormat.FLAT_2D, 7680, 4320, 60f).fits)
        assertTrue(DecodeLimits.check(FilmFormat.FLAT_2D, 3840, 2160, 120f).fits)
    }

    @Test
    fun `past them does not`() {
        assertFalse(DecodeLimits.check(sphere3d, 8192, 8192, 30f).fits)
        assertFalse(DecodeLimits.check(sphere, 11520, 5760, 30f).fits)
        assertFalse(DecodeLimits.check(sphere, 8192, 4096, 120f).fits)
        assertFalse(DecodeLimits.check(FilmFormat.FLAT_2D, 7680, 4320, 120f).fits)
    }

    @Test
    fun `an unknown size is given the benefit of the doubt`() {
        assertTrue(DecodeLimits.check(sphere, 0, 0, 60f).fits)
        assertTrue(DecodeLimits.check(sphere, 7680, 3840, Float.NaN).fits)
    }

    @Test
    fun `the limit can be read aloud`() {
        assertEquals("5760 × 5760 at 60 fps", DecodeLimits.check(dome, 1, 1, 30f).limit)
    }
}

class FrameRateMatchTest {

    @Test
    fun `films get the rate in the requirements`() {
        assertEquals(72f, FrameRateMatch.best(23.976f))
        assertEquals(72f, FrameRateMatch.best(24f))
        assertEquals(90f, FrameRateMatch.best(29.97f))
        assertEquals(90f, FrameRateMatch.best(30f))
        assertEquals(120f, FrameRateMatch.best(59.94f))
        assertEquals(120f, FrameRateMatch.best(60f))
    }

    @Test
    fun `european rates get the nearest smooth one`() {
        assertEquals(72f, FrameRateMatch.best(25f))
        assertEquals(90f, FrameRateMatch.best(50f))
    }

    @Test
    fun `the lowest wins when several are even`() {
        assertEquals(80f, FrameRateMatch.best(40f))
        assertEquals(72f, FrameRateMatch.best(12f))
        assertEquals(60f, FrameRateMatch.best(30f, listOf(120f, 90f, 60f)))
    }

    @Test
    fun `nothing is guessed from nothing`() {
        assertNull(FrameRateMatch.best(0f))
        assertNull(FrameRateMatch.best(-1f))
        assertNull(FrameRateMatch.best(Float.NaN))
        assertNull(FrameRateMatch.best(24f, emptyList()))
    }
}

class SeekRunTest {

    @Test
    fun `quick presses add up from where they began`() {
        val run = SeekRun()
        assertEquals(SeekRun.Step(65_000, 5_000), run.press(0, 60_000, 600_000, 5_000))
        // The player has not caught up; the run does not care.
        assertEquals(SeekRun.Step(70_000, 10_000), run.press(200, 60_300, 600_000, 5_000))
        assertEquals(SeekRun.Step(75_000, 15_000), run.press(400, 65_000, 600_000, 5_000))
        assertEquals(SeekRun.Step(70_000, 10_000), run.press(600, 65_000, 600_000, -5_000))
    }

    @Test
    fun `fifty presses are fifty steps`() {
        val run = SeekRun()
        var last = SeekRun.Step(0, 0)
        repeat(50) { last = run.press(it * 100L, 10_000L + it, 3_600_000, 5_000) }
        assertEquals(SeekRun.Step(260_000, 250_000), last)
    }

    @Test
    fun `a pause starts a new run`() {
        val run = SeekRun()
        run.press(0, 60_000, 600_000, 5_000)
        assertEquals(SeekRun.Step(95_000, 5_000), run.press(5_000, 90_000, 600_000, 5_000))
        run.end()
        assertEquals(SeekRun.Step(15_000, 5_000), run.press(5_010, 10_000, 600_000, 5_000))
    }

    @Test
    fun `it stops at both ends and says how far it really went`() {
        val run = SeekRun()
        assertEquals(SeekRun.Step(0, -3_000), run.press(0, 3_000, 600_000, -10_000))
        run.end()
        assertEquals(SeekRun.Step(599_000, 4_000), run.press(0, 595_000, 600_000, 10_000))
    }

    @Test
    fun `an unknown length has no end`() {
        assertEquals(SeekRun.Step(20_000, 10_000), SeekRun().press(0, 10_000, null, 10_000))
    }
}

class ResumeRuleTest {

    private fun at(position: Long, duration: Long = 3_600_000, watched: Boolean = false) =
        FilmMemory(positionMs = position, durationMs = duration, watched = watched)

    @Test
    fun `it opens three seconds before the place you left`() {
        assertEquals(597_000L, ResumeRule.startAt(at(600_000)))
    }

    @Test
    fun `the first seconds and the last twentieth start from the top`() {
        assertNull(ResumeRule.startAt(null))
        assertNull(ResumeRule.startAt(at(14_000)))
        assertNull(ResumeRule.startAt(at(3_420_000)))
        assertNull(ResumeRule.startAt(at(600_000, watched = true)))
    }

    @Test
    fun `an unknown length still resumes`() {
        assertEquals(597_000L, ResumeRule.startAt(at(600_000, duration = 0)))
        assertNull(ResumeRule.minutesLeft(at(600_000, duration = 0)))
    }

    @Test
    fun `minutes left are rounded up`() {
        assertEquals(50, ResumeRule.minutesLeft(at(600_000)))
        assertEquals(50, ResumeRule.minutesLeft(at(600_500)))
        assertEquals(1, ResumeRule.minutesLeft(at(30_000, duration = 60_000)))
        assertNull(ResumeRule.minutesLeft(at(0)))
    }

    @Test
    fun `watched means the last twentieth`() {
        assertTrue(ResumeRule.isWatched(95_000, 100_000))
        assertFalse(ResumeRule.isWatched(94_999, 100_000))
        assertFalse(ResumeRule.isWatched(1, 0))
    }
}
