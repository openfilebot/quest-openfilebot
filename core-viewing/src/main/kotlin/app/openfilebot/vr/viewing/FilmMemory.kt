package app.openfilebot.vr.viewing

import org.json.JSONArray
import org.json.JSONObject

/** What the theatre remembers about one film. Null means "nothing chosen: use the usual". */
data class FilmMemory(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val watched: Boolean = false,
    val updatedAtMs: Long = 0L,
    /** Set only when the viewer chose it; a guess is made afresh each time. */
    val format: FilmFormat? = null,
    val theatre: String? = null,
    val seat: Seat? = null,
    /** Size against the seat's own, 100 = as it comes. */
    val sizePercent: Int? = null,
    val curved: Boolean? = null,
    val aspect: AspectChoice? = null,
    /** 180° and fisheye only: how far the picture is brought nearer. */
    val zoomPercent: Int? = null,
    val oneEye: Boolean = false,
    /** Track labels as the player reports them. [CAPTIONS_OFF] means turned off on purpose. */
    val audioTrack: String? = null,
    val captionTrack: String? = null,
) {
    companion object {
        const val CAPTIONS_OFF = "off"
    }
}

/**
 * The file format. Unknown names and fields from another version are skipped, never fatal: the worst
 * a damaged entry can do is make one film start from the beginning.
 */
object FilmMemoryCodec {
    private const val VERSION = 1

    /** Oldest entries are dropped past this. */
    const val MAX_FILMS = 5_000

    fun encode(films: Map<String, FilmMemory>): String {
        val list = JSONArray()
        films.entries.sortedByDescending { it.value.updatedAtMs }.take(MAX_FILMS).forEach { (key, m) ->
            val o = JSONObject()
                .put("key", key)
                .put("pos", m.positionMs)
                .put("dur", m.durationMs)
                .put("at", m.updatedAtMs)
            if (m.watched) o.put("seen", true)
            m.format?.let {
                o.put("proj", it.projection.name).put("stereo", it.stereo.name)
                if (it.projection == Projection.FISHEYE) o.put("lens", it.lensDegrees)
            }
            m.theatre?.let { o.put("theatre", it) }
            m.seat?.let { o.put("seat", it.name) }
            m.sizePercent?.let { o.put("size", it) }
            m.curved?.let { o.put("curved", it) }
            m.aspect?.let { o.put("aspect", it.name) }
            m.zoomPercent?.let { o.put("zoom", it) }
            if (m.oneEye) o.put("oneEye", true)
            m.audioTrack?.let { o.put("audio", it) }
            m.captionTrack?.let { o.put("captions", it) }
            list.put(o)
        }
        return JSONObject().put("v", VERSION).put("films", list).toString()
    }

    fun decode(text: String): Map<String, FilmMemory> {
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        if (root.optInt("v", 0) != VERSION) return emptyMap()
        val list = root.optJSONArray("films") ?: return emptyMap()
        val films = LinkedHashMap<String, FilmMemory>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val key = o.optString("key").takeIf { it.isNotBlank() } ?: continue
            val projection = named<Projection>(o, "proj")
            val stereo = named<Stereo>(o, "stereo")
            val lens = int(o, "lens")?.takeIf { it in Fisheye.POSSIBLE } ?: Fisheye.USUAL
            films[key] = FilmMemory(
                positionMs = o.optLong("pos", 0L).coerceAtLeast(0L),
                durationMs = o.optLong("dur", 0L).coerceAtLeast(0L),
                watched = o.optBoolean("seen", false),
                updatedAtMs = o.optLong("at", 0L),
                format = if (projection != null && stereo != null) FilmFormat(projection, stereo, lens) else null,
                theatre = o.optString("theatre").ifEmpty { null },
                seat = named<Seat>(o, "seat"),
                sizePercent = int(o, "size"),
                curved = if (o.has("curved")) o.optBoolean("curved") else null,
                aspect = named<AspectChoice>(o, "aspect"),
                zoomPercent = int(o, "zoom"),
                oneEye = o.optBoolean("oneEye", false),
                audioTrack = text(o, "audio"),
                captionTrack = text(o, "captions"),
            )
        }
        return films
    }

    private inline fun <reified T : Enum<T>> named(o: JSONObject, field: String): T? =
        enumValues<T>().firstOrNull { it.name == o.optString(field) }

    private fun int(o: JSONObject, field: String): Int? = if (o.has(field)) o.optInt(field) else null

    private fun text(o: JSONObject, field: String): String? = o.optString(field).takeIf { it.isNotEmpty() }
}
