package app.openfilebot.vr.viewing

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** A material's own colours, which dimming multiplies. */
data class Tone(val base: Rgb, val alpha: Float, val glow: Rgb)

/** A file that cannot be a theatre. The message is shown to the viewer. */
class BadTheatre(message: String) : Exception(message)

/**
 * What a glTF 2.0 binary says about watching a film in it. Metres, Y up.
 *
 * The one convention is a node called [SCREEN] at the middle of the screen. The model's origin is
 * the middle seat, so the screen is as wide as fills the middle seat's view from there.
 *
 * @property screenHeight the middle of the screen above the model's origin.
 * @property reach metres along the floor from the origin to the screen.
 * @property floors the floor under each seat.
 */
data class TheatreModel(
    val screenHeight: Float,
    val reach: Float,
    val floors: Map<Seat, Float>,
    val tones: Map<String, Tone>,
    val animated: Boolean,
) {
    val screen: Size2
        get() = Sizes.flatWidth(Seat.MIDDLE.screenDegrees, reach).let { Size2(it, it * 9f / 16f) }

    /** Where a seated viewer's eyes are. */
    fun eyeAt(seat: Seat): Float = floors.getValue(seat) + EYES_ABOVE_FLOOR

    companion object {
        const val SCREEN = "PigeonScreenCenter"
        const val EYES_ABOVE_FLOOR = 1.15f

        /** Where the screen goes in a file that does not say. */
        val DEFAULT_SCREEN = Vec3(0f, 4.84f, 12.38f)

        /** What the screen is placed by until a model has been read. */
        val PLAIN = TheatreModel(
            DEFAULT_SCREEN.y, DEFAULT_SCREEN.z, Seat.entries.associateWith { 0f }, emptyMap(), animated = false,
        )

        /** Extensions the headset's loader draws. A file that requires any other would come out wrong. */
        private val SUPPORTED = setOf(
            "KHR_materials_unlit", "KHR_lights_punctual", "KHR_texture_basisu", "KHR_texture_transform",
            "KHR_materials_pbrSpecularGlossiness", "KHR_animation_pointer", "MSFT_lod",
        )

        private const val MAGIC = 0x46546C67
        private const val JSON_CHUNK = 0x4E4F534A
        private const val BIN_CHUNK = 0x004E4942
        private const val MOST_JSON = 16 * 1024 * 1024
        private const val MOST_TRIANGLES = 3_000_000
        private const val DEEPEST = 64
        private const val NEAREST_SCREEN = 1f
        private const val FURTHEST_SCREEN = 200f

        private class Glb(val json: JSONObject, val bin: ByteBuffer, val rest: ByteBuffer)

        /** Reads and checks a whole file. [file] is read from its position to its limit and not moved. */
        fun read(file: ByteBuffer): TheatreModel = guarded {
            val glb = open(file)
            val nodes = glb.json.optJSONArray("nodes") ?: JSONArray()
            var screen: Vec3? = null
            val meshes = ArrayList<Pair<Int, FloatArray>>()
            walk(glb.json) { node, world ->
                if (screen == null && node.optString("name") == SCREEN) screen = Vec3(world[12], world[13], world[14])
                if (node.has("mesh")) meshes += node.getInt("mesh") to world
            }
            if (nodes.length() == 0 || meshes.isEmpty()) throw BadTheatre("There is nothing in it to see.")
            val at = screen ?: DEFAULT_SCREEN
            val reach = hypot(at.x, at.z)
            if (reach !in NEAREST_SCREEN..FURTHEST_SCREEN) throw BadTheatre("Its screen is not where a seat could face it.")

            // Each seat is back from the screen, along the line that runs through the origin.
            val width = Sizes.flatWidth(Seat.MIDDLE.screenDegrees, reach)
            // A chair may stand right where a seat is, so the floor is looked for ahead and behind too.
            // Floors are flat and come up again and again; furniture does not.
            val spots = Seat.entries.flatMap { seat ->
                val back = 1f - seat.distanceTo(width) / reach
                (-LOOKS..LOOKS).map { at.x * (back + it * STEP / reach) to at.z * (back + it * STEP / reach) }
            }
            val floors = floorsUnder(glb, meshes, spots, below = at.y).toList().chunked(2 * LOOKS + 1, ::commonest)

            TheatreModel(
                screenHeight = at.y,
                reach = reach,
                floors = Seat.entries.associateWith { floors[it.ordinal] },
                tones = tones(glb.json),
                animated = (glb.json.optJSONArray("animations")?.length() ?: 0) > 0,
            )
        }

        /**
         * What has to be written in place of [file] so that every theatre can be handled alike: a
         * screen marker where there was none, and a name of its own on every material. Null when
         * the file already has both. The answer is the new start of the file and the untouched rest.
         */
        fun prepare(file: ByteBuffer): Pair<ByteArray, ByteBuffer>? = guarded {
            val glb = open(file)
            val json = glb.json
            var changed = false

            val materials = json.optJSONArray("materials") ?: JSONArray()
            val names = HashSet<String>()
            for (i in 0 until materials.length()) {
                val material = materials.getJSONObject(i)
                var name = material.optString("name")
                if (name.isEmpty() || !names.add(name)) {
                    name = "material-$i"
                    while (!names.add(name)) name += "-"
                    material.put("name", name)
                    changed = true
                }
            }

            var marked = false
            walk(json) { node, _ -> if (node.optString("name") == SCREEN) marked = true }
            if (!marked) {
                val nodes = json.getJSONArray("nodes")
                val scene = json.getJSONArray("scenes").getJSONObject(json.optInt("scene", 0))
                scene.getJSONArray("nodes").put(nodes.length())
                nodes.put(
                    JSONObject().put("name", SCREEN)
                        .put("translation", JSONArray(listOf(DEFAULT_SCREEN.x, DEFAULT_SCREEN.y, DEFAULT_SCREEN.z))),
                )
                changed = true
            }
            if (!changed) return@guarded null

            var text = json.toString().toByteArray(Charsets.UTF_8)
            if (text.size % 4 != 0) text = text.copyOf(text.size + 4 - text.size % 4).also { it.fill(' '.code.toByte(), text.size) }
            val rest = glb.rest
            val head = ByteBuffer.allocate(20 + text.size).order(ByteOrder.LITTLE_ENDIAN)
            head.putInt(MAGIC).putInt(2).putInt(20 + text.size + rest.remaining())
            head.putInt(text.size).putInt(JSON_CHUNK).put(text)
            head.array() to rest
        }

        /** A broken file fails in many ways. All of them mean the same thing to the viewer. */
        private fun <T> guarded(block: () -> T): T = try {
            block()
        } catch (e: BadTheatre) {
            throw e
        } catch (e: RuntimeException) {
            throw BadTheatre("The file is damaged.")
        } catch (e: org.json.JSONException) {
            throw BadTheatre("The file is damaged.")
        }

        private fun open(file: ByteBuffer): Glb {
            val data = file.slice().order(ByteOrder.LITTLE_ENDIAN)
            if (data.limit() < 20 || data.getInt(0) != MAGIC) throw BadTheatre("It is not a GLB file.")
            if (data.getInt(4) != 2) throw BadTheatre("Only glTF 2.0 can be opened.")
            val length = data.getInt(8)
            val jsonLength = data.getInt(12)
            if (length > data.limit() || length < 20) throw BadTheatre("The file is cut short.")
            if (data.getInt(16) != JSON_CHUNK || jsonLength !in 2..minOf(MOST_JSON, length - 20)) {
                throw BadTheatre("The file is damaged.")
            }
            val text = ByteArray(jsonLength)
            for (i in text.indices) text[i] = data.get(20 + i)
            val json = JSONObject(String(text, Charsets.UTF_8))
            if (!json.getJSONObject("asset").getString("version").startsWith("2.")) throw BadTheatre("Only glTF 2.0 can be opened.")

            val required = json.optJSONArray("extensionsRequired")
            for (i in 0 until (required?.length() ?: 0)) {
                val name = required!!.getString(i)
                if (name !in SUPPORTED) throw BadTheatre("It needs $name, which the headset cannot draw.")
            }
            // Everything has to be inside the one file: nothing else is fetched on its behalf.
            val buffers = json.optJSONArray("buffers")
            for (i in 0 until (buffers?.length() ?: 0)) {
                if (i > 0 || buffers!!.getJSONObject(i).has("uri")) throw BadTheatre("It points at files outside itself.")
            }
            val images = json.optJSONArray("images")
            for (i in 0 until (images?.length() ?: 0)) {
                val uri = images!!.getJSONObject(i).optString("uri")
                if (uri.isNotEmpty() && !uri.startsWith("data:")) throw BadTheatre("It points at files outside itself.")
            }

            val rest = slice(data, 20 + jsonLength, length - 20 - jsonLength)
            var bin = slice(data, 0, 0)
            if (rest.limit() >= 8 && rest.getInt(4) == BIN_CHUNK) bin = slice(rest, 8, rest.getInt(0))
            return Glb(json, bin, rest)
        }

        private fun slice(of: ByteBuffer, from: Int, length: Int): ByteBuffer {
            val view = of.duplicate()
            view.limit(from + length)
            view.position(from)
            return view.slice().order(ByteOrder.LITTLE_ENDIAN)
        }

        /** Every node of the default scene, with its column-major world matrix. */
        private fun walk(json: JSONObject, visit: (JSONObject, FloatArray) -> Unit) {
            val nodes = json.getJSONArray("nodes")
            val roots = json.getJSONArray("scenes").getJSONObject(json.optInt("scene", 0)).getJSONArray("nodes")
            val seen = HashSet<Int>()
            fun step(index: Int, parent: FloatArray, depth: Int) {
                // glTF allows a node one parent only. A second visit means a loop or a forgery.
                if (depth > DEEPEST || !seen.add(index)) throw BadTheatre("The file is damaged.")
                val node = nodes.getJSONObject(index)
                val world = multiply(parent, local(node))
                visit(node, world)
                val children = node.optJSONArray("children") ?: return
                for (i in 0 until children.length()) step(children.getInt(i), world, depth + 1)
            }
            val identity = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
            for (i in 0 until roots.length()) step(roots.getInt(i), identity, 0)
        }

        private fun numbers(node: JSONObject, key: String, vararg otherwise: Float): FloatArray {
            val array = node.optJSONArray(key) ?: return otherwise
            return FloatArray(otherwise.size) { array.getDouble(it).toFloat() }
        }

        private fun local(node: JSONObject): FloatArray {
            if (node.has("matrix")) return numbers(node, "matrix", *FloatArray(16))
            val (tx, ty, tz) = numbers(node, "translation", 0f, 0f, 0f)
            val (x, y, z, w) = numbers(node, "rotation", 0f, 0f, 0f, 1f)
            val (sx, sy, sz) = numbers(node, "scale", 1f, 1f, 1f)
            return floatArrayOf(
                (1 - 2 * (y * y + z * z)) * sx, 2 * (x * y + z * w) * sx, 2 * (x * z - y * w) * sx, 0f,
                2 * (x * y - z * w) * sy, (1 - 2 * (x * x + z * z)) * sy, 2 * (y * z + x * w) * sy, 0f,
                2 * (x * z + y * w) * sz, 2 * (y * z - x * w) * sz, (1 - 2 * (x * x + y * y)) * sz, 0f,
                tx, ty, tz, 1f,
            )
        }


        private fun multiply(a: FloatArray, b: FloatArray) = FloatArray(16) { i ->
            val column = i / 4
            val row = i % 4
            a[row] * b[column * 4] + a[4 + row] * b[column * 4 + 1] + a[8 + row] * b[column * 4 + 2] + a[12 + row] * b[column * 4 + 3]
        }

        /** The height most of [heights] agree on; the lowest such, if several do. */
        private fun commonest(heights: List<Float>): Float =
            heights.sorted().maxBy { level -> heights.count { abs(it - level) < SAME_LEVEL } }

        /**
         * The highest solid surface under each spot, looking down from [below]: mist and glass are
         * not stood on. Zero, which glTF takes for the ground, where there is nothing.
         */
        private fun floorsUnder(
            glb: Glb,
            meshes: List<Pair<Int, FloatArray>>,
            spots: List<Pair<Float, Float>>,
            below: Float,
        ): FloatArray {
            val found = FloatArray(spots.size) { Float.NEGATIVE_INFINITY }
            val accessors = glb.json.optJSONArray("accessors") ?: JSONArray()
            val views = glb.json.optJSONArray("bufferViews") ?: JSONArray()
            var triangles = 0
            val x = FloatArray(3)
            val y = FloatArray(3)
            val z = FloatArray(3)

            for ((mesh, m) in meshes) {
                val primitives = glb.json.getJSONArray("meshes").getJSONObject(mesh).getJSONArray("primitives")
                for (p in 0 until primitives.length()) {
                    val primitive = primitives.getJSONObject(p)
                    // Lines and points are nothing to stand on.
                    if (primitive.optInt("mode", 4) != 4) continue
                    val material = glb.json.optJSONArray("materials")?.optJSONObject(primitive.optInt("material", -1))
                    if (material?.optString("alphaMode") == "BLEND") continue
                    val positions = accessors.getJSONObject(primitive.getJSONObject("attributes").getInt("POSITION"))
                    if (positions.getInt("componentType") != FLOAT || !positions.has("bufferView")) continue
                    val points = Reader(glb.bin, views, positions, 12)
                    val indices = primitive.optInt("indices", -1).takeIf { it >= 0 }
                        ?.let { accessors.getJSONObject(it) }
                    val order = indices?.let { Reader(glb.bin, views, it, bytesOf(it.getInt("componentType"))) }
                    val corners = order?.count ?: points.count
                    triangles += corners / 3
                    if (triangles > MOST_TRIANGLES) throw BadTheatre("It has too many triangles for a headset.")

                    for (t in 0 until corners / 3) {
                        for (c in 0 until 3) {
                            val v = order?.index(t * 3 + c) ?: (t * 3 + c)
                            val px = points.float(v, 0)
                            val py = points.float(v, 1)
                            val pz = points.float(v, 2)
                            x[c] = m[0] * px + m[4] * py + m[8] * pz + m[12]
                            y[c] = m[1] * px + m[5] * py + m[9] * pz + m[13]
                            z[c] = m[2] * px + m[6] * py + m[10] * pz + m[14]
                        }
                        val area = (z[1] - z[2]) * (x[0] - x[2]) + (x[2] - x[1]) * (z[0] - z[2])
                        if (abs(area) < 1e-9f) continue
                        for (s in spots.indices) {
                            val (sx, sz) = spots[s]
                            val a = ((z[1] - z[2]) * (sx - x[2]) + (x[2] - x[1]) * (sz - z[2])) / area
                            val b = ((z[2] - z[0]) * (sx - x[2]) + (x[0] - x[2]) * (sz - z[2])) / area
                            val c = 1f - a - b
                            if (a < 0f || b < 0f || c < 0f) continue
                            val height = a * y[0] + b * y[1] + c * y[2]
                            if (height < below) found[s] = max(found[s], height)
                        }
                    }
                }
            }
            return FloatArray(found.size) { if (found[it].isFinite()) found[it] else 0f }
        }

        private const val LOOKS = 4
        const val STEP = 0.3f
        const val SAME_LEVEL = 0.05f
        const val FLOAT = 5126

        private fun bytesOf(componentType: Int): Int = when (componentType) {
            5121 -> 1
            5123 -> 2
            5125 -> 4
            else -> throw BadTheatre("The file is damaged.")
        }

        private class Reader(private val bin: ByteBuffer, views: JSONArray, accessor: JSONObject, element: Int) {
            val count = accessor.getInt("count")
            private val width = element
            private val view = views.getJSONObject(accessor.getInt("bufferView"))
            private val stride = view.optInt("byteStride", element)
            private val start = view.optInt("byteOffset", 0) + accessor.optInt("byteOffset", 0)

            fun float(item: Int, component: Int): Float = bin.getFloat(start + check(item) * stride + component * 4)

            fun index(item: Int): Int {
                val at = start + check(item) * stride
                return when (width) {
                    1 -> bin.get(at).toInt() and 0xFF
                    2 -> bin.getShort(at).toInt() and 0xFFFF
                    else -> bin.getInt(at)
                }
            }

            private fun check(item: Int): Int {
                if (item < 0 || item >= count) throw BadTheatre("The file is damaged.")
                return item
            }
        }

        private fun tones(json: JSONObject): Map<String, Tone> {
            val materials = json.optJSONArray("materials") ?: return emptyMap()
            return (0 until materials.length()).associate { i ->
                val material = materials.getJSONObject(i)
                val pbr = material.optJSONObject("pbrMetallicRoughness") ?: JSONObject()
                val (r, g, b, a) = numbers(pbr, "baseColorFactor", 1f, 1f, 1f, 1f)
                val (er, eg, eb) = numbers(material, "emissiveFactor", 0f, 0f, 0f)
                material.optString("name") to Tone(Rgb(r, g, b), a, Rgb(er, eg, eb))
            }
        }
    }
}
