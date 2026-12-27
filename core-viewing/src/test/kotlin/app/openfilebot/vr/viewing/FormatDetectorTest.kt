package app.openfilebot.vr.viewing

import app.openfilebot.vr.viewing.Projection.DOME_180
import app.openfilebot.vr.viewing.Projection.FISHEYE
import app.openfilebot.vr.viewing.Projection.FLAT
import app.openfilebot.vr.viewing.Projection.SPHERE_360
import app.openfilebot.vr.viewing.Stereo.MONO
import app.openfilebot.vr.viewing.Stereo.SIDE_BY_SIDE
import app.openfilebot.vr.viewing.Stereo.TOP_BOTTOM
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FormatDetectorTest {

    private fun guess(
        name: String,
        width: Int = 1920,
        height: Int = 1080,
        stereo: Stereo? = null,
        projection: Projection? = null,
    ) = FormatDetector.detect(FormatEvidence(name, width, height, stereo, projection))

    private fun assertFormat(projection: Projection, stereo: Stereo, guess: FormatGuess) =
        assertEquals(FilmFormat(projection, stereo), guess.format)

    @Test
    fun `an ordinary film is flat and certain`() {
        val g = guess("Night Shift")
        assertFormat(FLAT, MONO, g)
        assertFalse(g.uncertain)
        assertFormat(FLAT, MONO, guess("Widescreen", 1920, 800))
        assertFormat(FLAT, MONO, guess("Vertical", 1080, 1920))
        assertFormat(FLAT, MONO, guess("Old", 640, 480))
    }

    @Test
    fun `usual file names say what they are`() {
        assertFormat(FLAT, SIDE_BY_SIDE, guess("Movie.2019.3D.HSBS.1080p.mkv"))
        assertFormat(FLAT, SIDE_BY_SIDE, guess("Movie_FSBS", 3840, 1080))
        assertFormat(FLAT, TOP_BOTTOM, guess("Movie 3D Half-OU"))
        assertFormat(FLAT, TOP_BOTTOM, guess("movie-htb"))
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("dive_180_sbs", 5760, 2880))
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("Dive VR180 LR", 5760, 2880))
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("dive_180x180_3dh", 7680, 3840))
        assertFormat(SPHERE_360, TOP_BOTTOM, guess("city_360_TB", 5760, 5760))
        assertFormat(SPHERE_360, MONO, guess("city 360", 5760, 2880))
        assertFormat(SPHERE_360, MONO, guess("mono360 city", 3840, 1920))
    }

    @Test
    fun `numbers and short words in ordinary titles are left alone`() {
        assertFormat(FLAT, MONO, guess("180 Degrees South"))
        assertFormat(FLAT, MONO, guess("360"))
        assertFormat(FLAT, MONO, guess("Oui ou non"))
        assertFormat(FLAT, MONO, guess("LR Baggs demo"))
        assertFormat(FLAT, MONO, guess("Tuberculosis TB lecture"))
    }

    @Test
    fun `a lens in the name means the picture is still as it drew it`() {
        val lenses = listOf("FISHEYE" to 180, "FISHEYE190" to 190, "RF52" to 190, "MKX200" to 200, "MKX220" to 220, "VRCA220" to 220)
        for ((tag, degrees) in lenses) {
            val g = guess("Reef_$tag.mp4", 7680, 3840)
            assertEquals(FormatGuess(FilmFormat(FISHEYE, SIDE_BY_SIDE, degrees), FormatSource.NAME), g, tag)
        }
        // It says more than "180" does, so it wins.
        assertEquals(FilmFormat(FISHEYE, SIDE_BY_SIDE, 190), guess("Reef_180x180_3dh_LR_FISHEYE190", 8192, 4096).format)
        assertEquals(FilmFormat(FISHEYE, SIDE_BY_SIDE, 200), guess("Reef fisheye 200 180 sbs", 5760, 2880).format)
        assertEquals(FilmFormat(FISHEYE, TOP_BOTTOM, 190), guess("Reef_FISHEYE190_TB", 4096, 4096).format)
        assertEquals(FilmFormat(FISHEYE, MONO, 200), guess("Reef_MKX200", 0, 0).format)
    }

    @Test
    fun `a film about a lens was not filmed through it`() {
        assertFormat(FLAT, MONO, guess("Fisheye"))
        assertFormat(FLAT, MONO, guess("Fisheye ou grand angle"))
        assertFormat(FLAT, MONO, guess("Canon RF52 review", 3840, 2160))
        assertFormat(FLAT, MONO, guess("MKX500 unboxing"))
        // The two circles of a 360° camera are front and back, not left and right.
        assertFormat(SPHERE_360, MONO, guess("dual fisheye 360", 5760, 2880))
    }

    @Test
    fun `a container that says half a sphere leaves room for a lens`() {
        val g = guess("Reef_MKX200", 8192, 4096, SIDE_BY_SIDE, DOME_180)
        assertEquals(FormatGuess(FilmFormat(FISHEYE, SIDE_BY_SIDE, 200), FormatSource.NAME), g)
        assertFormat(SPHERE_360, MONO, guess("Reef_MKX200", 8192, 4096, null, SPHERE_360))
    }

    @Test
    fun `a file that brings its own mesh is asked about`() {
        val evidence = FormatEvidence("Reef", 5760, 2880, SIDE_BY_SIDE, DOME_180)
        assertFalse(FormatDetector.detect(evidence).uncertain)
        val mesh = FormatDetector.detect(evidence.copy(containerMesh = true))
        assertFormat(DOME_180, SIDE_BY_SIDE, mesh)
        assertTrue(mesh.uncertain)
    }

    @Test
    fun `the container is believed before the name`() {
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("trailer", 5760, 2880, SIDE_BY_SIDE, DOME_180))
        assertFormat(SPHERE_360, TOP_BOTTOM, guess("trailer 180 sbs", 5760, 5760, TOP_BOTTOM, SPHERE_360))
        assertFormat(FLAT, SIDE_BY_SIDE, guess("trailer", 1920, 1080, SIDE_BY_SIDE))
        assertEquals(FormatSource.CONTAINER, guess("trailer", 5760, 2880, null, DOME_180).source)
    }

    @Test
    fun `a container that only knows the projection gets its stereo from the shape`() {
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("x", 5760, 2880, null, DOME_180))
        assertFormat(DOME_180, MONO, guess("x", 2880, 2880, null, DOME_180))
        assertFormat(SPHERE_360, MONO, guess("x", 5760, 2880, null, SPHERE_360))
        assertFormat(SPHERE_360, TOP_BOTTOM, guess("x", 5760, 5760, null, SPHERE_360))
    }

    @Test
    fun `shape alone decides only when the shape is unusual`() {
        assertFormat(FLAT, SIDE_BY_SIDE, guess("x", 3840, 1080))
        assertFormat(FLAT, TOP_BOTTOM, guess("x", 1920, 2160))
        val dome = guess("x", 5760, 2880)
        assertFormat(DOME_180, SIDE_BY_SIDE, dome)
        assertTrue(dome.uncertain)
        val sphere = guess("x", 5760, 5760)
        assertFormat(SPHERE_360, TOP_BOTTOM, sphere)
        assertTrue(sphere.uncertain)
    }

    @Test
    fun `a film shot in two to one is shown flat with a question`() {
        val g = guess("x", 3840, 1920)
        assertFormat(FLAT, MONO, g)
        assertTrue(g.uncertain)
        assertFalse(guess("x", 1440, 720).uncertain)
    }

    @Test
    fun `a name is enough before the size is known, and only for what it says`() {
        assertFormat(DOME_180, MONO, guess("Dive VR180", 0, 0))
        assertFormat(DOME_180, SIDE_BY_SIDE, guess("Dive VR180 LR", 0, 0))
        assertFormat(FLAT, MONO, guess("Night Shift", 0, 0))
    }

    @Test
    fun `3D on its own is a guess`() {
        val g = guess("Step Up 3D")
        assertFormat(FLAT, SIDE_BY_SIDE, g)
        assertTrue(g.uncertain)
    }

    @Test
    fun `half and full stereo both come out in the film's true shape`() {
        assertEquals(1.778f, FormatDetector.displayAspect(1920, 1080, 1f, SIDE_BY_SIDE), 0.01f) // half
        assertEquals(1.778f, FormatDetector.displayAspect(3840, 1080, 1f, SIDE_BY_SIDE), 0.01f) // full
        assertEquals(1.778f, FormatDetector.displayAspect(1920, 1080, 1f, TOP_BOTTOM), 0.01f) // half
        assertEquals(1.778f, FormatDetector.displayAspect(1920, 2160, 1f, TOP_BOTTOM), 0.01f) // full
        assertEquals(2.4f, FormatDetector.displayAspect(3840, 1600, 1f, MONO), 0.01f)
        assertEquals(1.778f, FormatDetector.displayAspect(1440, 1080, 4f / 3f, MONO), 0.01f)
        assertEquals(16f / 9f, FormatDetector.displayAspect(0, 0, 1f, MONO), 0.01f)
    }

    @Test
    fun `an ordinary film has no badge`() {
        assertNull(FilmFormat.FLAT_2D.badge)
        assertEquals("3D", FilmFormat(FLAT, SIDE_BY_SIDE).badge)
        assertEquals("180° 3D", FilmFormat(DOME_180, SIDE_BY_SIDE).badge)
        assertEquals("360°", FilmFormat(SPHERE_360, MONO).badge)
        assertEquals("200° 3D", FilmFormat(FISHEYE, SIDE_BY_SIDE, 200).badge)
    }
}

