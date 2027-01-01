package haven.mobile.core.cache

import cloud.filecoin.foc.cache.FocChain
import cloud.filecoin.foc.cache.PieceRef
import cloud.filecoin.foc.cache.PieceTransform
import haven.mobile.core.domain.ContentCacheStatus
import kotlinx.coroutines.flow.Flow
import java.io.File

interface HavenCache {
    /** Null only for an unidentified layout. Authentication and retrieval errors propagate. */
    suspend fun openAuthenticated(
        piece: PieceRef,
        key: ByteArray,
        policy: cloud.filecoin.foc.cache.RetrievalPolicy = cloud.filecoin.foc.cache.RetrievalPolicy.LocalFirst,
    ): cloud.filecoin.foc.cache.FeePlayback? {
        if (policy != cloud.filecoin.foc.cache.RetrievalPolicy.LocalFirst) {
            throw java.io.IOException("Restricted playback unavailable")
        }
        return null
    }

    /** Verified, open logical bytes for cached single-block playback. Null means not applicable. */
    suspend fun openPlaybackRaw(piece: PieceRef): cloud.filecoin.foc.cache.RawContentReader? = null

    /**
     * Best-effort pre-fill of the on-chain SP registry for [chains], at session start, so the
     * first piece miss is not the call that pays for the registry read. No per-piece probes;
     * never throws. Default no-op so fakes and tests need not implement it.
     */
    suspend fun warmupProviders(chains: List<FocChain>) {}

    suspend fun get(ref: PieceRef): Result<ByteArray>
    fun stream(ref: PieceRef): Flow<ByteArray>

    /**
     * Live variant of [stream]: emits the piece's contiguous prefix while foc's fanout
     * transfer is still running (foc-cache 0.7.0), or streams verified FBL leaf payloads
     * concatenated in order when [ref] is an FBL manifest piece (foc-cache 0.11.0).
     * Defaults to [stream] so fakes and tests need not implement it.
     */
    fun streamLive(ref: PieceRef): Flow<ByteArray> = stream(ref)

    /**
     * The piece as a local file. On a miss it's fetched and [transform]ed once, and the output is
     * what's kept. In unlocked mode pass `decryptOnStore` for every gated piece — the store holds one
     * form per piece and doesn't record which.
     */
    suspend fun file(ref: PieceRef, transform: PieceTransform? = null): Result<File>

    /** True when the cache keeps gated pieces decrypted ("Keep unlocked content on this device"). */
    suspend fun storesUnlocked(): Boolean
    /**
     * Point-in-time: could a fetch of [ref] be served now (local hit or a provider
     * answering the headers-only probe)? Gate paid key acquisition on this — a
     * `false` must never be followed by a Haven-AOL canister call for the piece.
     */
    suspend fun isAvailable(ref: PieceRef): Boolean

    /**
     * True iff the full content for [pieceCid] resides locally (for an FBL manifest piece,
     * requires the manifest AND every indexed leaf piece to be cached on disk).
     */
    suspend fun exists(pieceCid: String): Boolean

    /**
     * Multi-piece-aware local cache status for [pieceCid]:
     *  - [ContentCacheStatus.UNCACHED] when absent, or when [pieceCid] is an FBL manifest
     *    whose leaf pieces have not been cached yet (`MANIFEST_ONLY`);
     *  - [ContentCacheStatus.PARTIAL] when some, but not all, FBL leaf pieces reside locally;
     *  - [ContentCacheStatus.CACHED] when a single-piece item or every leaf of an FBL item
     *    resides locally.
     */
    suspend fun cacheStatus(pieceCid: String): ContentCacheStatus =
        if (exists(pieceCid)) ContentCacheStatus.CACHED else ContentCacheStatus.UNCACHED

    /**
     * Declared stored-byte total from a locally cached FBL manifest, or `null` when [ref]
     * is not cached or is not an FBL manifest. UI progress hint only.
     */
    suspend fun declaredContentBytes(ref: PieceRef): Long? = null

    suspend fun fetch(ref: PieceRef): Result<Unit>

    /**
     * Opens [ref] for streaming playback over foc-cache's fanout: the caller collects
     * [stream] into the returned [StreamedPieceFile] (see [StreamedPieceHandle]) while
     * the player reads the prefix that has landed. Returns null when the piece is
     * already cached whole — callers then use the [file] path. Retrieval itself stays
     * inside foc (multi-provider fanout, hedging, failover); this only stages the
     * arriving bytes in a readable file. Never blocks on the full download.
     */
    suspend fun openStreamed(ref: PieceRef): StreamedPieceHandle? = null

    /**
     * Opens [ref] as a demand-prioritized random-access [PieceByteSource] (foc-cache 0.8.0
     * `openSeekable`): reads at any offset fetch their blocks first while background
     * prefetch continues, and the transfer still verifies the whole piece before install.
     * Returns null when the piece is already cached whole — callers then use the [file]
     * path. Closing the source detaches this handle; a shared transfer with other
     * consumers attached continues uninterrupted.
     */
    suspend fun openSeekablePiece(ref: PieceRef): PieceByteSource? = null

    /**
     * Opens a file stored as many pieces under one FBL root CID (`fbl-v1`) as a
     * random-access [PieceByteSource] over its stored bytes (foc-cache 0.10.0
     * `openFbl`): [manifestRef] locates the manifest piece — for gated Haven
     * records the existing `piece` locator already points at it — whose index
     * block rebuilds the ordered leaf→piece list. Returns null when [rootCid]
     * is not an FBL root candidate or the fetched piece carries no index block,
     * so callers keep their legacy single-piece path. Defaults to null so fakes
     * and tests need not implement it.
     */
    suspend fun openFblPiece(manifestRef: PieceRef): PieceByteSource? = null
    suspend fun remove(pieceCid: String)
    suspend fun space(): CacheSpace
    suspend fun clearFor(walletAddress: String)

    /** Deletes decrypted content for [walletAddress], whatever the current mode. */
    suspend fun clearUnlockedFor(walletAddress: String)
    suspend fun clearExpiredFor(walletAddress: String)
}