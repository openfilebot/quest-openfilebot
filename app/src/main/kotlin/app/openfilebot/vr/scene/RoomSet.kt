package app.openfilebot.vr.scene

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.viewing.LightMap
import app.openfilebot.vr.viewing.MeshPlan
import app.openfilebot.vr.viewing.Patch
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Rgb
import app.openfilebot.vr.viewing.RoomLight
import app.openfilebot.vr.viewing.SceneKind
import app.openfilebot.vr.viewing.Stars
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.AddressMode
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.Filter
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.SamplerConfig
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Hittable
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.Visible
import timber.log.Timber
import java.util.concurrent.CompletableFuture
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The rooms as things in the scene. Their shape and their light maps were worked out beforehand
 * ([app.openfilebot.vr.viewing.Rooms]); what changes while you watch is one colour per surface.
 *
 * All of it is unlit on purpose: a dark room lit by a film is a colour and a falloff, and both are
 * already known. That costs the headset almost nothing, which leaves it for decoding.
 */
class RoomSet(private val activity: AppSystemActivity) {

    private class Piece(val patch: Patch, val entity: Entity, val material: SceneMaterial) {
        var visible = false
        var colour: Rgb? = null
        var scale = 1f
        var placement: Placement? = null
    }

    private val rooms = HashMap<SceneKind, List<Piece>>()
    private var sky: Piece? = null
    private var shown: SceneKind? = null

    /** How far from the screen the viewer sits: the row in front of you and your own are left out. */
    private var seatAt = 0f

    fun has(scene: SceneKind): Boolean = !scene.hasRoom || scene in rooms

    /** Uploads a room. Main thread; the slow part is already done. */
    fun add(scene: SceneKind, patches: List<Patch>) {
        if (scene in rooms || !scene.hasRoom) return
        rooms[scene] = patches.mapNotNull { patch ->
            runCatching { piece(patch) }.onFailure { Timber.e(it, "%s has no %s", scene, patch.name) }.getOrNull()
        }
        if (scene == SceneKind.MOON && sky == null) {
            sky = runCatching { sky() }.onFailure { Timber.e(it, "the moon has no stars") }.getOrNull()
        }
    }

    /** Null, or a scene with no room, shows none. */
    fun show(scene: SceneKind?, seatDistance: Float) {
        if (scene == shown && seatDistance == seatAt) return
        shown = scene
        seatAt = seatDistance
        for ((kind, pieces) in rooms) for (piece in pieces) set(piece, kind == scene && !blocked(piece.patch))
        sky?.let { set(it, scene == SceneKind.MOON) }
    }

    /** The seat you are in is not in front of you, and neither is the one whose back would fill the bar. */
    private fun blocked(patch: Patch): Boolean {
        val row = patch.row ?: return false
        return row > seatAt - 1.9f && row < seatAt + 1.0f
    }

    private fun set(piece: Piece, visible: Boolean) {
        if (piece.visible == visible) return
        piece.visible = visible
        piece.entity.setComponent(Visible(visible))
    }

    /**
     * @param screen where the middle of the room's screen is.
     * @param board where the black board around the film is, and [boardScale] how big against the room's own.
     */
    fun place(screen: Placement, board: Placement, boardScale: Float) {
        val pieces = shown?.let(rooms::get) ?: return
        for (piece in pieces) {
            if (piece.patch.name == "board") {
                move(piece, board)
                if (piece.scale != boardScale) {
                    piece.scale = boardScale
                    piece.entity.setComponent(Scale(Vector3(boardScale, boardScale, 1f)))
                }
            } else {
                move(piece, screen)
            }
        }
        sky?.let { move(it, screen) }
    }

    private fun move(piece: Piece, placement: Placement) {
        if (piece.placement == placement) return
        piece.placement = placement
        piece.entity.setComponent(Transform(placement.toPose()))
    }

    /**
     * @param zones the film's colour: left, middle, right.
     * @param house the house lights, 0 to 1. @param veil 0 while everything is being moved.
     */
    fun light(zones: List<Rgb>, filmStrength: Float, house: Float, veil: Float) {
        val pieces = shown?.let(rooms::get) ?: return
        val lamps = Tuning.HOUSE * house
        for (piece in pieces) {
            if (!piece.visible) continue
            // The moon is lit by the sun, which does not dim for a film as much as an aisle lamp does.
            val here = if (shown == SceneKind.MOON) Rgb(0.95f, 0.97f, 1f) * (0.25f + 0.75f * house) else lamps
            paint(piece, RoomLight.colourOf(piece.patch.film, zones, filmStrength * Tuning.FILM_GAIN, here, piece.patch.house) * veil)
        }
        sky?.takeIf { it.visible }?.let { paint(it, Rgb(1f, 1f, 1f) * (veil * (0.45f + 0.55f * house))) }
    }

    private fun paint(piece: Piece, colour: Rgb) {
        val before = piece.colour
        // Compare in display-gamma (~sqrt) space so dark linear fades stay smooth without redundant uniform updates.
        if (before != null && colour != before && perceptualStep(before, colour) < 0.0012f && colour != Rgb.BLACK) return
        if (before == colour) return
        piece.colour = colour
        // Note: SceneMaterial.setAlbedoColor() replaces the "albedo" texture with a 1x1 sRGB texture;
        // setAttribute("albedoFactor", ...) updates the 32-bit float multiplier while keeping the LightMap texture.
        piece.material.setAttribute(ALBEDO_FACTOR, Vector4(colour.r, colour.g, colour.b, 1f))
    }

