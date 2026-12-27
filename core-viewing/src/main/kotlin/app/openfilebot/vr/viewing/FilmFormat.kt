package app.openfilebot.vr.viewing

import kotlin.math.abs

enum class Projection(val label: String) { FLAT("Flat"), DOME_180("180°"), SPHERE_360("360°"), FISHEYE("Fisheye") }

enum class Stereo(val label: String) { MONO("2D"), SIDE_BY_SIDE("3D side by side"), TOP_BOTTOM("3D top and bottom") }

data class FilmFormat(
    val projection: Projection,
    val stereo: Stereo,
    /** [Projection.FISHEYE] only: how many degrees the lens saw, from edge to edge. */
    val lensDegrees: Int = Fisheye.USUAL,
) {
    val isFlat: Boolean get() = projection == Projection.FLAT
    val is3d: Boolean get() = stereo != Stereo.MONO

    /** `180° 3D`, `360°`, `3D`; null for an ordinary film. For fisheye, how far round it goes: `200° 3D`. */
    val badge: String?
        get() {
            val around = when (projection) {
                Projection.FLAT -> null
                Projection.FISHEYE -> "${lensDegrees}°"
                else -> projection.label
            }
            return listOfNotNull(around, "3D".takeIf { is3d }).joinToString(" ").ifEmpty { null }
        }

    companion object {
        val FLAT_2D = FilmFormat(Projection.FLAT, Stereo.MONO)
    }
}

enum class FormatSource { CHOSEN, CONTAINER, NAME, SHAPE, DEFAULT }

/** @property uncertain the guess could easily be wrong, so the theatre offers the alternatives. */
data class FormatGuess(val format: FilmFormat, val source: FormatSource, val uncertain: Boolean = false)

data class FormatEvidence(
    /** The upload's title and, when it has one, its file name. */
    val name: String,
    val width: Int,
    val height: Int,
    val containerStereo: Stereo? = null,
    val containerProjection: Projection? = null,
    /** The file brings a mesh to be drawn on ([SphericalMetadata.isMesh]), so [containerProjection] is a guess. */
    val containerMesh: Boolean = false,
)

/**
 * What a film is, from what it says about itself, then its name, then its shape (requirements §7).
 *
 * A wrong answer ruins the session, and the wrong answers are not equally bad: an ordinary film
 * wrapped around your head is far worse than a sphere shown flat. So whenever the evidence is thin
 * the answer is "flat", marked [FormatGuess.uncertain].
 */
object FormatDetector {

    fun detect(evidence: FormatEvidence): FormatGuess {
        val words = wordsOf(evidence.name)
        val shape = frameAspect(evidence)
        val namedStereo = stereoFromName(words)
        val vr = "vr" in words || namedStereo != null || "3d" in words
        val lens = lensFromName(words, supported = vr || domeShaped(shape))
        val namedProjection = if (lens != null) Projection.FISHEYE else projectionFromName(words, shape, vr)

        if (evidence.containerProjection != null && evidence.containerProjection != Projection.FLAT) {
            val projection = evidence.containerProjection
            val stereo = evidence.containerStereo ?: namedStereo ?: stereoFromShape(projection, shape)
            // "Half a sphere" is all that is read from a container here, so there a lens in the name does not
            // contradict it: it is the rest of the answer.
            if (lens != null && projection == Projection.DOME_180) {
                return FormatGuess(FilmFormat(Projection.FISHEYE, stereo, lens), FormatSource.NAME)
            }
            return FormatGuess(FilmFormat(projection, stereo), FormatSource.CONTAINER, uncertain = evidence.containerMesh)
        }
        if (evidence.containerStereo != null && evidence.containerStereo != Stereo.MONO) {
            return FormatGuess(
                FilmFormat(namedProjection ?: Projection.FLAT, evidence.containerStereo, lens ?: Fisheye.USUAL),
                FormatSource.CONTAINER,
            )
        }
        if (namedProjection != null) {
            val stereo = namedStereo ?: stereoFromShape(namedProjection, shape)
            return FormatGuess(FilmFormat(namedProjection, stereo, lens ?: Fisheye.USUAL), FormatSource.NAME)
        }
        if (namedStereo != null) return FormatGuess(FilmFormat(Projection.FLAT, namedStereo), FormatSource.NAME)

        val says3d = "3d" in words
        fromShape(evidence, shape)?.let { return it }
        if (says3d) {
            // "3D" and an ordinary frame: nearly always two squeezed halves, but not certainly.
            return FormatGuess(FilmFormat(Projection.FLAT, Stereo.SIDE_BY_SIDE), FormatSource.NAME, uncertain = true)
        }
        return FormatGuess(FilmFormat.FLAT_2D, FormatSource.DEFAULT, uncertain = couldBeSphere(evidence, shape))
    }

