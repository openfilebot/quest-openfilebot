package app.ipfsmedia.core.player

import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.LibraryState
import app.ipfsmedia.core.userdata.UserDataRepository
import haven.mobile.core.cache.CacheSettingsSource
import haven.mobile.core.cache.CacheSpace
import haven.mobile.core.cache.HavenCache
import haven.mobile.core.cache.PlaintextSpool
import haven.mobile.core.cache.SpoolPins
import haven.mobile.core.cache.UnlockedCopy
import haven.mobile.core.cache.UnlockedStore
import haven.mobile.core.cache.mirror.MediaRepository
import haven.mobile.core.domain.ContentCacheStatus
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.MediaKind
import haven.mobile.core.wallet.WalletSession
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private const val GB = 1L shl 30
private const val DAY = 86_400_000L

/** "Room for films" has to be true of everything on the headset, and must never cost a kept film. */
class RoomKeeperTest {

    private val now = System.currentTimeMillis()

    /** What is on the pretend device, in bytes by piece. */
    private val locked = linkedMapOf<String, Long>()
    private val unlocked = linkedMapOf<String, UnlockedCopy>()
    private var spool = 0L
    private var kept: () -> Set<String> = { emptySet() }
    private val pins = SpoolPins()
    private val busy = mutableSetOf<String>()

    private fun film(id: String, lockedGb: Long = 0, unlockedGb: Long = 0, daysAgo: Long = 1): MediaItem {
        val piece = "piece-$id"
        if (lockedGb > 0) locked[piece] = lockedGb * GB
        if (unlockedGb > 0) unlocked[piece] = UnlockedCopy(piece, unlockedGb * GB, now - daysAgo * DAY)
        return record(id, kind = MediaKind.VIDEO, gated = false).copy(
            contentCacheStatus = if (lockedGb + unlockedGb > 0) ContentCacheStatus.CACHED else ContentCacheStatus.UNCACHED,
            lastAccessedAt = kotlinx.datetime.Instant.fromEpochMilliseconds(now - daysAgo * DAY),
        )
    }

    private fun tidy(roomGb: Long, vararg films: MediaItem, days: Int = 30, state: LibraryState = catalogue(*films)) = runBlocking {
        val cache = mockk<HavenCache>(relaxed = true) {
            coEvery { space() } answers { CacheSpace(roomGb * GB, locked.values.sum(), locked.size) }
            coEvery { cacheStatus(any()) } answers {
                if (firstArg<String>() in locked) ContentCacheStatus.CACHED else ContentCacheStatus.UNCACHED
            }
            coEvery { remove(any()) } answers { locked.remove(firstArg<String>()); Unit }
        }
        val store = mockk<UnlockedStore>(relaxed = true) {
            coEvery { copies() } answers { unlocked.values.toList() }
            coEvery { usedBytes() } answers { unlocked.values.sumOf { it.bytes } }
            coEvery { evict(any()) } answers { unlocked.remove(firstArg<String>()); Unit }
        }
        val staged = mockk<PlaintextSpool>(relaxed = true) {
            coEvery { usedBytes() } answers { spool }
            coEvery { clearUnpinned() } answers { spool = 0L }
        }
        val settings = object : CacheSettingsSource {
            override val quotaBytes = flowOf(roomGb * GB)
            override val ttlDays = flowOf(days)
            override val keepUnlocked = flowOf(true)
        }
        val library = mockk<LibraryRepository>(relaxed = true) { every { this@mockk.state } returns MutableStateFlow(state) }
        val userData = mockk<UserDataRepository>(relaxed = true) { coEvery { keptRecords() } answers { kept() } }
        val wallet = mockk<WalletSession>(relaxed = true) { every { address } returns MutableStateFlow(WALLET) }
        val stager = mockk<MediaStager>(relaxed = true) {
            every { this@mockk.staged } returns MutableSharedFlow()
            every { isBusy(any()) } answers { firstArg<String>() in busy }
        }
        // Only what is asked for here runs: the keeper's own watching would race with it.
        val asleep = CoroutineScope(Job().apply { cancel() })
        RoomKeeper(cache, store, staged, pins, settings, mockk<MediaRepository>(relaxed = true), library, userData, wallet, stager, asleep).tidy()
    }

