package app.openfilebot.vr.scene

import android.graphics.Color
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Size2
import app.openfilebot.vr.viewing.Vec3
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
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

/** The amber line around a picture you have hold of. Four thin bars, just outside it. */
class HoldEdge(private val activity: AppSystemActivity) {

    private var bars: List<Entity>? = null
    private var shown = false

    fun show(visible: Boolean, picture: Placement, size: Size2) {
        if (!visible) {
            if (shown) bars?.forEach { it.setComponent(Visible(false)) }
            shown = false
            return
        }
        val all = bars ?: runCatching { List(4) { bar() } }
            .onFailure { Timber.w(it, "the picture has no edge while it is held") }
            .getOrDefault(emptyList())
            .also { bars = it }
        if (all.size < 4) return
        // As thick as a finger's width looks, whatever the distance.
        val thick = size.width * 0.006f
        val x = size.width / 2f + thick
        val y = size.height / 2f + thick
        put(all[0], picture, Vec3(0f, y, 0f), size.width + 3f * thick, thick)
        put(all[1], picture, Vec3(0f, -y, 0f), size.width + 3f * thick, thick)
        put(all[2], picture, Vec3(-x, 0f, 0f), thick, size.height + 3f * thick)
        put(all[3], picture, Vec3(x, 0f, 0f), thick, size.height + 3f * thick)
        if (!shown) all.forEach { it.setComponent(Visible(true)) }
        shown = true
    }

    private fun put(bar: Entity, picture: Placement, offset: Vec3, width: Float, height: Float) {
        val middle = picture.position + picture.rotation * offset
        bar.setComponent(Transform(Placement(middle, picture.rotation).toPose()))
        bar.setComponent(Scale(Vector3(width, height, 1f)))
    }

    private fun bar(): Entity {
        val material = SceneMaterial(SceneTexture(Color.valueOf(1f, 1f, 1f, 1f)), AlphaMode.OPAQUE, SceneMaterial.UNLIT_SHADER).apply {
            setUnlit(true)
            setSidedness(MaterialSidedness.DOUBLE_SIDED)
            setAlbedoColor(Color.valueOf(0xDB / 255f, 0xBE / 255f, 0x73 / 255f, 1f))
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
        val thing = SceneObject(activity.scene, SceneMesh.fromTriangleMesh(square, false), "edge", entity)
        activity.systemManager.findSystem<SceneObjectSystem>()
            .addSceneObject(entity, CompletableFuture<SceneObject>().apply { complete(thing) })
        return entity
    }

    fun destroy() {
        bars?.forEach { runCatching { it.destroy() } }
        bars = null
    }
}
