package app.ipfsmedia.core.player

import app.ipfsmedia.core.library.AppScope
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.OfflineState
import app.ipfsmedia.core.userdata.UserDataRepository
import haven.mobile.core.cache.CacheSettingsSource
import haven.mobile.core.cache.HavenCache
import haven.mobile.core.cache.PlaintextSpool
import haven.mobile.core.cache.SpoolPins
import haven.mobile.core.cache.UnlockedCopy
import haven.mobile.core.cache.UnlockedStore
import haven.mobile.core.cache.mirror.MediaRepository
import haven.mobile.core.cache.unlockedNameOf
import haven.mobile.core.domain.ContentCacheStatus
import haven.mobile.core.wallet.WalletSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/** One upload that has something on the device. */
internal data class Held(
    /** Null when an unlocked file is left over from a record nothing lists any more. */
    val recordKey: String?,
    val pieceCid: String,
    /** Its unlocked file, when there is one. It plays from that alone. */
    val unlocked: UnlockedCopy?,
    /** The user asked for it to stay. */
    val kept: Boolean,
    val lastUsedMillis: Long,
)

/** Everything on the device, from what is listed and what is stored. */
internal fun heldOf(items: List<LibraryItem>, copies: List<UnlockedCopy>, kept: Set<String>): List<Held> {
    val byName = copies.associateBy { it.name }
    val claimed = HashSet<String>()
    val listed = items.mapNotNull { item ->
        val pieceCid = item.pieceCid ?: return@mapNotNull null
        val name = unlockedNameOf(pieceCid)
        val copy = byName[name]
        if (copy == null && item.offline != OfflineState.ON_DEVICE && item.offline != OfflineState.PARTIAL) return@mapNotNull null
        claimed += name
        Held(item.id, pieceCid, copy, item.id in kept, maxOf(copy?.lastUsedMillis ?: 0L, item.lastOpenedAtMillis ?: 0L))
    }
    // Two records can share one file. If either was kept, the file is.
    val keptPieces = listed.filter { it.kept }.map { it.pieceCid }.toSet()
    val leftOver = copies.filter { it.name !in claimed }.map { Held(null, it.name, it, kept = false, it.lastUsedMillis) }
    return listed.map { if (it.pieceCid in keptPieces) it.copy(kept = true) else it } + leftOver
}

/** What was only watched, and not since [days] days: the promise behind "Keep watched films for". */
internal fun outlived(held: List<Held>, nowMillis: Long, days: Int): List<Held> =
    if (days <= 0) emptyList() else held.filter { !it.kept && it.unlocked != null && nowMillis - it.lastUsedMillis > days * DAY_MILLIS }

/** The locked file is a second copy once there is an unlocked one: letting it go costs nothing to watch. */
internal fun doubled(held: List<Held>): List<Held> = held.filter { it.unlocked != null }.sortedBy { it.lastUsedMillis }

/** What may go altogether when room is needed, in the order it goes. Never what was kept. */
internal fun removable(held: List<Held>): List<Held> = held.filterNot { it.kept }.sortedBy { it.lastUsedMillis }

private const val DAY_MILLIS = 86_400_000L

/**
 * Holds everything on the device to the one limit the user sets, "Room for films".
 *
 * `foc-cache` holds the locked pieces to that limit by itself, and the spool has a budget of its own,
 * but the unlocked copies in [UnlockedStore] had neither: with "Keep them unlocked" on, everything
 * watched to the end left a second copy that nothing ever removed.
 *
 * When all of it together is over the limit, things go in this order, least missed first, and only
 * until it fits:
 *  1. files staged for playback, which are made again when needed;
 *  2. the locked file of what is also here unlocked, which plays the same without it;
 *  3. what was only watched, longest ago first.
 *
 * What the user kept on purpose stays, even over the limit: Settings says so and lets them choose.
 * What is playing, about to play or being fetched is never touched. When it cannot be known what is
 * kept, or whose files these are, nothing is removed at all.
 */
@Singleton
class RoomKeeper @Inject constructor(
    private val havenCache: HavenCache,
    private val unlockedStore: UnlockedStore,
    private val plaintextSpool: PlaintextSpool,
    private val spoolPins: SpoolPins,
    private val cacheSettings: CacheSettingsSource,
    private val mediaRepository: MediaRepository,
    private val library: LibraryRepository,
    private val userData: UserDataRepository,
    private val walletSession: WalletSession,
    private val stager: MediaStager,
    @AppScope private val scope: CoroutineScope,
) {
    private val lock = Mutex()

    init {
        // Once the catalogue is known, and again whenever the user changes what is allowed.
        scope.launch {
            combine(
                library.state.map { state -> state.walletAddress.takeIf { state.ready && state.items.isNotEmpty() } }.distinctUntilChanged(),
                cacheSettings.quotaBytes,
                cacheSettings.ttlDays,
            ) { owner, room, days -> Triple(owner, room, days) }
                .distinctUntilChanged()
                .collect { tidy() }
        }
        // A file has just landed. This is the moment it can be one too many.
        scope.launch { stager.staged.collect { tidy() } }
    }

    fun tidySoon() {
        scope.launch { tidy() }
    }

    suspend fun tidy() = lock.withLock {
        try {
            makeRoom()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "making room was left for another time")
        }
    }

    private suspend fun makeRoom() {
        val owner = walletSession.address.value?.trim()?.lowercase() ?: return
        val state = library.state.value
        // With no catalogue, or somebody else's, every file here would look like nobody's.
        if (!state.ready || state.items.isEmpty() || state.walletAddress != owner) return
        val held = heldOf(state.items, unlockedStore.copies(), userData.keptRecords())

        val old = outlived(held, System.currentTimeMillis(), cacheSettings.ttlDays.first()).filterNot(::inUse)
        for (one in old) {
            if (!still(owner)) return
            unlockedStore.evict(one.pieceCid)
            forget(one)
        }

        val room = havenCache.space().quotaBytes
        if (room <= 0 || used() <= room || !still(owner)) return
        plaintextSpool.clearUnpinned()

        val here = held - old.toSet()
        for (one in doubled(here)) {
            if (used() <= room || !still(owner)) return
            if (inUse(one) || havenCache.cacheStatus(one.pieceCid) == ContentCacheStatus.UNCACHED) continue
            // An idle stream may still hold the file open.
            one.recordKey?.let(stager::forget)
            havenCache.remove(one.pieceCid)
        }
        for (one in removable(here)) {
            if (used() <= room || !still(owner)) return
            if (inUse(one)) continue
            one.recordKey?.let(stager::forget)
            havenCache.remove(one.pieceCid)
            unlockedStore.evict(one.pieceCid)
            forget(one)
        }
    }

    private suspend fun used(): Long = havenCache.space().usedBytes + unlockedStore.usedBytes() + plaintextSpool.usedBytes()

    private fun still(owner: String): Boolean = walletSession.address.value?.trim()?.lowercase() == owner

    private fun inUse(one: Held): Boolean =
        spoolPins.snapshot().any { unlockedNameOf(it) == unlockedNameOf(one.pieceCid) } ||
            (one.recordKey != null && stager.isBusy(one.recordKey))

    private suspend fun forget(one: Held) {
        Timber.i("made room: %s is no longer on the device", one.recordKey ?: "a file nothing lists")
        val key = one.recordKey ?: return
        stager.forget(key)
        mediaRepository.noteResidencyChanged(key)
    }
}
