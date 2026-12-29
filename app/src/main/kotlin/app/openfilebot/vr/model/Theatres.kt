package app.openfilebot.vr.model

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.openfilebot.vr.viewing.BadTheatre
import app.openfilebot.vr.viewing.NftTheatres
import app.openfilebot.vr.viewing.Theatre
import app.openfilebot.vr.viewing.TheatreModel
import haven.mobile.core.collections.EvmEndpoints
import haven.mobile.core.domain.HavenChain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * The theatres on offer: the ones that come with the app, and any GLB the signed-in wallet holds.
 *
 * The wallet is looked up on the same networks as film access, the ones switched on in Settings.
 * Both kinds are opened the same way, by [open]. A wallet's list and files are kept in a folder of
 * its own, which leaves with the wallet.
 */
@Stable
class Theatres(
    private val scope: CoroutineScope,
    private val context: Context,
    private val address: StateFlow<String?>,
    private val chains: Flow<Set<HavenChain>>,
    private val endpoints: EvmEndpoints,
) {
    /** A model checked and ready for the scene to load. */
    class Opened(val uri: Uri, val model: TheatreModel)

    private val mutable = MutableStateFlow(Theatre.BUNDLED)
    val offered: StateFlow<List<Theatre>> = mutable.asStateFlow()

    /** What there is to say about one theatre: how far it has come, or why it would not open. */
    val notes = mutableStateMapOf<String, String>()

    /** The networks that are on but could not be searched the last time. */
    var unsearched by mutableStateOf(emptyList<String>())
        private set

    private var on = emptySet<HavenChain>()
    private var looking: Job? = null

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        // A redirect from https to http is not followed.
        .followSslRedirects(false)
        .build()

    private val root = File(context.filesDir, "theatres")
    private fun folder(owner: String) = File(root, owner.lowercase())

    fun start() {
        scope.launch {
            combine(address, chains, ::Pair).collectLatest { (owner, enabled) ->
                looking?.cancel()
                on = enabled
                notes.clear()
                unsearched = emptyList()
                val labels = enabled.map { it.label }
                mutable.value = Theatre.BUNDLED + (owner?.let { kept(it) }.orEmpty()).filter { it.network in labels }
                if (owner != null) refresh()
            }
        }
    }

    private suspend fun kept(owner: String): List<Theatre> = withContext(Dispatchers.IO) {
        File(folder(owner), LIST).takeIf { it.isFile }?.let { Theatre.fromJson(it.readText()) } ?: emptyList()
    }

    /** Asks the indexers what the wallet holds now. */
    fun refresh() {
        val owner = address.value ?: return
        if (looking?.isActive == true) return
        looking = scope.launch {
            val found = withContext(Dispatchers.IO) { look(owner) } ?: return@launch
            if (address.value != owner) return@launch
            mutable.value = Theatre.BUNDLED + found
            withContext(Dispatchers.IO) {
                val folder = folder(owner).apply { mkdirs() }
                File(folder, LIST).writeText(Theatre.toJson(found))
            }
        }
    }

    /** Null when no network could be asked, so that what is kept stands. */
    private suspend fun look(owner: String): List<Theatre>? = coroutineScope {
        val before = kept(owner)
        val asked = HavenChain.entries.filter { it in on }
        val answers = asked.map { chain ->
            async {
                runCatching { indexed(chain, owner) }
                    .onFailure { if (it is CancellationException) throw it else Timber.w("no answer for %s", chain.label) }
                    .getOrNull()
            }
        }.awaitAll()
        // A network that did not answer keeps what it said last time.
        val silent = asked.filterIndexed { i, _ -> answers[i] == null }.map { it.label }
        withContext(Dispatchers.Main) { unsearched = silent }
        if (answers.all { it == null }) return@coroutineScope null
        var probes = MOST_PROBES
        val held = answers.filterNotNull().flatten()
            .filter { it.sure || (probes-- > 0 && startsAsGlb(it.theatre.source)) }
            .map { it.theatre }
        (held + before.filter { it.network in silent }).distinctBy { it.id }.take(MOST_OFFERED)
    }

    private fun indexed(chain: HavenChain, owner: String): List<NftTheatres.Find> {
        val finds = ArrayList<NftTheatres.Find>()
        var next: JSONObject? = null
        for (page in 0 until MOST_PAGES) {
            val url = endpoints.nftUrl(chain).toHttpUrl().newBuilder()
                .addPathSegments("api/v2/addresses/$owner/nft")
                .addQueryParameter("type", "ERC-721,ERC-1155")
            next?.let { params -> params.keys().forEach { url.addQueryParameter(it, params.opt(it).toString()) } }
            val answer = client.newCall(Request.Builder().url(url.build()).build()).execute().use { response ->
                // An address the chain has never seen is not an error worth keeping old finds for.
                if (response.code == 404) return finds
                if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                JSONObject(response.body.string())
            }
            finds += NftTheatres.find(answer, chain.name, chain.label)
            next = answer.optJSONObject("next_page_params") ?: break
        }
        return finds
    }

    private fun startsAsGlb(url: String): Boolean = runCatching {
        client.newCall(Request.Builder().url(url).header("Range", "bytes=0-3").build()).execute().use { response ->
            response.isSuccessful && response.body.source().let { it.request(4) && it.readUtf8(4) == "glTF" }
        }
    }.getOrDefault(false)

    /**
     * Gets [theatre] ready: fetched if it has to be, read through and checked. Throws [BadTheatre]
     * or [IOException], having noted why for the viewer.
     */
    suspend fun open(theatre: Theatre): Opened = try {
        notes[theatre.id] = "Opening"
        val opened = if (theatre.bundled) {
            withContext(Dispatchers.IO) { bundled(theatre) }
        } else {
            val file = fetched(theatre)
            withContext(Dispatchers.IO) { Opened(Uri.fromFile(file), TheatreModel.read(map(file))) }
        }
        notes.remove(theatre.id)
        opened
    } catch (e: CancellationException) {
        notes.remove(theatre.id)
        throw e
    } catch (e: Exception) {
        notes[theatre.id] = (e as? BadTheatre)?.message ?: "It could not be fetched."
        throw e
    }

    fun failed(theatre: Theatre) {
        notes[theatre.id] = "The headset could not draw it."
    }

    private fun bundled(theatre: Theatre): Opened = context.assets.openFd(theatre.source).use { asset ->
        FileInputStream(asset.fileDescriptor).use { stream ->
            val bytes = stream.channel.map(FileChannel.MapMode.READ_ONLY, asset.startOffset, asset.length)
            Opened(Uri.parse("apk://${theatre.source}"), TheatreModel.read(bytes))
        }
    }

    private fun map(file: File): ByteBuffer = FileInputStream(file).use {
        it.channel.map(FileChannel.MapMode.READ_ONLY, 0, file.length())
    }

    private suspend fun fetched(theatre: Theatre): File {
        val owner = address.value ?: throw IOException("nobody is signed in")
        val folder = folder(owner)
        val name = MessageDigest.getInstance("SHA-256").digest(theatre.source.toByteArray()).joinToString("") { "%02x".format(it) }
        val file = File(folder, "$name.glb")
        if (file.isFile) {
            file.setLastModified(System.currentTimeMillis())
            return file
        }
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val part = File(folder, "$name.part")
            val ready = File(folder, "$name.ready")
            try {
                client.newCall(Request.Builder().url(theatre.source).build()).execute().use { download(it, part, theatre.id) }
                prepare(part, ready)
                if (!ready.renameTo(file)) throw IOException("could not keep the file")
            } finally {
                part.delete()
                ready.delete()
            }
            // Models are large: only the last few used are kept.
            folder.listFiles { it -> it.extension == "glb" }.orEmpty()
                .sortedByDescending { it.lastModified() }.drop(MOST_KEPT).forEach { it.delete() }
        }
        return file
    }

    private suspend fun download(response: Response, into: File, id: String) {
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        val length = response.body.contentLength()
        if (length > MOST_BYTES) throw BadTheatre("It is too large for the headset.")
        var copied = 0L
        var told = -1L
        into.outputStream().use { out ->
            val input = response.body.byteStream()
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                copied += read
                if (copied > MOST_BYTES) throw BadTheatre("It is too large for the headset.")
                out.write(buffer, 0, read)
                val step = copied shr 20
                if (step != told) {
                    told = step
                    withContext(Dispatchers.Main) {
                        notes[id] = if (length > 0) "Fetching, ${copied * 100 / length}%" else "Fetching, $step MB"
                    }
                }
                kotlin.coroutines.coroutineContext.ensureActive()
            }
        }
    }

    /** Checks a download and makes it like every other theatre. */
    private fun prepare(from: File, into: File) {
        val rewrite = TheatreModel.prepare(map(from))
        if (rewrite == null) {
            from.copyTo(into, overwrite = true)
            return
        }
        val (head, rest) = rewrite
        into.outputStream().channel.use { out ->
            for (part in listOf(ByteBuffer.wrap(head), rest)) while (part.hasRemaining()) out.write(part)
        }
    }

    suspend fun forget(owner: String) = withContext(Dispatchers.IO) {
        if (!folder(owner).deleteRecursively()) Timber.w("a wallet's theatres could not all be removed")
    }

    private companion object {
        const val LIST = "list.json"
        const val MOST_PAGES = 6
        const val MOST_PROBES = 16
        const val MOST_OFFERED = 24
        const val MOST_KEPT = 3
        const val MOST_BYTES = 256L * 1024 * 1024
    }
}
