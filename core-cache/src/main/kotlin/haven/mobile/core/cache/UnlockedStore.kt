package haven.mobile.core.cache

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import haven.mobile.core.domain.error.HavenError
import haven.mobile.core.wallet.WalletSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One unlocked file on the device. [name] is what [unlockedNameOf] makes of its piece CID, and is
 * accepted wherever [UnlockedStore] takes one.
 */
data class UnlockedCopy(val name: String, val bytes: Long, val lastUsedMillis: Long)

/**
 * The name a piece's unlocked file goes by. A piece CID comes from a remote record, so it is treated
 * as untrusted: anything that could be a path is replaced. Naming a name gives the same name.
 */
fun unlockedNameOf(pieceCid: String): String =
    pieceCid.map { char -> if (char.isLetterOrDigit() || char == '-' || char == '_') char else '_' }
        .joinToString("")
        .take(MAX_NAME_LENGTH)

private const val MAX_NAME_LENGTH = 96

/**
 * Durable store for decrypted media when "Keep unlocked content on this device" is enabled.
 *
 * Kept separate from [HavenCache] so the raw fetched piece (ciphertext) and the decrypted
 * playable file are independent artifacts:
 *  - Fetching a piece into [HavenCache] never requires a key or signature, and a failed
 *    signature or canister call never discards an already-downloaded piece.
 *  - Turning "Keep unlocked content on this device" off deletes only this store, leaving raw
 *    cached downloads intact in [HavenCache].
 *  - Lives under `filesDir/unlocked/<wallet>/` (not `cacheDir`, so the OS does not purge it),
 *    and is wiped unconditionally on disconnect alongside [PlaintextSpool].
 */
interface UnlockedStore {
    /** Completed unlocked file for [pieceCid], or null if not stored. */
    suspend fun find(pieceCid: String): File?

    /** True when an unlocked file for [pieceCid] is stored for the active identity. */
    suspend fun exists(pieceCid: String): Boolean

    /**
     * Atomically writes [chunks] to `<pieceCid>.bin` via a `.part` file and returns the file.
     */
    suspend fun write(
        pieceCid: String,
        chunks: Flow<ByteArray>,
        onBytesWritten: (Long) -> Unit = {},
    ): Result<File>

    suspend fun evict(pieceCid: String)

    suspend fun clearFor(walletAddress: String)

    /** Bytes of unlocked content held for the active identity. */
    suspend fun usedBytes(): Long = 0L

    /** Every unlocked file held for the active identity, so room can be made among them. */
    suspend fun copies(): List<UnlockedCopy> = emptyList()

    /** [pieceCid] was opened just now. Looking whether it exists does not count as that. */
    suspend fun touch(pieceCid: String) {}

    /** Whether [bytes] more would leave the device itself enough to work with. */
    suspend fun hasRoomFor(bytes: Long): Boolean = true
}