    /** Width over height of what one eye sees, for a flat film. */
    fun displayAspect(width: Int, height: Int, pixelRatio: Float, stereo: Stereo): Float {
        if (width <= 0 || height <= 0) return 16f / 9f
        val frame = width * (if (pixelRatio > 0f) pixelRatio else 1f) / height
        return when (stereo) {
            Stereo.MONO -> frame
            // Two full pictures side by side make a very wide frame; two squeezed ones do not.
            Stereo.SIDE_BY_SIDE -> if (frame >= FULL_SBS_ASPECT) frame / 2f else frame
            Stereo.TOP_BOTTOM -> if (frame <= FULL_TB_ASPECT) frame * 2f else frame
        }
    }

    // ── Name ────────────────────────────────────────────────────────────────────────────────

    internal fun wordsOf(name: String): Set<String> =
        name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()

    private fun stereoFromName(words: Set<String>): Stereo? {
        if (words.any { it in SBS_WORDS }) return Stereo.SIDE_BY_SIDE
        if (words.any { it in TB_WORDS }) return Stereo.TOP_BOTTOM
        // These are also ordinary words or initials ("ou" is French for "or"), so they only count
        // next to something that says the file is not an ordinary film.
        if (words.any { it in COMPANIONS || LENS_TAG.matches(it) }) {
            if ("lr" in words || "rl" in words) return Stereo.SIDE_BY_SIDE
            if ("ou" in words || "tb" in words || "bt" in words) return Stereo.TOP_BOTTOM
        }
        return null
    }

    private fun projectionFromName(words: Set<String>, shape: Float, vr: Boolean): Projection? {
        if (words.any { it in DOME_WORDS }) return Projection.DOME_180
        if (words.any { it in SPHERE_WORDS }) return Projection.SPHERE_360
        // A bare number needs support, or "180 Degrees South" would be bent into a dome.
        if ("180" in words && (vr || domeShaped(shape))) return Projection.DOME_180
        if ("360" in words && (vr || near(shape, 2f) || near(shape, 1f) || near(shape, 4f))) return Projection.SPHERE_360
        return null
    }

    /**
     * How many degrees the lens saw, when the name says the picture is still as a fisheye lens drew it.
     * Null when it does not say so.
     */
    private fun lensFromName(words: Set<String>, supported: Boolean): Int? {
        val tagged = words.firstNotNullOfOrNull { word ->
            LENS_TAG.matchEntire(word)?.groupValues?.get(1)?.toInt()?.takeIf { it in Fisheye.POSSIBLE }
        }
        if (tagged != null) return tagged
        // The rest are also a film's title and a lens people review, so like a bare "180" they need support.
        if (!supported && words.none { it in DOME_WORDS }) return null
        // A 360° camera draws two circles as well, but front and back. As left and right they would hurt.
        if ("360" in words || words.any { it in SPHERE_WORDS }) return null
        return when {
            "rf52" in words -> 190
            "fisheye" in words -> Fisheye.LENSES.lastOrNull { it.toString() in words } ?: Fisheye.USUAL
            else -> null
        }
    }

    // ── Shape ───────────────────────────────────────────────────────────────────────────────

    private fun fromShape(evidence: FormatEvidence, shape: Float): FormatGuess? = when {
        near(shape, 32f / 9f) -> FormatGuess(FilmFormat(Projection.FLAT, Stereo.SIDE_BY_SIDE), FormatSource.SHAPE)
        near(shape, 8f / 9f) -> FormatGuess(FilmFormat(Projection.FLAT, Stereo.TOP_BOTTOM), FormatSource.SHAPE)
        near(shape, 2f) && evidence.width >= DOME_WIDTH ->
            FormatGuess(FilmFormat(Projection.DOME_180, Stereo.SIDE_BY_SIDE), FormatSource.SHAPE, uncertain = true)
        near(shape, 1f) && evidence.width >= SPHERE_3D_WIDTH ->
            FormatGuess(FilmFormat(Projection.SPHERE_360, Stereo.TOP_BOTTOM), FormatSource.SHAPE, uncertain = true)
        else -> null
    }

