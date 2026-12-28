package app.openfilebot.vr.scene

import android.graphics.Color
import app.openfilebot.vr.viewing.AimMode
import app.openfilebot.vr.viewing.AimRay
import app.openfilebot.vr.viewing.PanelHit
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Quat
import app.openfilebot.vr.viewing.Sizes
import app.openfilebot.vr.viewing.Vec3
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.TriangleMesh
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Hittable
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import timber.log.Timber
import java.util.concurrent.CompletableFuture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where the fallback pointer is aiming in the dark when the headset's own 6DoF ray is gone:
 * a small crisp disc on the surface under it, and a faint penlight beam when steered by the wrist.
 *
 * While a film plays with every control put away, nothing is drawn at all.
 */
class AimMark(private val activity: AppSystemActivity) {

    private class Piece(val entity: Entity, val material: SceneMaterial) {
        var shown = false
        var colour: Vector4? = null
    }

    private var dot: Piece? = null
    private var beam: Piece? = null
    private var broken = false

    fun show(
        mode: AimMode,
        uiActive: Boolean,
        ray: AimRay,
        hit: PanelHit<Pane>?,
        pressed: Boolean,
        veil: Float,
    ) {
        val showAnything = !broken && mode != AimMode.SIX_DOF && (uiActive || hit != null) && veil > 0.02f
        if (!showAnything) {
            hide(dot)
            hide(beam)
            return
        }
        ensureBuilt()

        val dotPiece = dot
        if (dotPiece != null) {
            val distance = hit?.distance ?: IDLE_DISTANCE
            val point = if (hit != null) {
                hit.point + hit.normal * SURFACE_LIFT
            } else {
                ray.origin + ray.direction * distance
            }
            val facing = if (hit != null) Quat.facing(-hit.normal) else Quat.facing(ray.direction)
            val degrees = if (hit != null) (if (pressed) 0.44f else 0.52f) else 0.36f
            val diameter = Sizes.flatWidth(degrees, distance).coerceAtLeast(0.004f)
            dotPiece.entity.setComponent(Transform(Placement(point, facing).toPose()))
            dotPiece.entity.setComponent(Scale(Vector3(diameter, diameter, 1f)))
            val shade = when {
                pressed -> Vector4(AMBER_R * veil, AMBER_G * veil, AMBER_B * veil, 1f)
                hit != null -> Vector4(PAPER_R * veil, PAPER_G * veil, PAPER_B * veil, 1f)
                else -> Vector4(PAPER_R * 0.55f * veil, PAPER_G * 0.55f * veil, PAPER_B * 0.55f * veil, 1f)
            }
            tint(dotPiece, shade)
            setVisible(dotPiece, true)
        }

        val beamPiece = beam
        val showBeam = mode == AimMode.WRIST_3DOF
        if (beamPiece != null) {
            if (!showBeam) {
                hide(beamPiece)
            } else {
                val endDistance = (hit?.distance ?: IDLE_DISTANCE).coerceIn(BEAM_START + 0.08f, BEAM_MAX)
                val length = endDistance - BEAM_START
                val start = ray.origin + ray.direction * BEAM_START
                beamPiece.entity.setComponent(Transform(Placement(start, Quat.facing(ray.direction)).toPose()))
                beamPiece.entity.setComponent(Scale(Vector3(BEAM_THICK, BEAM_THICK, length)))
                val glow = (if (pressed) 0.42f else 0.24f) * veil
                val shade = if (pressed) {
                    Vector4(AMBER_R * glow, AMBER_G * glow, AMBER_B * glow, 1f)
                } else {
                    Vector4(PAPER_R * glow, PAPER_G * glow, PAPER_B * glow, 1f)
                }
                tint(beamPiece, shade)
                setVisible(beamPiece, true)
            }
        }
    }

    private fun ensureBuilt() {
        if (dot != null || broken) return
        runCatching {
            dot = makeDisc()
            beam = makeBeam()
        }.onFailure {
            broken = true
            Timber.w(it, "the dark-room pointer could not be drawn")
        }
    }

