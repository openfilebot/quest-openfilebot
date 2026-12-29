package app.openfilebot.vr.viewing

import org.json.JSONArray
import org.json.JSONObject

/**
 * A place to watch in: a GLB that comes with the app, or one a wallet holds.
 *
 * @property source a path in the app's assets, or an https address.
 */
data class Theatre(val id: String, val name: String, val source: String, val network: String? = null) {
    val bundled: Boolean get() = network == null

    companion object {
        /** No model: black, or your own room. */
        const val VOID = "void"

        val BUNDLED = listOf(
            Theatre("hollow-hill", "Hollow Hill Cemetery", "theatres/Hollow_Hill_Cemetery.glb"),
            Theatre("abyssal-observatory", "Abyssal Observatory", "theatres/Abyssal_Observatory.glb"),
        )

        /** The one asked for, or the first that comes with the app when a wallet no longer offers it. */
        fun choose(id: String, offered: List<Theatre>): Theatre = offered.firstOrNull { it.id == id } ?: BUNDLED.first()

        fun toJson(theatres: List<Theatre>): String = JSONArray(
            theatres.map { JSONObject().put("id", it.id).put("name", it.name).put("source", it.source).put("network", it.network) },
        ).toString()

        fun fromJson(text: String): List<Theatre> = runCatching {
            val array = JSONArray(text)
            (0 until array.length()).map { i ->
                val o = array.getJSONObject(i)
                Theatre(o.getString("id"), o.getString("name"), o.getString("source"), o.getString("network"))
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Finds theatres in what an indexer says a wallet holds (Blockscout's
 * `/api/v2/addresses/{address}/nft`). Nothing here is trusted: a find is only a place to look, and
 * the file is checked when it arrives.
 */
object NftTheatres {

    /** @property sure the item says it is a GLB. Otherwise the first bytes have to be asked for. */
    data class Find(val theatre: Theatre, val sure: Boolean)

    private const val GLB_TYPE = "model/gltf-binary"
    private val MODEL_KEYS = listOf("animation_url", "model_url", "model", "glb")
    private val OTHER_MEDIA = listOf("video", "audio", "image", "html")

    fun find(page: JSONObject, chain: String, network: String): List<Find> {
        val items = page.optJSONArray("items") ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            val metadata = item.optJSONObject("metadata") ?: JSONObject()
            val (address, sure) = model(item, metadata) ?: return@mapNotNull null
            val token = item.optJSONObject("token") ?: JSONObject()
            val contract = text(token, "address_hash") ?: text(token, "address") ?: return@mapNotNull null
            val number = text(item, "id") ?: return@mapNotNull null
            val name = text(metadata, "name") ?: "${text(token, "name") ?: "Untitled"} #${number.take(8)}"
            Find(Theatre("nft:$chain:${contract.lowercase()}:$number", name.take(60), address, network), sure)
        }
    }

    private fun model(item: JSONObject, metadata: JSONObject): Pair<String, Boolean>? {
        // Lists of files say what each one is.
        val lists = listOfNotNull(metadata.optJSONObject("properties")?.optJSONArray("files"), metadata.optJSONArray("files"), metadata.optJSONArray("assets"))
        for (list in lists) for (i in 0 until list.length()) {
            val file = list.optJSONObject(i) ?: continue
            val address = web(text(file, "uri") ?: text(file, "url") ?: continue) ?: continue
            val type = text(file, "type") ?: text(file, "mimeType")
            if (type == GLB_TYPE || isGlb(address)) return address to true
        }
        var unsure: String? = null
        for (from in listOf(item, metadata)) for (key in MODEL_KEYS) {
            val address = web(text(from, key) ?: continue) ?: continue
            if (isGlb(address)) return address to true
            val type = text(item, "animation_media_type") ?: text(metadata, "mimeType")
            if (type == GLB_TYPE) return address to true
            val last = address.substringBefore('?').substringBefore('#').substringAfterLast('/')
            if (unsure == null && '.' !in last && OTHER_MEDIA.none { type?.contains(it) == true }) unsure = address
        }
        return unsure?.let { it to false }
    }

    private fun isGlb(address: String): Boolean =
        address.substringBefore('#').let { it.substringBefore('?').endsWith(".glb", true) || it.endsWith(".glb", true) }

    /** An https address for [uri], or null when it is nothing that may be fetched. */
    fun web(uri: String): String? = when {
        uri.startsWith("https://") -> uri
        uri.startsWith("ipfs://") -> "https://ipfs.io/ipfs/" + uri.removePrefix("ipfs://").removePrefix("ipfs/")
        uri.startsWith("ar://") -> "https://arweave.net/" + uri.removePrefix("ar://")
        else -> null
    }

    private fun text(from: JSONObject, key: String): String? =
        (from.opt(key) as? String)?.takeIf { it.isNotBlank() }
}