@Singleton
class UnlockedStoreImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletSession: WalletSession,
) : UnlockedStore {

    private fun storedFiles(): Array<File> {
        val wallet = walletSession.address.value ?: return emptyArray()
        return directoryFor(wallet)
            .listFiles { file -> file.isFile && file.name.endsWith(UNLOCKED_SUFFIX) }
            ?: emptyArray()
    }

    override suspend fun usedBytes(): Long = withContext(Dispatchers.IO) {
        storedFiles().sumOf { it.length() }
    }

    override suspend fun copies(): List<UnlockedCopy> = withContext(Dispatchers.IO) {
        storedFiles().map { UnlockedCopy(it.name.removeSuffix(UNLOCKED_SUFFIX), it.length(), it.lastModified()) }
    }

    override suspend fun touch(pieceCid: String) {
        withContext(Dispatchers.IO) {
            runCatching { fileFor(pieceCid)?.takeIf { it.isFile }?.setLastModified(System.currentTimeMillis()) }
        }
    }

    override suspend fun hasRoomFor(bytes: Long): Boolean = withContext(Dispatchers.IO) {
        context.filesDir.usableSpace - bytes >= LEAVE_FREE_BYTES
    }

    override suspend fun find(pieceCid: String): File? = withContext(Dispatchers.IO) {
        val file = fileFor(pieceCid) ?: return@withContext null
        if (!file.isFile || file.length() == 0L) return@withContext null
        file
    }

    override suspend fun exists(pieceCid: String): Boolean = find(pieceCid) != null

    override suspend fun write(
        pieceCid: String,
        chunks: Flow<ByteArray>,
        onBytesWritten: (Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        val target = fileFor(pieceCid)
            ?: return@withContext Result.failure(HavenError.WalletNotConnected("No wallet connected"))
        val partial = File(target.parentFile, "${target.name}$PARTIAL_SUFFIX")

        var written = 0L
        try {
            target.parentFile?.mkdirs()
            if (partial.exists()) partial.delete()

            partial.outputStream().buffered(BUFFER_BYTES).use { sink ->
                chunks.collect { chunk ->
                    sink.write(chunk)
                    written += chunk.size
                    onBytesWritten(written)
                }
                sink.flush()
            }

            if (written == 0L) {
                partial.delete()
                return@withContext Result.failure(HavenError.CacheMiss("Unlock produced no bytes"))
            }

            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) {
                Timber.w(
                    "UnlockedStore: rename failed cid=%s written=%d partial=%s target=%s",
                    pieceCid,
                    written,
                    partial.absolutePath,
                    target.absolutePath,
                )
                partial.delete()
                return@withContext Result.failure(
                    HavenError.CacheWriteFailed("Could not finalise unlocked content for $pieceCid"),
                )
            }
            Result.success(target)
        } catch (e: Exception) {
            Timber.w(e, "UnlockedStore: write failed cid=%s written=%d", pieceCid, written)
            runCatching { partial.delete() }
            Result.failure(
                when (e) {
                    is HavenError -> e
                    else -> HavenError.CacheWriteFailed(
                        "${e.javaClass.simpleName}: ${e.message ?: "Unlock write failed for $pieceCid"}",
                        e,
                    )
                },
            )
        }
    }

    override suspend fun evict(pieceCid: String) {
        withContext(Dispatchers.IO) {
            runCatching { fileFor(pieceCid)?.delete() }
        }
    }

    override suspend fun clearFor(walletAddress: String) {
        withContext(Dispatchers.IO) {
            runCatching {
                wipeDir(File(context.filesDir, DIRECTORY), walletAddress)
                // Also clean up the legacy foc-unlocked directory from before raw/unlocked stores were split.
                wipeDir(File(context.filesDir, LEGACY_DIRECTORY), walletAddress)
            }
        }
    }

    private fun wipeDir(parent: File, walletAddress: String) {
        val lower = unlockedNameOf(walletAddress).lowercase()
        parent.listFiles()?.filter {
            it.isDirectory && it.name.equals(lower, ignoreCase = true)
        }?.forEach { it.deleteRecursively() }
        File(parent, lower).deleteRecursively()
    }

    private fun fileFor(pieceCid: String): File? {
        val wallet = walletSession.address.value ?: return null
        return File(directoryFor(wallet), "${unlockedNameOf(pieceCid)}$UNLOCKED_SUFFIX")
    }

    private fun directoryFor(walletAddress: String): File {
        val parent = File(context.filesDir, DIRECTORY)
        val lower = unlockedNameOf(walletAddress).lowercase()
        val canonical = File(parent, lower)
        if (canonical.isDirectory) return canonical
        parent.listFiles()?.firstOrNull {
            it.isDirectory && it.name.equals(lower, ignoreCase = true)
        }?.let { return it }
        return canonical
    }

    private companion object {
        const val DIRECTORY = "unlocked"
        const val LEGACY_DIRECTORY = "foc-unlocked"
        const val UNLOCKED_SUFFIX = ".bin"
        const val PARTIAL_SUFFIX = ".part"
        const val BUFFER_BYTES = 64 * 1024

        /** A device with no room left misbehaves everywhere, not only here. */
        const val LEAVE_FREE_BYTES = 1L shl 30
    }
}
