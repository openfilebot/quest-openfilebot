package app.openfilebot.vr.viewing

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FilmMemoryCodecTest {

    private val full = FilmMemory(
        positionMs = 61_000,
        durationMs = 5_400_000,
        watched = true,
        updatedAtMs = 1_800_000_000_000,
        format = FilmFormat(Projection.DOME_180, Stereo.SIDE_BY_SIDE),
        theatre = "abyssal-observatory",
        seat = Seat.BACK,
        sizePercent = 120,
        curved = false,
        aspect = AspectChoice.R235,
        zoomPercent = 115,
        oneEye = true,
        audioTrack = "English · 5.1",
        captionTrack = FilmMemory.CAPTIONS_OFF,
    )

    @Test
    fun `everything chosen comes back`() {
        val films = mapOf("0xabc#1" to full, "plain" to FilmMemory(positionMs = 5, updatedAtMs = 1))
        assertEquals(films, FilmMemoryCodec.decode(FilmMemoryCodec.encode(films)))
    }

    @Test
    fun `the lens of a fisheye film comes back, and one that cannot be is the usual one`() {
        val films = mapOf("a" to FilmMemory(format = FilmFormat(Projection.FISHEYE, Stereo.SIDE_BY_SIDE, lensDegrees = 200)))
        assertEquals(films, FilmMemoryCodec.decode(FilmMemoryCodec.encode(films)))
        val odd = FilmMemoryCodec.decode("""{"v":1,"films":[{"key":"a","proj":"FISHEYE","stereo":"MONO","lens":900}]}""")
        assertEquals(mapOf("a" to FilmMemory(format = FilmFormat(Projection.FISHEYE, Stereo.MONO))), odd)
    }

    @Test
    fun `damage costs nothing but the damaged part`() {
        assertEquals(emptyMap<String, FilmMemory>(), FilmMemoryCodec.decode(""))
        assertEquals(emptyMap<String, FilmMemory>(), FilmMemoryCodec.decode("not json"))
        assertEquals(emptyMap<String, FilmMemory>(), FilmMemoryCodec.decode("""{"v":99,"films":[{"key":"a"}]}"""))
        val mixed = FilmMemoryCodec.decode(
            """{"v":1,"films":[7,{"pos":3},{"key":"a","pos":-4,"scene":"SPACE_STATION","proj":"FLAT"}]}""",
        )
        assertEquals(mapOf("a" to FilmMemory()), mixed)
    }

    @Test
    fun `only the most recent films are kept`() {
        val many = (1..FilmMemoryCodec.MAX_FILMS + 10).associate { "k$it" to FilmMemory(updatedAtMs = it.toLong()) }
        val kept = FilmMemoryCodec.decode(FilmMemoryCodec.encode(many))
        assertEquals(FilmMemoryCodec.MAX_FILMS, kept.size)
        assertTrue("k1" !in kept && "k${FilmMemoryCodec.MAX_FILMS + 10}" in kept)
    }
}

class ViewingPrefsCodecTest {

    @Test
    fun `everything chosen comes back`() {
        val prefs = ViewingPrefs(
            theatre = Theatre.VOID, seat = Seat.FRONT, seatHeight = -2, curved = true, masked = true,
            screenLight = 10, houseLight = 90, continuePlayback = false, autoNext = false,
            preciseSeeking = true, skipSeconds = 30, captionsOn = true, captionSize = CaptionSize.HUGE,
            captionHeight = 3, volume = 140, soundFromScreen = false, refreshRate = 90,
            brightness = 80, contrast = 130, stickChangesVolume = true, barStays = BarStays.UNTIL_DISMISSED,
            stayWithMe = true, clickSounds = false, roomVisible = false, roomDim = 0, guideSeen = true,
        )
        assertEquals(prefs, ViewingPrefsCodec.decode(ViewingPrefsCodec.encode(prefs)))
    }

    @Test
    fun `nothing saved means the defaults`() {
        assertEquals(ViewingPrefs(), ViewingPrefsCodec.decode(null))
        assertEquals(ViewingPrefs(), ViewingPrefsCodec.decode("{"))
        assertEquals(ViewingPrefs(), ViewingPrefsCodec.decode("{}"))
    }

    @Test
    fun `values out of range are brought back`() {
        val odd = ViewingPrefsCodec.decode("""{"volume":900,"skip":7,"rate":144,"scene":"MARS","roomDim":-5}""")
        assertEquals(ViewingPrefs(volume = 150, roomDim = 0), odd)
    }
}