    private fun stereoFromShape(projection: Projection, shape: Float): Stereo = if (shape <= 0f) Stereo.MONO else when (projection) {
        Projection.FLAT -> Stereo.MONO
        Projection.DOME_180, Projection.FISHEYE -> when {
            shape >= 1.6f -> Stereo.SIDE_BY_SIDE
            shape <= 0.7f -> Stereo.TOP_BOTTOM
            else -> Stereo.MONO
        }
        Projection.SPHERE_360 -> when {
            shape <= 1.2f -> Stereo.TOP_BOTTOM
            shape >= 3.5f -> Stereo.SIDE_BY_SIDE
            else -> Stereo.MONO
        }
    }

    /** 2:1 at these widths is as likely a sphere as a film shot in 2:1. */
    private fun couldBeSphere(evidence: FormatEvidence, shape: Float): Boolean =
        near(shape, 2f) && evidence.width >= MAYBE_SPHERE_WIDTH

    /** One square picture, or two of them. */
    private fun domeShaped(shape: Float): Boolean = near(shape, 1f) || near(shape, 2f) || near(shape, 0.5f)

    private fun frameAspect(evidence: FormatEvidence): Float =
        if (evidence.width > 0 && evidence.height > 0) evidence.width.toFloat() / evidence.height else 0f

    private fun near(value: Float, target: Float): Boolean = abs(value - target) <= target * 0.02f

    private const val FULL_SBS_ASPECT = 2.6f
    private const val FULL_TB_ASPECT = 1.2f
    private const val DOME_WIDTH = 5120
    private const val SPHERE_3D_WIDTH = 3840
    private const val MAYBE_SPHERE_WIDTH = 2880

    private val SBS_WORDS = setOf("sbs", "hsbs", "fsbs", "halfsbs", "fullsbs", "sidebyside", "3dh", "lrf", "180lr", "180sbs", "360sbs", "360lr")
    private val TB_WORDS = setOf("htb", "ftb", "hou", "fou", "halfou", "halftb", "topbottom", "overunder", "3dv", "180tb", "360tb", "360ou")
    private val DOME_WORDS = setOf("vr180", "180x180", "180vr", "180lr", "180sbs", "180tb", "180mono", "mono180")
    private val SPHERE_WORDS = setOf("vr360", "360x180", "360vr", "360tb", "360ou", "360sbs", "360lr", "360mono", "mono360", "equirectangular", "equirect")
    private val COMPANIONS = setOf("3d", "180", "360", "vr", "vr180", "vr360", "180x180", "360x180", "half", "full", "stereo", "stereoscopic")

    /** `FISHEYE190`, `MKX200`, `MKX220`, `VRCA220`: the lens and what it saw, as VR players write it. */
    private val LENS_TAG = Regex("(?:fisheye|mkx|vrca)([0-9]{3})")
}

/**
 * The part of a file's spherical metadata that matters here: half a sphere or all of it.
 *
 * MP4 carries an `equi` box with how much of each edge is missing, as 0.32 fixed point; a VR180 file
 * is a sphere missing a quarter on each side. Matroska carries the same numbers without the box.
 * A mesh (`mshp`) is how YouTube writes VR180.
 */
object SphericalMetadata {

    fun projectionOf(data: ByteArray?): Projection? {
        if (data == null || data.isEmpty()) return null
        if (isMesh(data)) return Projection.DOME_180
        if (indexOf(data, "cbmp") >= 0) return Projection.SPHERE_360
        val at = indexOf(data, "equi")
        val bounds = when {
            at >= 0 -> at + 8 // the name, then version and flags
            data.size == 20 -> 4
            data.size == 16 -> 0
            else -> return Projection.SPHERE_360
        }
        if (bounds + 16 > data.size) return Projection.SPHERE_360
        val missing = u32(data, bounds + 8) + u32(data, bounds + 12)
        return if (missing > 0.4 * FULL_TURN) Projection.DOME_180 else Projection.SPHERE_360
    }

    /**
     * Whether the file brings its own mesh to be drawn on. The mesh is not read here, and one use for it is
     * a picture straight from a fisheye lens, so what such a file is stays a guess.
     */
    fun isMesh(data: ByteArray?): Boolean = data != null && indexOf(data, "mshp") >= 0

    private fun indexOf(data: ByteArray, name: String): Int {
        val wanted = name.toByteArray(Charsets.US_ASCII)
        for (i in 0..data.size - wanted.size) {
            if (wanted.indices.all { data[i + it] == wanted[it] }) return i
        }
        return -1
    }

    private fun u32(data: ByteArray, at: Int): Long =
        (0 until 4).fold(0L) { acc, i -> (acc shl 8) or (data[at + i].toLong() and 0xFF) }

    private const val FULL_TURN = 4294967296.0
}
