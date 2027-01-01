package app.ipfsmedia.core.player

import app.ipfsmedia.core.library.AccessState
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.LibraryState
import cloud.filecoin.foc.cache.PieceRef
import haven.mobile.core.cache.HavenCache
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.MediaKind
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DownloadQueueTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val cache = mockk<HavenCache>(relaxed = true)
    private val library = mockk<LibraryRepository>()
    private val gate = CompletableDeferred<Unit>()
    private val started = mutableListOf<String>()
    private val resident = mutableSetOf<String>()
    private val queue = Downloads(
        cache, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        mockk(relaxed = true), library, mockk(relaxed = true),
        mockk(relaxed = true), mockk(relaxed = true),
        scope,
    )

    init {
        val items = listOf("one", "two", "three", "four").map { key ->
            val piece = PieceRef(key, 100L, emptyList())
            val record = mockk<MediaItem> {
                every { pieceRef } returns piece
                every { kind } returns MediaKind.VIDEO
            }
            mockk<LibraryItem> {
                every { id } returns key
                every { media } returns record
                every { access } returns AccessState.OPEN
            }
        }
        every { library.state } returns MutableStateFlow(LibraryState(ready = true, items = items))
        every { library.mediaItem(any()) } returns null
        coEvery { cache.storesUnlocked() } returns false
        coEvery { cache.exists(any()) } answers { firstArg<String>() in resident }
        coEvery { cache.fetch(any()) } coAnswers {
            val id = firstArg<PieceRef>().pieceCid
            started += id
            gate.await()
            resident += id
            Result.success(Unit)
        }
    }

    @AfterEach fun close() = scope.cancel()

    @Test fun playDoesNotRequestADownloadOrResumeAPausedOne() {
        queue.prioritize("one")
        assertTrue(queue.states.value.isEmpty())
        queue.download("one")
        queue.pause("one")
        queue.prioritize("one")
        assertEquals(DownloadState.Paused, queue.states.value["one"])
        assertEquals(listOf("one"), started)
        queue.resume("one")
        gate.complete(Unit)
        assertEquals(listOf("one", "one"), started)
        assertTrue(queue.states.value.isEmpty())
    }

    @Test fun pausingFreesASlotForThePromotedRequest() {
        queue.downloadAll(listOf("one", "two", "three", "four", "two"))
        queue.prioritize("four")
        assertEquals(listOf("four", "three"), queue.queuedKeys())
        assertEquals(listOf("one", "two"), started)
        queue.pause("one")
        assertEquals(listOf("one", "two", "four"), started)
        assertEquals(DownloadState.Paused, queue.states.value["one"])
        gate.complete(Unit)
        assertEquals(listOf("one", "two", "four", "three"), started)
        assertEquals(mapOf("one" to DownloadState.Paused), queue.states.value)
    }

    @Test fun removingAPendingRequestNeverStartsIt() {
        queue.downloadAll(listOf("one", "two", "three"))
        queue.remove("three")
        gate.complete(Unit)
        assertEquals(listOf("one", "two"), started)
        assertTrue(queue.queuedKeys().isEmpty())
        assertNull(queue.states.value["three"])
    }

    @Test fun partialRetentionIsNotReportedAsSuccessOrRetried() {
        coEvery { cache.fetch(any()) } returns Result.success(Unit)
        queue.download("one")
        assertTrue(queue.states.value["one"] is DownloadState.Failed)
        coVerify(exactly = 1) { cache.fetch(any()) }
    }

    @Test fun completeResidentPieceNeedsNoFetch() {
        resident += "one"
        queue.download("one")
        assertTrue(queue.states.value.isEmpty())
        coVerify(exactly = 0) { cache.fetch(any()) }
    }
}
