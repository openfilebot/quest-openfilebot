package app.openfilebot.vr.scene

import android.graphics.Color
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.model.Theatres
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Quat
import app.openfilebot.vr.viewing.Rgb
import app.openfilebot.vr.viewing.Size2
import app.openfilebot.vr.viewing.Theatre
import app.openfilebot.vr.viewing.TheatreModel
import app.openfilebot.vr.viewing.Tone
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
import com.meta.spatial.toolkit.Animated
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Hittable
import com.meta.spatial.toolkit.Mesh
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.PlaybackState
import com.meta.spatial.toolkit.PlaybackType
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.concurrent.CompletableFuture
import kotlin.math.atan2

/**
 * The theatre in the scene: one model at a time, and the black board its screen hangs on. What
 * changes while you watch is where it stands and how brightly each of its materials shows.
 */
class TheatreSet(
    private val activity: AppSystemActivity,
    private val theatres: Theatres,
    private val scope: CoroutineScope,
) {
    private class Loaded(val theatre: Theatre, val model: TheatreModel, val entity: Entity) {
        /** Set once the headset has the mesh: the screen marker as it sees it. */
        var marker: Vec3? = null
        var materials: List<Pair<SceneMaterial, Tone>> = emptyList()
        var visible = false
        var placement: Placement? = null
        var colour: Rgb? = null
    }

    private var loaded: Loaded? = null
    private var opening: Job? = null
    private var wanted: Theatre? = null
    private var board: Entity? = null
    private var boardAt: Pair<Placement, Size2>? = null
    private var boardShown = false

    /** What the screen is placed by. Null until the wanted model has been read. */
    val model: TheatreModel? get() = loaded?.model

    val shown: Boolean get() = loaded?.visible == true

    /**
     * Every frame: [id] is the theatre to be in, or null for none. The last one stays in memory
     * while it is out of sight, so coming back to it costs nothing.
     */
    fun show(id: String?) {
        val theatre = id?.let { Theatre.choose(it, theatres.offered.value) }
        if (theatre != null && theatre != wanted) {
            if (theatre == loaded?.theatre) keep(theatre) else open(theatre)
        }
        if (theatre == null && loaded?.theatre != wanted && opening?.isActive != true) wanted = null
        val here = loaded
        if (here != null && here.marker == null) finish(here)
        val visible = theatre != null && here?.marker != null
        if (here != null && here.visible != visible) {
            here.visible = visible
            here.entity.setComponent(Visible(visible))
        }
    }

    /** Back to the one that is already here. */
    private fun keep(theatre: Theatre) {
        wanted = theatre
        opening?.cancel()
    }

    private fun open(theatre: Theatre) {
        wanted = theatre
        opening?.cancel()
        opening = scope.launch {
            val opened = try {
                theatres.open(theatre)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The one already here stays. The menu says why.
                Timber.w(e, "a theatre would not open")
                return@launch
            }
            // The old one goes first: two large models need not be in memory at once.
            drop()
            val entity = Entity.create(
                Mesh(opened.uri, MeshCollision.NoCollision),
                Transform(),
                Hittable(MeshCollision.NoCollision),
                Visible(false),
            )
            loaded = Loaded(theatre, opened.model, entity)
        }
    }

    /** The headset loads a mesh in its own time. */
    private fun finish(here: Loaded) {
        val coming = activity.systemManager.findSystem<SceneObjectSystem>().getSceneObject(here.entity) ?: return
        if (!coming.isDone) return
        runCatching {
            val mesh = checkNotNull(coming.getNow(null)?.mesh) { "no mesh" }
            val node = mesh.getNodeIndex(TheatreModel.SCREEN)
            check(node >= 0) { "no screen marker" }
            val at = mesh.calculateNodeGlobalMatrix(node).decompose().first.t
            val materials = checkNotNull(mesh.materials) { "no materials" }
            here.materials = materials.indices.mapNotNull { i ->
                here.model.tones[mesh.getMaterialName(i)]?.let { materials[i] to it }
            }
            if (here.model.animated) {
                here.entity.setComponent(
                    Animated(System.currentTimeMillis(), playbackState = PlaybackState.PLAYING, playbackType = PlaybackType.LOOP, track = 0),
                )
            }
            here.marker = Vec3(at.x, at.y, at.z)
        }.onFailure {
            Timber.e(it, "a theatre was read but not drawn")
            theatres.failed(here.theatre)
            drop()
        }
    }

    /**
     * @param screen where the middle of the screen is, facing the way you do.
     * @param behind where the black board is: [size] of it times [scale].
     */
    fun place(screen: Placement, behind: Placement, size: Size2, scale: Float) {
        placeBoard(behind, size * scale)
        val here = loaded ?: return
        val marker = here.marker ?: return
        // Turned so that the way from the model's origin to its screen is the way you face.
        val turn = atan2(marker.x, marker.z) * DEGREES
        val rotation = (screen.rotation * Quat.aim(-turn, 0f)).normalized()
        val placement = Placement(screen.position - rotation * marker, rotation)
        if (here.placement == placement) return
        here.placement = placement
        here.entity.setComponent(Transform(placement.toPose()))
    }

    private fun placeBoard(behind: Placement, size: Size2) {
        val entity = board ?: runCatching { blackSquare() }
            .onFailure { Timber.w(it, "the screen has no black behind it") }
            .getOrNull()?.also { board = it } ?: return
        if (boardAt != behind to size) {
            boardAt = behind to size
            entity.setComponent(Transform(behind.toPose()))
            entity.setComponent(Scale(Vector3(size.width, size.height, 1f)))
        }
        if (boardShown != shown) {
            boardShown = shown
            entity.setComponent(Visible(shown))
        }
    }

    /**
     * @param film the light the film throws.
     * @param house the house lights, 0 to 1. @param veil 0 while everything is being moved.
     */
    fun light(film: Rgb, house: Float, veil: Float) {
        if (!shown && boardShown) {
            boardShown = false
            board?.setComponent(Visible(false))
        }
        val here = loaded?.takeIf { it.visible } ?: return
        val level = Tuning.DARKEST + (1f - Tuning.DARKEST) * house
        val colour = (Rgb.WHITE * level + film).clamped() * veil
        val before = here.colour
        // Uniforms are only touched when the difference could be seen.
        if (before != null && (before == colour || (before.distance(colour) < 0.004f && colour != Rgb.BLACK))) return
        here.colour = colour
        for ((material, tone) in here.materials) {
            material.setAttribute(
                "albedoFactor",
                Vector4(tone.base.r * colour.r, tone.base.g * colour.g, tone.base.b * colour.b, tone.alpha),
            )
            if (tone.glow != Rgb.BLACK) {
                material.setAttribute(
                    "emissiveFactor",
                    Vector4(tone.glow.r * colour.r, tone.glow.g * colour.g, tone.glow.b * colour.b, 1f),
                )
            }
        }
    }

    private fun blackSquare(): Entity {
        val material = SceneMaterial(SceneTexture(Color.valueOf(0f, 0f, 0f, 1f)), AlphaMode.OPAQUE, SceneMaterial.UNLIT_SHADER).apply {
            setUnlit(true)
            setSidedness(MaterialSidedness.DOUBLE_SIDED)
        }
        val square = TriangleMesh(4, 6, intArrayOf(0, 6), arrayOf(material))
        square.updateGeometry(
            0,
            floatArrayOf(-0.5f, -0.5f, 0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -0.5f, 0.5f, 0f),
            floatArrayOf(0f, 0f, -1f, 0f, 0f, -1f, 0f, 0f, -1f, 0f, 0f, -1f),
            floatArrayOf(0f, 1f, 1f, 1f, 1f, 0f, 0f, 0f),
            IntArray(4) { Color.WHITE },
        )
        square.updatePrimitives(0, intArrayOf(0, 1, 2, 0, 2, 3))
        val entity = Entity.create(Transform(), Scale(Vector3(1f)), Hittable(MeshCollision.NoCollision), Visible(false))
        val thing = SceneObject(activity.scene, SceneMesh.fromTriangleMesh(square, false), "board", entity)
        activity.systemManager.findSystem<SceneObjectSystem>()
            .addSceneObject(entity, CompletableFuture<SceneObject>().apply { complete(thing) })
        return entity
    }

    private fun drop() {
        loaded?.let { runCatching { it.entity.destroy() } }
        loaded = null
    }

    fun destroy() {
        opening?.cancel()
        drop()
        board?.let { runCatching { it.destroy() } }
        board = null
        wanted = null
    }

    private companion object {
        const val DEGREES = 57.29578f
    }
}
