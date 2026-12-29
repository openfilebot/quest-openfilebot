package app.openfilebot.vr.viewing

import org.json.JSONArray
import org.json.JSONObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/** A GLB with one flat square floor per entry of [floors]: height to the z it runs from and to. */
private fun glb(
    floors: List<Triple<Float, Float, Float>> = listOf(Triple(0f, -20f, 20f)),
    screen: List<Float>? = listOf(0f, 4f, 12f),
    change: (JSONObject) -> Unit = {},
): ByteBuffer {
    val bin = ByteBuffer.allocate(floors.size * (4 * 12 + 6 * 2 + 2)).order(ByteOrder.LITTLE_ENDIAN)
    val views = JSONArray()
    val accessors = JSONArray()
    val primitives = JSONArray()
    floors.forEach { (y, from, to) ->
        views.put(JSONObject().put("buffer", 0).put("byteOffset", bin.position()).put("byteLength", 48))
        listOf(-5f to from, 5f to from, 5f to to, -5f to to).forEach { (x, z) -> bin.putFloat(x).putFloat(y).putFloat(z) }
        views.put(JSONObject().put("buffer", 0).put("byteOffset", bin.position()).put("byteLength", 12))
        shortArrayOf(0, 1, 2, 0, 2, 3).forEach { bin.putShort(it) }
        bin.putShort(0)
        accessors.put(JSONObject().put("bufferView", views.length() - 2).put("componentType", 5126).put("count", 4))
        accessors.put(JSONObject().put("bufferView", views.length() - 1).put("componentType", 5123).put("count", 6))
        primitives.put(
            JSONObject().put("attributes", JSONObject().put("POSITION", accessors.length() - 2)).put("indices", accessors.length() - 1),
        )
    }
    val nodes = JSONArray().put(JSONObject().put("name", "floor").put("mesh", 0))
    if (screen != null) nodes.put(JSONObject().put("name", TheatreModel.SCREEN).put("translation", JSONArray(screen)))
    val json = JSONObject()
        .put("asset", JSONObject().put("version", "2.0"))
        .put("scene", 0)
        .put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray((0 until nodes.length()).toList()))))
        .put("nodes", nodes)
        .put("meshes", JSONArray().put(JSONObject().put("primitives", primitives)))
        .put("accessors", accessors)
        .put("bufferViews", views)
        .put("buffers", JSONArray().put(JSONObject().put("byteLength", bin.capacity())))
        .put(
            "materials",
            JSONArray().put(
                JSONObject().put("name", "red").put("pbrMetallicRoughness", JSONObject().put("baseColorFactor", JSONArray(listOf(1, 0, 0, 0.5)))),
            ),
        )
    change(json)
    var text = json.toString()
    while (text.toByteArray().size % 4 != 0) text += " "
    val bytes = text.toByteArray()
    val out = ByteBuffer.allocate(12 + 8 + bytes.size + 8 + bin.capacity()).order(ByteOrder.LITTLE_ENDIAN)
    out.putInt(0x46546C67).putInt(2).putInt(out.capacity())
    out.putInt(bytes.size).putInt(0x4E4F534A).put(bytes)
    out.putInt(bin.capacity()).putInt(0x004E4942).put(bin.array())
    out.flip()
    return out
}

class TheatreModelTest {

    @Test
    fun `the screen fills the middle seat's view from the origin`() {
        val model = TheatreModel.read(glb())
        assertEquals(4f, model.screenHeight)
        assertEquals(12f, model.reach)
        assertEquals(12f, Seat.MIDDLE.distanceTo(model.screen.width), 0.001f)
        assertEquals(16f / 9f, model.screen.aspect, 0.001f)
    }

    @Test
    fun `each seat stands on the floor under it`() {
        // Raked in three steps, with a ceiling above the screen that nobody sits on.
        val model = TheatreModel.read(
            glb(floors = listOf(Triple(0f, -20f, 20f), Triple(1f, -20f, 1f), Triple(2f, -20f, -2f), Triple(9f, -20f, 20f))),
        )
        assertEquals(0f, model.floors.getValue(Seat.FRONT), 0.001f)
        assertEquals(1f, model.floors.getValue(Seat.MIDDLE), 0.001f)
        assertEquals(2f, model.floors.getValue(Seat.BACK), 0.001f)
        assertEquals(2.15f, model.eyeAt(Seat.MIDDLE), 0.001f)
    }

    @Test
    fun `colours are read for dimming`() {
        val tone = TheatreModel.read(glb()).tones.getValue("red")
        assertEquals(Rgb(1f, 0f, 0f), tone.base)
        assertEquals(0.5f, tone.alpha)
        assertEquals(Rgb.BLACK, tone.glow)
    }