    private fun makeDisc(): Piece {
        val material = unlitMaterial()
        val vertices = DISC_SIDES + 1
        val positions = FloatArray(vertices * 3)
        val normals = FloatArray(vertices * 3)
        val uvs = FloatArray(vertices * 2)
        normals[2] = -1f
        uvs[0] = 0.5f
        uvs[1] = 0.5f
        for (i in 0 until DISC_SIDES) {
            val a = (2.0 * PI * i / DISC_SIDES).toFloat()
            val k = i + 1
            val x = 0.5f * cos(a)
            val y = 0.5f * sin(a)
            positions[k * 3] = x
            positions[k * 3 + 1] = y
            positions[k * 3 + 2] = 0f
            normals[k * 3 + 2] = -1f
            uvs[k * 2] = x + 0.5f
            uvs[k * 2 + 1] = 0.5f - y
        }
        val indices = IntArray(DISC_SIDES * 3)
        for (i in 0 until DISC_SIDES) {
            val next = if (i + 1 < DISC_SIDES) i + 2 else 1
            indices[i * 3] = 0
            indices[i * 3 + 1] = i + 1
            indices[i * 3 + 2] = next
        }
        val mesh = TriangleMesh(vertices, indices.size, intArrayOf(0, indices.size), arrayOf(material))
        mesh.updateGeometry(0, positions, normals, uvs, IntArray(vertices) { Color.WHITE })
        mesh.updatePrimitives(0, indices)
        return Piece(entityOf(mesh, "aim-dot"), material)
    }

    /** Two crossed ribbons along +z so the beam never turns edge-on invisible from any head angle. */
    private fun makeBeam(): Piece {
        val material = unlitMaterial()
        val positions = floatArrayOf(
            // Horizontal fin (x in -0.5..0.5, y = 0, z in 0..1)
            -0.5f, 0f, 0f,
            0.5f, 0f, 0f,
            0.5f, 0f, 1f,
            -0.5f, 0f, 1f,
            // Vertical fin (x = 0, y in -0.5..0.5, z in 0..1)
            0f, -0.5f, 0f,
            0f, 0.5f, 0f,
            0f, 0.5f, 1f,
            0f, -0.5f, 1f,
        )
        val normals = floatArrayOf(
            0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f,
            1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f,
        )
        val uvs = FloatArray(16) { 0.5f }
        val indices = intArrayOf(
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
        )
        val mesh = TriangleMesh(8, indices.size, intArrayOf(0, indices.size), arrayOf(material))
        mesh.updateGeometry(0, positions, normals, uvs, IntArray(8) { Color.WHITE })
        mesh.updatePrimitives(0, indices)
        return Piece(entityOf(mesh, "aim-beam"), material)
    }

    private fun unlitMaterial() =
        SceneMaterial(SceneTexture(Color.valueOf(1f, 1f, 1f, 1f)), AlphaMode.OPAQUE, SceneMaterial.UNLIT_SHADER).apply {
            setUnlit(true)
            setSidedness(MaterialSidedness.DOUBLE_SIDED)
            setAttribute(ALBEDO_FACTOR, Vector4(PAPER_R, PAPER_G, PAPER_B, 1f))
        }

    private fun entityOf(mesh: TriangleMesh, name: String): Entity {
        val entity = Entity.create(Transform(), Scale(Vector3(1f)), Hittable(MeshCollision.NoCollision), Visible(false))
        val thing = SceneObject(activity.scene, SceneMesh.fromTriangleMesh(mesh, false), name, entity)
        activity.systemManager.findSystem<SceneObjectSystem>()
            .addSceneObject(entity, CompletableFuture<SceneObject>().apply { complete(thing) })
        return entity
    }

    private fun tint(piece: Piece, colour: Vector4) {
        val before = piece.colour
        if (before != null && before.x == colour.x && before.y == colour.y && before.z == colour.z) return
        piece.colour = colour
        piece.material.setAttribute(ALBEDO_FACTOR, colour)
    }

    private fun setVisible(piece: Piece, visible: Boolean) {
        if (piece.shown == visible) return
        piece.shown = visible
        piece.entity.setComponent(Visible(visible))
    }

    private fun hide(piece: Piece?) {
        if (piece != null) setVisible(piece, false)
    }

    fun destroy() {
        dot?.let { runCatching { it.entity.destroy() } }
        beam?.let { runCatching { it.entity.destroy() } }
        dot = null
        beam = null
    }

    private companion object {
        const val ALBEDO_FACTOR = "albedoFactor"
        const val DISC_SIDES = 16
        const val SURFACE_LIFT = 0.006f
        const val IDLE_DISTANCE = 1.5f
        const val BEAM_START = 0.06f
        const val BEAM_MAX = 2.2f
        const val BEAM_THICK = 0.0024f

        const val PAPER_R = 0xED / 255f
        const val PAPER_G = 0xE8 / 255f
        const val PAPER_B = 0xE0 / 255f

        const val AMBER_R = 0xDB / 255f
        const val AMBER_G = 0xBE / 255f
        const val AMBER_B = 0x73 / 255f
    }
}