class SphericalMetadataTest {

    private fun u32(value: Long) = ByteArray(4) { i -> (value shr (24 - 8 * i)).toByte() }

    /** `equi`: size, name, version and flags, then top, bottom, left, right. */
    private fun equi(left: Long, right: Long) =
        u32(28) + "equi".toByteArray() + u32(0) + u32(0) + u32(0) + u32(left) + u32(right)

    @Test
    fun `nothing in, nothing out`() {
        assertNull(SphericalMetadata.projectionOf(null))
        assertNull(SphericalMetadata.projectionOf(ByteArray(0)))
    }

    @Test
    fun `a whole sphere has nothing missing`() {
        assertEquals(SPHERE_360, SphericalMetadata.projectionOf(equi(0, 0)))
        assertEquals(SPHERE_360, SphericalMetadata.projectionOf(u32(32) + "proj".toByteArray() + equi(0, 0)))
    }

    @Test
    fun `half a sphere is missing a quarter on each side`() {
        val quarter = 0x40000000L
        assertEquals(DOME_180, SphericalMetadata.projectionOf(equi(quarter, quarter)))
        assertEquals(DOME_180, SphericalMetadata.projectionOf(u32(32) + "proj".toByteArray() + equi(quarter, quarter)))
    }

    @Test
    fun `matroska carries the numbers without the box`() {
        val quarter = 0x40000000L
        assertEquals(DOME_180, SphericalMetadata.projectionOf(u32(0) + u32(0) + u32(0) + u32(quarter) + u32(quarter)))
        assertEquals(SPHERE_360, SphericalMetadata.projectionOf(ByteArray(16)))
    }

    @Test
    fun `a mesh is VR180`() {
        assertEquals(DOME_180, SphericalMetadata.projectionOf(u32(8) + "mshp".toByteArray()))
        assertTrue(SphericalMetadata.isMesh(u32(8) + "mshp".toByteArray()))
        assertFalse(SphericalMetadata.isMesh(equi(0, 0)))
        assertFalse(SphericalMetadata.isMesh(ByteArray(0)))
        assertFalse(SphericalMetadata.isMesh(null))
    }

    @Test
    fun `a short box is still a sphere`() {
        assertEquals(SPHERE_360, SphericalMetadata.projectionOf("equi".toByteArray()))
    }
}
