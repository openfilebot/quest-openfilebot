package haven.mobile.core.cache

import cloud.filecoin.foc.cache.CarException
import cloud.filecoin.foc.cache.FblException
import cloud.filecoin.foc.cache.FblReader
import cloud.filecoin.foc.cache.FblSession
import java.io.IOException
import java.io.InterruptedIOException

/**
 * [PieceByteSource] over foc-cache 0.11.0's [FblSession] (or a bare [FblReader]
 * in unit tests): one large file stored as many pieces under a single root CID,
 * read back as one object.
 *
 * The bytes served are the file's stored bytes (FEE ciphertext for gated
 * records, plaintext for clear ones) exactly as they were sliced at upload —
 * no CAR envelope — so the player's CAR range source treats the source as a
 * raw blob and range-decrypts on top of it.
 *
 *  - Clamps reads past [totalBytes] to EOF per [PieceByteSource]'s contract.
 *  - Forwards [FblSession.notifyReadOffset] so demand-aware background leaf
 *    prefetch follows the playhead/extractor cursor and fills skipped leaves.
 *  - Implements [VerifiedCompletionSource] so `StreamingSession` fires residency
 *    and chapter/artwork hooks once every leaf piece resides on disk.
 *  - Preserves [InterruptedIOException] on thread interrupts (ExoPlayer seeks)
 *    and maps [FblException] / [CarException] to [IOException].
 */
class FblPieceSource private constructor(
    private val reader: FblReader,
    private val session: FblSession?,
) : PieceByteSource, VerifiedCompletionSource {

    constructor(reader: FblReader) : this(reader, null)
    constructor(session: FblSession) : this(session.reader, session)

    @Volatile
    private var cachedTotal: Long? = null

    override val totalBytes: Long?
        get() = cachedTotal ?: runCatching { reader.size() }
            .getOrNull()?.also { cachedTotal = it }

    override val isComplete: Boolean
        get() = session?.isComplete ?: true

    @Throws(IOException::class)
    override fun readAt(offset: Long, length: Int): ByteArray {
        if (offset < 0 || length < 0) throw IOException("Negative read at $offset/$length")
        if (length == 0) return ByteArray(0)
        val total = awaitTotalBytes()
        if (offset >= total) return ByteArray(0)
        val clamped = minOf(length.toLong(), total - offset).toInt()
        session?.notifyReadOffset(offset)
        return readExact(offset, clamped)
    }

    @Throws(IOException::class)
    override fun awaitTotalBytes(): Long {
        cachedTotal?.let { return it }
        return try {
            reader.size().also { cachedTotal = it }
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: IOException) {
            throw e
        } catch (e: FblException) {
            throw IOException("FBL total size unavailable: ${e.message}", e)
        } catch (e: CarException) {
            throw IOException("FBL CAR size failed: ${e.message}", e)
        }
    }

    override fun onVerifiedComplete(listener: () -> Unit): AutoCloseable {
        val active = session
        if (active != null) return active.onVerifiedComplete(listener)
        listener()
        return AutoCloseable {}
    }

    override fun close() {
        session?.close()
    }

    private fun readExact(offset: Long, length: Int): ByteArray = try {
        reader.readAt(offset, length)
    } catch (e: InterruptedIOException) {
        throw e
    } catch (e: IOException) {
        throw e
    } catch (e: FblException) {
        throw IOException("FBL read failed at $offset/$length: ${e.message}", e)
    } catch (e: CarException) {
        throw IOException("FBL CAR unwrap failed at $offset/$length: ${e.message}", e)
    }
}
