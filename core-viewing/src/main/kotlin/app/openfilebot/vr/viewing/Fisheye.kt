package app.openfilebot.vr.viewing

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The triangles of a surface to be drawn. */
class MeshPlan(val positions: FloatArray, val normals: FloatArray, val uvs: FloatArray, val indices: IntArray) {
    val vertexCount: Int get() = positions.size / 3
}

/**
 * A picture still as a fisheye lens drew it, put back where the lens saw it.
 *
 * The lens draws a circle that touches the four sides of its frame. The middle is straight ahead, and
 * every step outwards is the same number of degrees further round. Most VR180 files were redrawn from
 * this into the rectangle the headset's own 180° shape expects. These were not, and in that shape all
 * but the middle of them is bent.
 *
 * Real lenses stray a little from even steps, each in its own way. That is not corrected.
 */
object Fisheye {
    /** The lenses to choose from, in degrees from edge to edge. */
    val LENSES = listOf(180, 190, 200, 220)

    /** What "fisheye" means when nothing else is said. */
    const val USUAL = 180

    /** Outside this it is some other number, and not how much a lens saw. */
    val POSSIBLE = 120..240

    private const val RINGS = 64
    private const val SPOKES = 128

    /** Stops just short of the circle's rim, which is ragged and touches the other eye's picture. */
    private const val INSIDE_THE_RIM = 0.99f

    /**
     * The inside of a ball of [radius] metres, as far round as the lens saw, in the viewer's own axes.
     *
     * @param firstEyeOf the layout of a 3D film whose first eye is to be seen by both. In every other
     * case [Stereo.MONO]: the dome then shows a whole picture, and for 3D the headset takes that to
     * mean the whole of each eye's half.
     */
    fun dome(lensDegrees: Int, radius: Float, firstEyeOf: Stereo = Stereo.MONO): MeshPlan {
        val reach = lensDegrees.coerceIn(POSSIBLE) / 2f
        val wide = if (firstEyeOf == Stereo.SIDE_BY_SIDE) 0.5f else 1f
        val tall = if (firstEyeOf == Stereo.TOP_BOTTOM) 0.5f else 1f
        val across = SPOKES + 1
        val count = across * (RINGS + 1)
        val positions = FloatArray(count * 3)
        val normals = FloatArray(count * 3)
        val uvs = FloatArray(count * 2)
        for (j in 0..RINGS) {
            // 0 in the middle of the picture, 1 on the rim of its circle.
            val out = INSIDE_THE_RIM * j / RINGS
            val angle = (reach * out).toRadians()
            for (i in 0..SPOKES) {
                val turn = 2f * PI.toFloat() * i / SPOKES
                val k = j * across + i
                positions[k * 3] = radius * sin(angle) * cos(turn)
                positions[k * 3 + 1] = radius * sin(angle) * sin(turn)
                positions[k * 3 + 2] = radius * cos(angle)
                for (axis in 0..2) normals[k * 3 + axis] = -positions[k * 3 + axis] / radius
                // Up in the world is down in the numbers: v is counted from the top of the picture.
                uvs[k * 2] = wide * (0.5f + 0.5f * out * cos(turn))
                uvs[k * 2 + 1] = tall * (0.5f - 0.5f * out * sin(turn))
            }
        }
        val indices = IntArray(RINGS * SPOKES * 6)
        var n = 0
        for (j in 0 until RINGS) for (i in 0 until SPOKES) {
            val a = j * across + i
            val b = a + 1
            val c = a + across
            val d = c + 1
            indices[n++] = a; indices[n++] = c; indices[n++] = d
            indices[n++] = a; indices[n++] = d; indices[n++] = b
        }
        return MeshPlan(positions, normals, uvs, indices)
    }
}