    private fun perceptualStep(a: Rgb, b: Rgb): Float = maxOf(
        abs(sqrt(a.r.coerceAtLeast(0f)) - sqrt(b.r.coerceAtLeast(0f))),
        abs(sqrt(a.g.coerceAtLeast(0f)) - sqrt(b.g.coerceAtLeast(0f))),
        abs(sqrt(a.b.coerceAtLeast(0f)) - sqrt(b.b.coerceAtLeast(0f))),
    )

    private fun piece(patch: Patch): Piece {
        val material = material(textureOf(patch.map))
        return Piece(patch, entityOf(patch.mesh.toSdk(material), patch.name), material)
    }

    private fun material(texture: SceneTexture) =
        SceneMaterial(texture, AlphaMode.OPAQUE, SceneMaterial.UNLIT_SHADER).apply {
            setUnlit(true)
            setSidedness(MaterialSidedness.DOUBLE_SIDED)
            setAttribute(ALBEDO_FACTOR, Vector4(0f, 0f, 0f, 1f))
        }

    private fun entityOf(mesh: SceneMesh, name: String): Entity {
        val entity = Entity.create(Transform(), Scale(Vector3(1f)), Hittable(MeshCollision.NoCollision), Visible(false))
        val thing = SceneObject(activity.scene, mesh, name, entity)
        activity.systemManager.findSystem<SceneObjectSystem>()
            .addSceneObject(entity, CompletableFuture<SceneObject>().apply { complete(thing) })
        return entity
    }

    /**
     * Grey, and dithered. A dark room lives in the bottom twentieth of an 8-bit scale, where every
     * step is a visible line on the wall; a little noise turns the lines into grain.
     */
    private fun textureOf(map: LightMap): SceneTexture {
        val pixels = IntArray(map.width * map.height) { k ->
            var h = k * 1274126177
            h = h xor (h ushr 15)
            val grain = ((h and 0xFF) / 255f - 0.5f)
            val level = (map.values[k].coerceIn(0f, 1f).pow(1f / 2.2f) * 255f + grain).toInt().coerceIn(0, 255)
            Color.rgb(level, level, level)
        }
        // Solid cells must stay solid: seats read one spot of a map two cells high.
        val grown = if (map.width < 4 || map.height < 4) grow(pixels, map.width, map.height) else null
        val bitmap = grown ?: Bitmap.createBitmap(pixels, map.width, map.height, Bitmap.Config.ARGB_8888)
        return SceneTexture(bitmap, CLAMPED_SAMPLER).also { bitmap.recycle() }
    }

    private fun grow(pixels: IntArray, width: Int, height: Int): Bitmap {
        val times = 8
        val wide = IntArray(width * times * height * times) { k ->
            val x = (k % (width * times)) / times
            val y = (k / (width * times)) / times
            pixels[y * width + x]
        }
        return Bitmap.createBitmap(wide, width * times, height * times, Bitmap.Config.ARGB_8888)
    }

    private fun sky(): Piece {
        val bitmap = Bitmap.createBitmap(SKY_WIDTH, SKY_WIDTH / 2, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (star in Stars.field()) {
            val x = (atan2(star.direction.x, star.direction.z) / (2f * Math.PI.toFloat()) + 0.5f) * SKY_WIDTH
            val y = (0.5f - asin(star.direction.y.coerceIn(-1f, 1f)) / Math.PI.toFloat()) * SKY_WIDTH / 2f
            val level = (star.brightness * 255f).toInt().coerceIn(0, 255)
            paint.color = Color.rgb(level, level, (level * 1.04f).toInt().coerceAtMost(255))
            canvas.drawCircle(x, y, 0.8f + 1.5f * star.brightness, paint)
        }
        val material = material(SceneTexture(bitmap, SKY_SAMPLER).also { bitmap.recycle() })
        val patch = Patch("sky", MeshPlan(FloatArray(0), FloatArray(0), FloatArray(0), IntArray(0)), LightMap(1, 1, floatArrayOf(1f)), FloatArray(3), 1f)
        return Piece(patch, entityOf(SceneMesh.skybox(SKY_AWAY, material), "sky"), material)
    }

    fun destroy() {
        rooms.values.flatten().forEach { runCatching { it.entity.destroy() } }
        sky?.let { runCatching { it.entity.destroy() } }
        rooms.clear()
        sky = null
        shown = null
    }

    private companion object {
        const val ALBEDO_FACTOR = "albedoFactor"
        const val SKY_WIDTH = 2048
        const val SKY_AWAY = 220f
        val CLAMPED_SAMPLER = SamplerConfig(
            minFilter = Filter.LINEAR,
            magFilter = Filter.LINEAR,
            mipmapMode = Filter.LINEAR,
            addressModeU = AddressMode.CLAMP_TO_EDGE,
            addressModeV = AddressMode.CLAMP_TO_EDGE,
        )
        val SKY_SAMPLER = SamplerConfig(
            minFilter = Filter.LINEAR,
            magFilter = Filter.LINEAR,
            mipmapMode = Filter.LINEAR,
            addressModeU = AddressMode.REPEAT,
            addressModeV = AddressMode.CLAMP_TO_EDGE,
        )
    }
}
