package haven.mobile.core.cache.mirror

import haven.mobile.core.cache.HavenCache
import haven.mobile.core.cache.UnlockedStore
import haven.mobile.core.domain.ArkivStatus
import haven.mobile.core.domain.ContentCacheStatus
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.MediaKind
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.Instant
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** A listing that ends must not take a film off the headset it was kept on. */
class UnlistedButHereTest {

    private fun cache(status: ContentCacheStatus) = mockk<HavenCache> { coEvery { cacheStatus(any()) } returns status }
    private fun unlocked(there: Boolean) = mockk<UnlockedStore> { coEvery { exists(any()) } returns there }

    private fun item(listed: ArkivStatus, here: ContentCacheStatus) = MediaItem(
        id = "1", kind = MediaKind.VIDEO, owner = "0x1", title = "Film", description = null, mimeType = null,
        fileExtension = null, filenameHint = null, sizeBytes = null, createdAt = Instant.fromEpochMilliseconds(0),
        createdAtBlock = null, expiresAtBlock = null, pieceRef = null, filecoinCid = null, encryptedCid = null,
        cidHash = null, gate = null, isEncrypted = false, encryptionMetadata = null, cidEncryptionMetadata = null,
        attestation = null, arkivStatus = listed, contentCacheStatus = here, lastAccessedAt = null,
    )

    @Test
    fun `a whole copy keeps its row, locked or unlocked`() = runTest {
        assertTrue(isWhollyHere("piece", cache(ContentCacheStatus.UNCACHED), unlocked(true)))
        assertTrue(isWhollyHere("piece", cache(ContentCacheStatus.CACHED), unlocked(false)))
    }

    @Test
    fun `nothing here, or only part of it, lets the row go`() = runTest {
        assertFalse(isWhollyHere("piece", cache(ContentCacheStatus.UNCACHED), unlocked(false)))
        assertFalse(isWhollyHere("piece", cache(ContentCacheStatus.PARTIAL), unlocked(false)))
        assertFalse(isWhollyHere(null, cache(ContentCacheStatus.CACHED), unlocked(true)))
    }

    @Test
    fun `not being able to tell never deletes`() = runTest {
        val broken = mockk<UnlockedStore> { coEvery { exists(any()) } throws IllegalStateException("closed") }
        assertTrue(isWhollyHere("piece", cache(ContentCacheStatus.UNCACHED), broken))
    }

    @Test
    fun `what is no longer listed is shown only while it is here`() {
        assertTrue(isShown(item(ArkivStatus.EXPIRED, ContentCacheStatus.CACHED)))
        assertFalse(isShown(item(ArkivStatus.EXPIRED, ContentCacheStatus.UNCACHED)))
        assertTrue(isShown(item(ArkivStatus.FRESH, ContentCacheStatus.UNCACHED)))
    }
}
