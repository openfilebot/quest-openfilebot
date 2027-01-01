package app.ipfsmedia.core.player

import app.ipfsmedia.core.library.AccessState
import app.ipfsmedia.core.library.AppScope
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.OfflineState
import app.ipfsmedia.core.library.UserMessage
import app.ipfsmedia.core.userdata.UserDataRepository
import haven.mobile.core.cache.HavenCache
import haven.mobile.core.cache.PlaintextSpool
import haven.mobile.core.cache.SpoolPins
import haven.mobile.core.cache.UnlockedStore
import haven.mobile.core.cache.mirror.MediaRepository
import haven.mobile.core.domain.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import javax.inject.Inject
import javax.inject.Singleton

/** Where a requested download stands. A record with nothing in progress is absent from the map. */
sealed interface DownloadState {
    data object Queued : DownloadState
    data object Paused : DownloadState
    /** `foc-cache` reports nothing while it fetches, so there is no fraction to show. */
    data object Running : DownloadState

    /** Unlocking it for offline storage needs a signature the user has not agreed to yet. */
    data object NeedsSignature : DownloadState

    data class Failed(val message: UserMessage) : DownloadState
}

/** What this identity's content takes up on the device. */
data class StorageUse(
    /** Raw pieces cached via `foc-cache`. */
    val cacheUsedBytes: Long,
    /** The room the piece cache may use; what it was sized to when the setting is automatic. */
    val cacheQuotaBytes: Long,
    val cachedItems: Int,
    /** Unlocked copies staged for playback or kept unlocked on the device. */
    val stagedBytes: Long,
    /** The part of [stagedBytes] the user asked to keep, which is never removed to make room. */
    val keptBytes: Long,
) {
    /** Everything there is, which is what the room is for. */
    val usedBytes: Long get() = cacheUsedBytes + stagedBytes
}

/**
 * "Download": have an upload on the device before it is wanted (docs/PLAN.md §9).
 *
 * Raw pieces are always fetched into [HavenCache] first without needing a signature, so network
 * bytes are preserved on disk regardless of whether key acquisition later succeeds or fails:
 *  - With "Keep unlocked content on this device" off, fetching the piece is the whole download
 *    (plus opportunistic song-list extraction when no signature is needed).
 *  - With "Keep unlocked content on this device" on, the fetched piece is then run through
 *    [MediaStager] to materialize the durable unlocked copy in [UnlockedStore]. If signing or
 *    the canister fails, retrying skips the download and only retries unlocking.
 */