    @Test
    fun `nothing goes while it all fits`() {
        tidy(20, film("a", 5, 5), film("b", 5, 5))
        assertEquals(2, locked.size)
        assertEquals(2, unlocked.size)
    }

    @Test
    fun `second copies go before any film does`() {
        tidy(20, film("old", 5, 5, daysAgo = 9), film("new", 5, 5, daysAgo = 1), film("c", 0, 4))
        assertEquals(setOf("piece-new"), locked.keys)
        assertEquals(setOf("piece-old", "piece-new", "piece-c"), unlocked.keys)
    }

    @Test
    fun `then what was watched longest ago`() {
        tidy(10, film("old", 5, 5, daysAgo = 9), film("mid", 5, 5, daysAgo = 5), film("new", 5, 5, daysAgo = 1))
        assertTrue(locked.isEmpty())
        assertEquals(setOf("piece-mid", "piece-new"), unlocked.keys)
    }

    @Test
    fun `what was kept stays, however old and however full`() {
        kept = { setOf("mine") }
        tidy(4, film("mine", 5, 5, daysAgo = 300), film("seen", 5, 5, daysAgo = 1))
        assertEquals(setOf("piece-mine"), unlocked.keys)
    }

    @Test
    fun `a kept film still waiting to be unlocked stays too`() {
        kept = { setOf("mine") }
        tidy(4, film("mine", 5, 0), film("seen", 5, 0))
        assertEquals(setOf("piece-mine"), locked.keys)
    }

    @Test
    fun `what is playing or being fetched is not touched`() {
        pins.set(listOf("piece-playing"))
        busy += "fetching"
        tidy(1, film("playing", 5, 5, daysAgo = 9), film("fetching", 5, 5, daysAgo = 8), film("idle", 5, 5))
        assertEquals(setOf("piece-playing", "piece-fetching"), locked.keys)
        assertEquals(setOf("piece-playing", "piece-fetching"), unlocked.keys)
    }

    @Test
    fun `files staged for playback go first`() {
        spool = 8 * GB
        tidy(12, film("a", 5, 5))
        assertEquals(0L, spool)
        assertEquals(1, locked.size)
    }

    @Test
    fun `watched films go after their days are up, kept ones do not`() {
        kept = { setOf("mine") }
        tidy(100, film("mine", 0, 5, daysAgo = 40), film("old", 0, 5, daysAgo = 31), film("new", 0, 5, daysAgo = 29))
        assertEquals(setOf("piece-mine", "piece-new"), unlocked.keys)
    }

    @Test
    fun `a file nothing lists any more counts and can go`() {
        unlocked["piece-lost"] = UnlockedCopy("piece-lost", 5 * GB, now - 20 * DAY)
        tidy(6, film("a", 0, 5))
        assertEquals(setOf("piece-a"), unlocked.keys)
    }

    @Test
    fun `one file behind two uploads is kept when either is`() {
        kept = { setOf("mine") }
        val mine = film("mine", 0, 5)
        val twin = film("twin").copy(pieceRef = mine.pieceRef, contentCacheStatus = ContentCacheStatus.CACHED)
        tidy(1, mine, twin)
        assertEquals(setOf("piece-mine"), unlocked.keys)
    }

    @Test
    fun `nothing goes when it cannot be known what was kept`() {
        kept = { error("the database is closed") }
        tidy(1, film("a", 5, 5, daysAgo = 90))
        assertEquals(1, unlocked.size)
        assertEquals(1, locked.size)
    }

    @Test
    fun `nothing goes with no catalogue, or with somebody else's`() {
        val film = film("a", 5, 5, daysAgo = 90)
        tidy(1, state = catalogue())
        tidy(1, state = LibraryState.EMPTY)
        tidy(1, state = catalogue(film).copy(walletAddress = UPLOADER))
        assertEquals(1, unlocked.size)
        assertEquals(1, locked.size)
    }

    @Test
    fun `a room of unknown size removes nothing`() {
        tidy(0, film("a", 5, 5))
        assertEquals(1, locked.size)
        assertEquals(1, unlocked.size)
    }
}