    @Test
    fun `a file with no marker is given one, and then reads like any other`() {
        val file = glb(screen = null)
        val (head, rest) = TheatreModel.prepare(file)!!
        val whole = ByteBuffer.allocate(head.size + rest.remaining()).put(head).put(rest.duplicate())
        whole.flip()
        assertEquals(TheatreModel.DEFAULT_SCREEN.z, TheatreModel.read(whole).reach, 0.001f)
        assertNull(TheatreModel.prepare(whole))
    }

    @Test
    fun `materials that share a name are told apart`() {
        val file = glb { it.getJSONArray("materials").put(JSONObject().put("name", "red")) }
        val (head, rest) = TheatreModel.prepare(file)!!
        val whole = ByteBuffer.allocate(head.size + rest.remaining()).put(head).put(rest)
        whole.flip()
        assertEquals(setOf("red", "material-1"), TheatreModel.read(whole).tones.keys)
    }

    @Test
    fun `what the headset cannot draw is refused`() {
        val refused = listOf(
            glb { it.put("extensionsRequired", JSONArray().put("KHR_draco_mesh_compression")) },
            glb { it.put("images", JSONArray().put(JSONObject().put("uri", "https://example.org/a.png"))) },
            glb { it.getJSONArray("buffers").getJSONObject(0).put("uri", "a.bin") },
            glb { it.getJSONObject("asset").put("version", "1.0") },
            glb { it.getJSONArray("nodes").getJSONObject(0).put("children", JSONArray().put(0)) },
            glb { it.getJSONArray("accessors").getJSONObject(1).put("count", 600) },
            glb(screen = listOf(0f, 4f, 0f)),
            ByteBuffer.wrap("not a model at all, only words".toByteArray()),
        )
        for (file in refused) assertThrows(BadTheatre::class.java) { TheatreModel.read(file) }
    }

    @Test
    fun `the theatres that come with the app are read, and their three seats are on their three tiers`() {
        for (theatre in Theatre.BUNDLED) {
            val file = File("../app/src/main/assets/${theatre.source}")
            assertTrue(file.length() > 1_000_000, "${file.name} is missing, or is an LFS pointer: run git lfs pull")
            val model = RandomAccessFile(file, "r").use { TheatreModel.read(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())) }
            assertEquals(12.38f, model.reach, 0.001f)
            assertEquals(0f, model.floors.getValue(Seat.FRONT), 0.05f)
            assertEquals(1.27f, model.floors.getValue(Seat.MIDDLE), 0.05f)
            assertEquals(2.55f, model.floors.getValue(Seat.BACK), 0.05f)
            assertTrue(model.animated)
        }
    }
}

class NftTheatresTest {

    private fun page(vararg items: JSONObject) = JSONObject().put("items", JSONArray(items.toList()))

    private fun item(metadata: JSONObject, id: String = "7") = JSONObject()
        .put("id", id).put("metadata", metadata)
        .put("token", JSONObject().put("address_hash", "0xABC").put("name", "Halls"))

    private fun find(vararg items: JSONObject) = NftTheatres.find(page(*items), "BASE", "Base")

    @Test
    fun `a model is found by its ending or by what it says it is`() {
        val found = find(
            item(JSONObject().put("name", "Hall").put("animation_url", "ipfs://cid/hall.glb")),
            item(
                JSONObject().put("properties", JSONObject().put("files", JSONArray().put(JSONObject().put("uri", "ar://xyz").put("type", "model/gltf-binary")))),
                id = "8",
            ),
        )
        assertEquals("https://ipfs.io/ipfs/cid/hall.glb", found[0].theatre.source)
        assertEquals("nft:BASE:0xabc:7", found[0].theatre.id)
        assertEquals("https://arweave.net/xyz", found[1].theatre.source)
        assertEquals("Halls #8", found[1].theatre.name)
        assertTrue(found.all { it.sure })
    }

    @Test
    fun `an address with no ending has to be asked`() {
        val found = find(item(JSONObject().put("animation_url", "ipfs://bare")))
        assertEquals(false, found.single().sure)
    }

    @Test
    fun `pictures, films and plain http are not theatres`() {
        assertTrue(
            find(
                item(JSONObject().put("image", "ipfs://cid/a.png")),
                item(JSONObject().put("animation_url", "ipfs://cid/a.mp4")),
                item(JSONObject().put("animation_url", "http://example.org/a.glb")),
                item(JSONObject().put("animation_url", "data:model/gltf-binary;base64,AAAA")),
            ).isEmpty(),
        )
    }

    @Test
    fun `the list is kept and read back, and a theatre that is gone gives way to the first bundled one`() {
        val held = Theatre("nft:BASE:0xabc:7", "Hall", "https://example.org/a.glb", "Base")
        assertEquals(listOf(held), Theatre.fromJson(Theatre.toJson(listOf(held))))
        assertEquals(held, Theatre.choose(held.id, Theatre.BUNDLED + held))
        assertEquals(Theatre.BUNDLED.first(), Theatre.choose(held.id, Theatre.BUNDLED))
    }
}