@Singleton
class Downloads @Inject constructor(
    private val havenCache: HavenCache,
    private val unlockedStore: UnlockedStore,
    private val plaintextSpool: PlaintextSpool,
    private val spoolPins: SpoolPins,
    private val mediaRepository: MediaRepository,
    private val library: LibraryRepository,
    private val stager: MediaStager,
    private val userData: UserDataRepository,
    private val room: RoomKeeper,
    @AppScope private val scope: CoroutineScope,
) {
    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states

    /** Guarded by itself. */
    private val jobs = HashMap<String, Job>()
    private val pending = ArrayDeque<String>()
    private val permits = Semaphore(MAX_CONCURRENT)
    private val removing = mutableSetOf<String>()
    private val approveFlags = HashMap<String, Boolean>()

    /**
     * Starts downloading [recordKey]; does nothing if it is already running.
     *
     * @param approveSignature the user has read why a signature is needed and agreed to one.
     */
    fun download(recordKey: String, approveSignature: Boolean = false) {
        synchronized(jobs) {
            if (recordKey in jobs || recordKey in pending || recordKey in removing) return
            pending.addLast(recordKey)
            approveFlags[recordKey] = approveSignature
            _states.update { it + (recordKey to DownloadState.Queued) }
        }
        pump()
    }

    fun downloadAll(recordKeys: Collection<String>) { recordKeys.forEach { download(it) } }

    fun prepareAll(recordKeys: Collection<String>) = downloadAll(recordKeys)

    fun pause(recordKey: String) {
        val active = synchronized(jobs) {
            if (!pending.remove(recordKey) && recordKey !in jobs) return
            val job = jobs.remove(recordKey)
            _states.update { it + (recordKey to DownloadState.Paused) }
            job
        }
        active?.cancel()
        pump()
    }

    fun resume(recordKey: String) {
        val approved = synchronized(jobs) {
            if (_states.value[recordKey] != DownloadState.Paused) return
            approveFlags[recordKey] ?: false
        }
        download(recordKey, approved)
    }

    /** Play may reorder an explicit request, never create one or undo Pause. */
    fun prioritize(recordKey: String) {
        synchronized(jobs) {
            if (!pending.remove(recordKey)) return
            pending.addFirst(recordKey)
        }
        pump()
    }

    fun queuedKeys(): List<String> = synchronized(jobs) { pending.toList() }

    private fun pump() {
        while (true) {
            // Reserve a slot before dispatch: even an immediate dispatcher must see its owner.
            val (key, job) = synchronized(jobs) {
                if (jobs.size >= MAX_CONCURRENT || pending.isEmpty()) return
                val key = pending.removeFirst()
                val approve = approveFlags[key] ?: false
                val job = scope.launch(start = CoroutineStart.LAZY) {
                    permits.withPermit { runWithRetry(key, approve) }
                }
                jobs[key] = job
                key to job
            }
            job.invokeOnCompletion {
                val released = synchronized(jobs) {
                    if (jobs[key] !== job) return@synchronized false
                    jobs.remove(key)
                    approveFlags.remove(key)
                    if (job.isCancelled) _states.update { it - key }
                    true
                }
                if (released) pump()
            }
            job.start()
        }
    }

    private suspend fun publish(key: String, state: DownloadState?) {
        val context = currentCoroutineContext()
        synchronized(jobs) {
            context.ensureActive()
            if (jobs[key] !== context.job) throw CancellationException("Download superseded")
            _states.update { if (state == null) it - key else it + (key to state) }
        }
    }

    private suspend fun runWithRetry(recordKey: String, approveSignature: Boolean) {
        var attempt = 0
        while (true) {
            val failure = run(recordKey, approveSignature) ?: return
            if (failure.code != "NETWORK_ERROR" || attempt >= MAX_RETRIES) {
                publish(recordKey, DownloadState.Failed(failure.userMessage))
                return
            }
            attempt++
            publish(recordKey, DownloadState.Queued)
            delay(RETRY_DELAY_MS * attempt)
        }
    }

    /** Removes [recordKey]'s content from the device. What is playing keeps its staged file until it ends. */
    fun remove(recordKey: String) {
        val active = synchronized(jobs) {
            if (!removing.add(recordKey)) return
            pending.remove(recordKey)
            approveFlags.remove(recordKey)
            jobs.remove(recordKey)
        }
        active?.cancel()
        pump()
        scope.launch {
            active?.join()
            // First, so that a file which is playing, and stays for now, may be cleared later.
            runCatching { userData.setKept(recordKey, false) }
            val pieceCid = library.mediaItem(recordKey)?.pieceRef?.pieceCid
            if (pieceCid != null) {
                havenCache.remove(pieceCid)
                if (pieceCid !in spoolPins.snapshot()) {
                    unlockedStore.evict(pieceCid)
                    plaintextSpool.evict(pieceCid)
                }
            }
            stager.forget(recordKey)
            mediaRepository.noteResidencyChanged(recordKey)
        }.invokeOnCompletion {
            synchronized(jobs) {
                _states.update { it - recordKey }
                removing.remove(recordKey)
            }
        }
    }

    private fun stopDownloads() {
        val active = synchronized(jobs) {
            val current = jobs.values.toList()
            jobs.clear()
            pending.clear()
            approveFlags.clear()
            _states.value = emptyMap()
            current
        }
        active.forEach { it.cancel() }
    }

    /**
     * Takes everything [walletAddress] has on this device off it: downloads, cached pieces and
     * unlocked copies. What is playing keeps its staged file until it ends, so clearing never
     * cuts the music. Every item goes back to "not downloaded", which is then the truth.
     */
    suspend fun clearAll(walletAddress: String) {
        stopDownloads()
        val held = library.state.value.items.filter { it.offline != OfflineState.NOT_DOWNLOADED }
        runCatching { userData.forgetKept() }
        havenCache.clearFor(walletAddress)
        unlockedStore.clearFor(walletAddress)
        plaintextSpool.clearUnpinned()
        stager.forgetAll()
        held.forEach { mediaRepository.noteResidencyChanged(it.id) }
    }

    /**
     * "Keep unlocked content on this device" was switched. Turning it off deletes the durable
     * unlocked copies at once while keeping raw cached downloads in [HavenCache] intact.
     */
    suspend fun unlockedModeChanged(walletAddress: String, enabled: Boolean) {
        stopDownloads()
        val held = library.state.value.items.filter { it.offline != OfflineState.NOT_DOWNLOADED }
        if (!enabled) {
            runCatching { unlockedStore.clearFor(walletAddress) }
            runCatching { havenCache.clearUnlockedFor(walletAddress) }
        }
        stager.forgetAll()
        held.forEach { mediaRepository.noteResidencyChanged(it.id) }
    }

    /** Drops cached pieces that have outlived the cache's keep-for setting. */
    suspend fun clearExpired(walletAddress: String) {
        val expired = library.state.value.items.filter { it.offline == OfflineState.EXPIRED }
        havenCache.clearExpiredFor(walletAddress)
        expired.forEach { mediaRepository.noteResidencyChanged(it.id) }
    }

    /** How much room this identity's content takes, for Settings. Reads the disk; call off the main thread. */
    suspend fun storageUse(): StorageUse {
        val space = havenCache.space()
        val keptBytes = runCatching {
            heldOf(library.state.value.items, unlockedStore.copies(), userData.keptRecords())
                .filter { it.kept }.distinctBy { it.pieceCid }.sumOf { it.unlocked?.bytes ?: 0L }
        }.getOrDefault(0L)
        return StorageUse(
            cacheUsedBytes = space.usedBytes,
            cacheQuotaBytes = space.quotaBytes,
            cachedItems = space.itemCount,
            stagedBytes = plaintextSpool.usedBytes() + unlockedStore.usedBytes(),
            keptBytes = keptBytes,
        )
    }

    /** Clears a failure or a signature request the user has seen. */
    fun dismiss(recordKey: String) {
        _states.update { states -> if (states[recordKey] is DownloadState.Running) states else states - recordKey }
    }

    private suspend fun run(recordKey: String, approveSignature: Boolean): StagingException? {
        publish(recordKey, DownloadState.Running)
        try {
            val item = library.state.value.item(recordKey)
                ?: throw StagingException(recordKey, StagingException.RECORD_GONE)
            val piece = item.media.pieceRef
                ?: throw StagingException(recordKey, "NO_PIECE_REF")
            when (item.access) {
                AccessState.NOT_MEMBER -> throw StagingException(recordKey, StagingException.NOT_A_MEMBER)
                AccessState.NOT_OPEN_YET -> throw StagingException(recordKey, StagingException.NOT_OPEN_YET)
                AccessState.OPEN, AccessState.MEMBER, AccessState.UNKNOWN -> Unit
            }

            // Before anything arrives, so that none of it can be taken for something only watched.
            userData.setKept(recordKey, true)

            // Stage 1 of Download: Always ensure the raw piece is on disk first (unless an
            // unlocked copy already exists). This costs no signature, and guarantees a failed
            // signature or canister call never forces a second download.
            val alreadyUnlocked = havenCache.storesUnlocked() && unlockedStore.exists(piece.pieceCid)
            if (!alreadyUnlocked && !havenCache.exists(piece.pieceCid)) {
                havenCache.fetch(piece).getOrElse {
                    if (it is CancellationException) throw it
                    throw it.toStagingException(recordKey, "NETWORK_ERROR")
                }
                currentCoroutineContext().ensureActive()
                mediaRepository.noteResidencyChanged(recordKey)
                // A successful multipart fetch may stop early when the cache cannot retain a leaf.
                if (!havenCache.exists(piece.pieceCid)) {
                    throw StagingException(recordKey, "CACHE_WRITE_FAILED", "The full download was not saved.")
                }
            }

            // Stage 2 of Download: Materialize unlocked copy (when "keep unlocked" is on) or
            // opportunistically index album chapters (when "keep unlocked" is off and no
            // signature is required).
            if (havenCache.storesUnlocked()) {
                if (approveSignature) stager.approveSignature(recordKey)
                stager.stage(StageRequest(recordKey))
            } else if (item.media.kind == MediaKind.AUDIO && !item.songsKnown) {
                if (approveSignature) stager.approveSignature(recordKey)
                if (approveSignature || !stager.needsSignature(recordKey)) {
                    try {
                        stager.stage(StageRequest(recordKey))
                    } catch (e: StagingException) {
                        // The raw download itself succeeded. The songs will show on first play.
                        stager.clearFailure(recordKey)
                    }
                }
            }
            publish(recordKey, null)
            room.tidySoon()
            return null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = e.toStagingException(recordKey)
            // The stager keeps its own note of this; the download's is the one that is shown.
            stager.clearFailure(recordKey)
            if (failure.code != StagingException.SIGNATURE_REQUIRED) return failure
            publish(recordKey, DownloadState.NeedsSignature)
            return null
        }
    }

    companion object { const val MAX_CONCURRENT = 2; const val MAX_RETRIES = 2; const val RETRY_DELAY_MS = 2_000L }
}
