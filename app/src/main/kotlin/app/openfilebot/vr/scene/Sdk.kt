package app.openfilebot.vr.scene

import android.graphics.Color
import app.openfilebot.vr.viewing.MeshPlan
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Quat
import app.openfilebot.vr.viewing.Vec3
import com.meta.spatial.core.Pose
import com.meta.spatial.core.Quaternion
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneMesh
import com.meta.spatial.runtime.TriangleMesh

/** The only place where this app's own math and the SDK's meet. The SDK's quaternion is (w, x, y, z). */
fun Vec3.toSdk() = Vector3(x, y, z)

fun Vector3.toVec() = Vec3(x, y, z)

fun Quat.toSdk() = Quaternion(w, x, y, z)

fun Quaternion.toQuat() = Quat(w, x, y, z)

fun Placement.toPose() = Pose(position.toSdk(), rotation.toSdk())

/** All of it in one [material]. */
fun MeshPlan.toSdk(material: SceneMaterial): SceneMesh {
    val triangles = TriangleMesh(vertexCount, indices.size, intArrayOf(0, indices.size), arrayOf(material))
    triangles.updateGeometry(0, positions, normals, uvs, IntArray(vertexCount) { Color.WHITE })
    triangles.updatePrimitives(0, indices)
    return SceneMesh.fromTriangleMesh(triangles, false)
}
