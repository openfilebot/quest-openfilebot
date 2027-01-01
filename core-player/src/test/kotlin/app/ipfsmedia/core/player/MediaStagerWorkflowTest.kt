package app.ipfsmedia.core.player

import androidx.media3.common.C
import app.ipfsmedia.core.library.LibraryRepository
import cloud.filecoin.foc.cache.FblReader
import cloud.filecoin.foc.cache.PieceRef
import cloud.filecoin.foc.cache.PieceTransform
import dev.ic.kotlin.cbor.CborEncoder
import dev.ic.kotlin.cbor.CborValue
import dev.ic.kotlin.crypto.fee.Fee
import haven.mobile.core.cache.CacheSpace
import haven.mobile.core.cache.FblPieceSource
import haven.mobile.core.cache.HavenCache
import haven.mobile.core.cache.PieceByteSource
import haven.mobile.core.cache.PlaintextSpool
import haven.mobile.core.cache.UnlockedStore
import haven.mobile.core.cache.VerifiedCompletionSource
import haven.mobile.core.cache.mirror.MediaRepository
import haven.mobile.core.crypto.AesKeyCache
import haven.mobile.core.crypto.HavenCipher
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.MediaKind
import haven.mobile.core.domain.error.HavenError
import haven.mobile.core.haven.aol.HavenAol
import haven.mobile.core.wallet.WalletSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class MediaStagerWorkflowTest {

    @TempDir
    lateinit var tempDir: File

    private val scope = CoroutineScope(SupervisorJob())
    private val walletAddress = MutableStateFlow<String?>(WALLET)

    private lateinit var fakeCache: FakeHavenCache
    private lateinit var fakeUnlocked: FakeUnlockedStore
    private lateinit var fakeSpool: FakePlaintextSpool
    private lateinit var fakeAol: FakeHavenAol
    private lateinit var aesKeyCache: AesKeyCache
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var mediaRepository: MediaRepository
    private lateinit var walletSession: WalletSession
    private lateinit var artwork: ArtworkStore
    private lateinit var stager: MediaStager

    private val item = record("album-1", gated = true, pieceCid = "piece-album-1")
    private val rawBytes = byteArrayOf(10, 20, 30, 40, 50)
    private val testKey = ByteArray(32) { 0x5A }
    private val expectedPlain = ByteArray(rawBytes.size) { (rawBytes[it].toInt() xor 0x5A).toByte() }

    @BeforeEach
    fun setUp() {
        fakeCache = FakeHavenCache(keepUnlocked = true, remotePieces = mutableMapOf(item.pieceRef!!.pieceCid to rawBytes))
        fakeUnlocked = FakeUnlockedStore(File(tempDir, "unlocked"))
        fakeSpool = FakePlaintextSpool(File(tempDir, "spool"))
        fakeAol = FakeHavenAol(result = Result.success(testKey))
        aesKeyCache = AesKeyCache()

        val stateFlow = MutableStateFlow(catalogue(item, member = true))
        libraryRepository = mockk(relaxed = true) {
            every { state } returns stateFlow
            every { mediaItem(item.id) } returns item
        }
        mediaRepository = mockk(relaxed = true) {
            coEvery { cachedChapters(any(), any()) } returns emptyList()
        }
        walletSession = mockk(relaxed = true) {
            every { address } returns walletAddress
        }
        artwork = mockk(relaxed = true) {
            coEvery { extract(any(), any(), any()) } returns null
        }

        stager = MediaStager(
            havenAol = fakeAol,
            havenCache = fakeCache,
            unlockedStore = fakeUnlocked,
            havenCipher = XorCipher,
            plaintextSpool = fakeSpool,
            aesKeyCache = aesKeyCache,
            mediaRepository = mediaRepository,
            libraryRepository = libraryRepository,
            walletSession = walletSession,
            artwork = artwork,
            scope = scope,
        )
    }

    @Test fun stagedPlaybackReadsExactVerifiedRangesAndClosesTheReader() = runBlocking {
        val chunk = 256 * 1024
        val payload = ByteArray(chunk + 13) { (it % 197).toByte() }
        val reader = mockk<cloud.filecoin.foc.cache.RawContentReader> {
            every { length } returns payload.size.toLong()
            coEvery { readAt(0L, chunk) } returns payload.copyOfRange(0, chunk)
            coEvery { readAt(chunk.toLong(), 13) } returns payload.copyOfRange(chunk, payload.size)
            every { close() } returns Unit
        }
        fakeCache.rawReader = reader
        stager.approveSignature(item.id)
        val output = stager.stage(StageRequest(item.id))
        assertArrayEquals(ByteArray(payload.size) { (payload[it].toInt() xor 0x5A).toByte() }, output.readBytes())
        assertEquals(0, fakeCache.fetchCalls)
        io.mockk.verify(exactly = 1) { reader.close() }
    }

    @Test fun corruptDeviceStageDoesNotFetchOrWriteAReplacement() = runBlocking {
        fakeCache.rawFailure = java.io.IOException("invalid cached CAR")
        stager.approveSignature(item.id)
        assertThrows(StagingException::class.java) { runBlocking { stager.stage(StageRequest(item.id)) } }
        assertEquals(0, fakeCache.fetchCalls)
        assertFalse(fakeUnlocked.exists(item.pieceRef!!.pieceCid))
    }

    @Test fun verifiedReadFailureNeverStartsLegacyTransfer() {
        stager.approveSignature(item.id)
        fakeCache.rawFailure = java.io.IOException("invalid device CAR")
        assertThrows(java.io.IOException::class.java) {
            runBlocking { stager.prepareStreaming(StageRequest(item.id)) }
        }
        assertEquals(0, fakeCache.fetchCalls)
    }

    @Test fun newlyInstalledPieceOpensVerifiedStreamWithoutLegacyFile() = runBlocking {
        val film = item.copy(kind = MediaKind.VIDEO)
        every { libraryRepository.mediaItem(item.id) } returns film
        fakeCache.keepUnlocked = false
        val payload = ByteArray(5000) { (it % 131).toByte() }
        val blob = buildFeeStreamBlob(testKey, ByteArray(32) { 3 }, payload, 4096)
        val reader = mockk<cloud.filecoin.foc.cache.RawContentReader> {
            every { length } returns blob.size.toLong()
            coEvery { readAt(any(), any()) } answers {
                val start = firstArg<Long>().toInt()
                blob.copyOfRange(start, start + secondArg<Int>())
            }
            every { close() } returns Unit
        }
        fakeCache.readerAfterFetch = reader
        stager.approveSignature(item.id)
        val result = stager.prepareStreaming(StageRequest(item.id)) as MediaStager.StreamingPreparation.FeeStream
        assertEquals(payload.size.toLong(), result.session.lengthBytes)
        assertEquals(1, fakeCache.fetchCalls)
        assertEquals(0, fakeCache.legacyFiles)
        stager.forget(item.id)
        io.mockk.verify(exactly = 1) { reader.close() }
    }

    @Test fun failedPostFetchVerificationStopsBeforeLegacyAccess() {
        fakeCache.failureAfterFetch = java.io.IOException("unverified installed CAR")
        stager.approveSignature(item.id)
        assertThrows(java.io.IOException::class.java) {
            runBlocking { stager.prepareStreaming(StageRequest(item.id)) }
        }
        assertEquals(1, fakeCache.fetchCalls)
        assertEquals(0, fakeCache.legacyFiles)
    }

    @Test fun cancelledSeekNeverStartsAWholeFileTransfer() {
        stager.approveSignature(item.id)
        fakeCache.seekFailure = kotlinx.coroutines.CancellationException("superseded")
        assertThrows(kotlinx.coroutines.CancellationException::class.java) {
            runBlocking { stager.prepareStreaming(StageRequest(item.id)) }
        }
        assertEquals(0, fakeCache.fetchCalls)
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun `signature or canister failure happens BEFORE piece fetch so zero bandwidth is wasted`() = runBlocking {
        fakeAol.result = Result.failure(HavenError.SigningFailed("User rejected signature"))
        stager.approveSignature(item.id)

        val ex = assertThrows(StagingException::class.java) {
            runBlocking { stager.stage(StageRequest(item.id)) }
        }

        assertEquals("SIGNING_FAILED", ex.code)
        assertEquals(1, fakeAol.decryptCalls)
        assertEquals(0, fakeCache.fetchCalls, "Should never download the piece when key acquisition fails")
    }

    @Test
    fun `already-downloaded piece is preserved when signature or canister fails, so retry skips download`() = runBlocking {
        // Simulate a piece already downloaded into HavenCache (e.g., via background Download).
        fakeCache.fetch(item.pieceRef!!)
        assertEquals(1, fakeCache.fetchCalls)
        assertTrue(fakeCache.exists(item.pieceRef!!.pieceCid))

        // First play attempt: canister/signing fails.
        fakeAol.result = Result.failure(HavenError.CanisterCallFailed("Canister timeout"))
        stager.approveSignature(item.id)
        val ex = assertThrows(StagingException::class.java) {
            runBlocking { stager.stage(StageRequest(item.id)) }
        }
        assertEquals("CANISTER_CALL_FAILED", ex.code)

        // Crucial invariant: the downloaded piece is STILL in HavenCache and was not re-fetched or deleted!
        assertTrue(fakeCache.exists(item.pieceRef!!.pieceCid))
        assertEquals(1, fakeCache.fetchCalls)
        assertEquals(0, fakeCache.availabilityProbes, "Local cache hit should skip remote availability probe")

        // Second attempt: canister recovers; staging succeeds with ZERO additional network piece fetches!
        fakeAol.result = Result.success(testKey)
        stager.approveSignature(item.id)
        val playable = stager.stage(StageRequest(item.id))

        assertEquals(1, fakeCache.fetchCalls, "Retry must reuse cached piece without downloading again")
        assertArrayEquals(expectedPlain, playable.readBytes())
        assertTrue(fakeUnlocked.exists(item.pieceRef!!.pieceCid))
    }

    @Test
    fun `acquired key is cached across download failure so retry does not prompt wallet again`() = runBlocking {
        fakeCache.failNextFetch = HavenError.NetworkError("Connection reset by peer")
        stager.approveSignature(item.id)

        val ex = assertThrows(StagingException::class.java) {
            runBlocking { stager.stage(StageRequest(item.id)) }
        }
        assertEquals("NETWORK_ERROR", ex.code)
        assertEquals(1, fakeAol.decryptCalls)
        assertFalse(stager.needsSignature(item.id), "Key was already acquired and cached")

        // Retry without calling approveSignature again: key is reused from AesKeyCache!
        stager.clearFailure(item.id)
        val playable = stager.stage(StageRequest(item.id))

        assertEquals(1, fakeAol.decryptCalls, "Must not call wallet/canister a second time")
        assertEquals(2, fakeCache.fetchCalls)
        assertArrayEquals(expectedPlain, playable.readBytes())
    }

    @Test
    fun `unlocked mode writes to UnlockedStore while spool mode writes to PlaintextSpool`() = runBlocking {
        // 1. Unlocked mode (keepUnlocked = true)
        stager.approveSignature(item.id)
        val unlockedFile = stager.stage(StageRequest(item.id))
        assertTrue(fakeUnlocked.exists(item.pieceRef!!.pieceCid))
        assertFalse(fakeSpool.exists(item.pieceRef!!.pieceCid))
        assertArrayEquals(expectedPlain, unlockedFile.readBytes())

        // 2. Switch to ciphertext-only mode (keepUnlocked = false)
        fakeCache.keepUnlocked = false
        fakeUnlocked.clearFor(WALLET)
        stager.forgetAll()

        // Key is still in AesKeyCache and raw piece is still in HavenCache -> zero network calls!
        val spooledFile = stager.stage(StageRequest(item.id))
        assertEquals(1, fakeCache.fetchCalls, "Switching keepUnlocked off keeps raw piece in HavenCache")
        assertEquals(1, fakeAol.decryptCalls)
        assertTrue(fakeSpool.exists(item.pieceRef!!.pieceCid))
        assertArrayEquals(expectedPlain, spooledFile.readBytes())
    }

    @Test
    fun `FBL large file stages from its leaves without fetching a whole piece`() = runBlocking {
        val manifestPiece = "bafkzcibmanifestpiece"
        val rootCid = "bafyreifblrootcid"
        val fblItem = record("big-1", gated = true, pieceCid = manifestPiece)
            .copy(filecoinCid = rootCid)
        val fblCache = FakeHavenCache(
            keepUnlocked = true,
            // The manifest piece answers the key-stage availability probe; it is
            // never fetched as a whole piece.
            remotePieces = mapOf(manifestPiece to byteArrayOf(1)),
            fblBlobs = mapOf(manifestPiece to rawBytes),
        )
        val fblLibrary = mockk<LibraryRepository>(relaxed = true) {
            every { state } returns MutableStateFlow(catalogue(fblItem, member = true))
            every { mediaItem(fblItem.id) } returns fblItem
        }
        val fblStager = MediaStager(
            havenAol = fakeAol,
            havenCache = fblCache,
            unlockedStore = fakeUnlocked,
            havenCipher = XorCipher,
            plaintextSpool = fakeSpool,
            aesKeyCache = aesKeyCache,
            mediaRepository = mediaRepository,
            libraryRepository = fblLibrary,
            walletSession = walletSession,
            artwork = artwork,
            scope = scope,
        )

        fblStager.approveSignature(fblItem.id)
        val playable = fblStager.stage(StageRequest(fblItem.id))

        assertArrayEquals(expectedPlain, playable.readBytes())
        assertEquals(0, fblCache.fetchCalls, "FBL staging must not fetch a single whole piece")
        assertTrue(fakeUnlocked.exists(manifestPiece))
    }

    /** A film with no lock on it, streamed to its end. */
    private fun watchToTheEnd(room: Boolean): MediaItem = runBlocking {
        val film = record("film-1", kind = MediaKind.VIDEO, gated = false, pieceCid = "bafkzcibfilm")
        val cache = object : FakeHavenCache(keepUnlocked = true, remotePieces = mapOf("bafkzcibfilm" to rawBytes)) {
            override suspend fun openSeekablePiece(ref: PieceRef): PieceByteSource = object : PieceByteSource, VerifiedCompletionSource {
                override val totalBytes: Long = rawBytes.size.toLong()
                override val isComplete: Boolean = true
                override fun readAt(offset: Long, length: Int): ByteArray =
                    rawBytes.drop(offset.toInt()).take(length).toByteArray()
                override fun awaitTotalBytes(): Long = totalBytes
                override fun onVerifiedComplete(listener: () -> Unit): AutoCloseable = AutoCloseable {}.also { listener() }
                override fun close() = Unit
            }
        }
        val library = mockk<LibraryRepository>(relaxed = true) {
            every { state } returns MutableStateFlow(catalogue(film))
            every { mediaItem(film.id) } returns film
        }
        fakeUnlocked.room = room
        val watching = MediaStager(
            fakeAol, cache, fakeUnlocked, XorCipher, fakeSpool, aesKeyCache, mediaRepository, library, walletSession, artwork, scope,
        )
        assertTrue(watching.prepareStreaming(StageRequest(film.id)) is MediaStager.StreamingPreparation.PlainStream)
        // The copy is made in the background, after the film has started.
        for (i in 1..50) if (!fakeUnlocked.exists("bafkzcibfilm")) Thread.sleep(10)
        film
    }

    @Test
    fun `a film watched to its end leaves an unlocked copy when there is room`() = runBlocking {
        watchToTheEnd(room = true)
        assertTrue(fakeUnlocked.exists("bafkzcibfilm"))
    }

    @Test
    fun `a film watched to its end leaves no second copy when the headset is nearly full`() = runBlocking {
        val film = watchToTheEnd(room = false)
        assertFalse(fakeUnlocked.exists("bafkzcibfilm"))
        assertFalse(fakeSpool.exists("bafkzcibfilm"))
        // It still counts as opened, so it is not the first to go.
        coVerify(atLeast = 1) { mediaRepository.noteAccessed(film.id) }
    }

    @Test
    fun `FBL FEE video streams Play 1 and Play 2 offline without spooling full video in ciphertext-only mode`() = runBlocking {
        val manifestPiece = "bafkzcibfblvideomanifest"
        val fblVideo = record("big-video-1", kind = MediaKind.VIDEO, gated = true, pieceCid = manifestPiece)
        val kek = testKey
        val cek = ByteArray(32) { (it + 0x21).toByte() }
        val plainVideo = ByteArray(18_000) { ((it * 13) % 251).toByte() }
        val feeBlob = buildFeeStreamBlob(kek, cek, plainVideo, chunkSize = 4096)

        // Build a 3-leaf FblReader wrapped in real FblPieceSource (VerifiedCompletionSource).
        val slice1 = feeBlob.copyOfRange(0, 6_000)
        val slice2 = feeBlob.copyOfRange(6_000, 12_000)
        val slice3 = feeBlob.copyOfRange(12_000, feeBlob.size)
        fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
        fun rawCid(b: ByteArray) = byteArrayOf(1, 0x55, 0x12, 32) + sha256(b)
        fun link(cid: ByteArray) = byteArrayOf(0xD8.toByte(), 0x2A, 0x58, 0x25, 0) + cid
        fun uint16Cbor(n: Int) = byteArrayOf(0x19, ((n ushr 8) and 0xFF).toByte(), (n and 0xFF).toByte())
        val cid1 = rawCid(slice1)
        val cid2 = rawCid(slice2)
        val cid3 = rawCid(slice3)
        val rootBlock = byteArrayOf(0x83.toByte()) +
            byteArrayOf(0x82.toByte()) + uint16Cbor(slice1.size) + link(cid1) +
            byteArrayOf(0x82.toByte()) + uint16Cbor(slice2.size) + link(cid2) +
            byteArrayOf(0x82.toByte()) + uint16Cbor(slice3.size) + link(cid3)
        val rootCid = byteArrayOf(1, 0x71, 0x12, 32) + sha256(rootBlock)
        fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        val fblBlocks = mapOf(
            rootCid.hex() to rootBlock,
            cid1.hex() to slice1,
            cid2.hex() to slice2,
            cid3.hex() to slice3,
        )

        var leavesComplete = false
        val fblCache = object : FakeHavenCache(
            keepUnlocked = false, // ciphertext-only mode!
            remotePieces = mapOf(manifestPiece to byteArrayOf(1)),
        ) {
            override suspend fun exists(pieceCid: String): Boolean =
                if (pieceCid == manifestPiece) leavesComplete else super.exists(pieceCid)

            override suspend fun openFblPiece(manifestRef: PieceRef): PieceByteSource? {
                if (manifestRef.pieceCid != manifestPiece) return null
                val reader = FblReader(rootCid) { cid ->
                    fblBlocks[cid.hex()] ?: error("missing block")
                }
                return FblPieceSource(reader)
            }
        }
        val fblLibrary = mockk<LibraryRepository>(relaxed = true) {
            every { state } returns MutableStateFlow(catalogue(fblVideo, member = true))
            every { mediaItem(fblVideo.id) } returns fblVideo
        }
        val fblStager = MediaStager(
            havenAol = fakeAol,
            havenCache = fblCache,
            unlockedStore = fakeUnlocked,
            havenCipher = XorCipher,
            plaintextSpool = fakeSpool,
            aesKeyCache = aesKeyCache,
            mediaRepository = mediaRepository,
            libraryRepository = fblLibrary,
            walletSession = walletSession,
            artwork = artwork,
            scope = scope,
        )

        // Play #1: progressive FeeStream over FBL leaves.
        fblStager.approveSignature(fblVideo.id)
        val prep1 = fblStager.prepareStreaming(StageRequest(fblVideo.id))
        assertTrue(prep1 is MediaStager.StreamingPreparation.FeeStream)
        val session1 = (prep1 as MediaStager.StreamingPreparation.FeeStream).session
        assertEquals(plainVideo.size.toLong(), session1.lengthBytes)

        // Allow onVerifiedComplete coroutine to run; it must notify residency WITHOUT spooling full plaintext video!
        Thread.sleep(80)
        coVerify(atLeast = 1) { mediaRepository.noteResidencyChanged(fblVideo.id) }
        assertFalse(fakeSpool.exists(manifestPiece), "Multi-GB FBL video must not be duplicated into PlaintextSpool")
        assertFalse(fakeUnlocked.exists(manifestPiece))

        // Simulate Play #1 finishing (all leaves cached) and session forgotten / reopened offline on Play #2.
        leavesComplete = true
        fblStager.forget(fblVideo.id)
        fakeAol.result = Result.failure(HavenError.NetworkError("Device offline"))

        val prep2 = fblStager.prepareStreaming(StageRequest(fblVideo.id))
        assertTrue(prep2 is MediaStager.StreamingPreparation.FeeStream, "Play #2 must range-decrypt directly from cached FBL leaves")
        val session2 = (prep2 as MediaStager.StreamingPreparation.FeeStream).session
        val ds = FeeDataSource(
            source = session2.source,
            key = ByteArray(0),
            keyIsKek = false,
            plaintextLength = session2.lengthBytes,
            preloadedEnvelope = session2.envelope,
            preloadedCek = session2.cek,
            ownsSource = false,
        )
        ds.begin(0L, C.LENGTH_UNSET.toLong())
        val decoded = ByteArray(plainVideo.size)
        var read = 0
        while (read < decoded.size) {
            val n = ds.read(decoded, read, decoded.size - read)
            assertTrue(n > 0)
            read += n
        }
        ds.close()
        assertArrayEquals(plainVideo, decoded)
        assertEquals(1, fakeAol.decryptCalls, "Offline Play #2 must reuse cached key with zero network calls")
    }

    private fun buildFeeStreamBlob(
        kek: ByteArray,
        cek: ByteArray,
        plaintext: ByteArray,
        chunkSize: Int,
    ): ByteArray {
        val baseNonce = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07)
        val protectedMap = CborValue.CborMap(
            linkedMapOf(
                CborValue.CborUnsigned(1L) to CborValue.CborNegative(Fee.ALG_STREAM),
                CborValue.CborUnsigned(5L) to CborValue.CborByteString(baseNonce),
                CborValue.CborUnsigned(16L) to CborValue.CborTextString(Fee.TYP_FEE),
                CborValue.CborNegative(-1L) to CborValue.CborUnsigned(chunkSize.toLong()),
                CborValue.CborNegative(-65789L) to CborValue.CborUnsigned(plaintext.size.toLong()),
            ),
        )
        val protectedBytes = CborEncoder.encode(protectedMap)
        val recipient = CborValue.CborArray(
            listOf(
                CborValue.CborByteString(ByteArray(0)),
                CborValue.CborMap(
                    linkedMapOf(CborValue.CborUnsigned(1L) to CborValue.CborNegative(Fee.ALG_A256KW)),
                ),
                CborValue.CborByteString(aesKeyWrap(kek, cek)),
            ),
        )
        val envelopeBytes = CborEncoder.encode(
            CborValue.CborTag(
                tag = 96L,
                value = CborValue.CborArray(
                    listOf(
                        CborValue.CborByteString(protectedBytes),
                        CborValue.CborMap(emptyMap()),
                        CborValue.CborNull,
                        CborValue.CborArray(listOf(recipient)),
                    ),
                ),
            ),
        )
        val aad = CborEncoder.encode(
            CborValue.CborArray(
                listOf(
                    CborValue.CborTextString("Encrypt"),
                    CborValue.CborByteString(protectedBytes),
                    CborValue.CborByteString(ByteArray(0)),
                ),
            ),
        )
        val out = ByteArrayOutputStream()
        out.write(envelopeBytes)
        val chunkCount = maxOf(1, (plaintext.size + chunkSize - 1) / chunkSize)
        for (i in 0 until chunkCount) {
            val slice = plaintext.copyOfRange(i * chunkSize, minOf((i + 1) * chunkSize, plaintext.size))
            val nonce = ByteArray(12)
            System.arraycopy(baseNonce, 0, nonce, 0, 7)
            nonce[7] = ((i ushr 24) and 0xff).toByte()
            nonce[8] = ((i ushr 16) and 0xff).toByte()
            nonce[9] = ((i ushr 8) and 0xff).toByte()
            nonce[10] = (i and 0xff).toByte()
            nonce[11] = if (i == chunkCount - 1) 0x01 else 0x00
            val gcm = Cipher.getInstance("AES/GCM/NoPadding")
            gcm.init(Cipher.ENCRYPT_MODE, SecretKeySpec(cek, "AES"), GCMParameterSpec(128, nonce))
            gcm.updateAAD(aad)
            out.write(gcm.doFinal(slice))
        }
        return out.toByteArray()
    }

    private fun aesKeyWrap(kek: ByteArray, plain: ByteArray): ByteArray {
        val ecb = Cipher.getInstance("AES/ECB/NoPadding")
        ecb.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"))
        val n = plain.size / 8
        var a = ByteArray(8) { 0xA6.toByte() }
        val b = Array(n) { plain.copyOfRange(it * 8, it * 8 + 8) }
        for (j in 0..5) {
            for (i in 1..n) {
                val block = ByteArray(16)
                System.arraycopy(a, 0, block, 0, 8)
                System.arraycopy(b[i - 1], 0, block, 8, 8)
                val enc = ecb.doFinal(block)
                val msb = enc.copyOfRange(0, 8)
                b[i - 1] = enc.copyOfRange(8, 16)
                val t = (n * j + i).toLong()
                a = ByteArray(8) { k -> (msb[k].toInt() xor ((t ushr (8 * (7 - k))) and 0xff).toInt()).toByte() }
            }
        }
        val out = ByteArray(8 + plain.size)
        System.arraycopy(a, 0, out, 0, 8)
        for (i in 0 until n) System.arraycopy(b[i], 0, out, 8 + i * 8, 8)
        return out
    }

    // ── Test Doubles ────────────────────────────────────────────────────────────────────────

    private object XorCipher : HavenCipher {
        override suspend fun decrypt(key: ByteArray, ciphertext: ByteArray, aad: ByteArray?) =
            Result.success(ByteArray(ciphertext.size) { (ciphertext[it].toInt() xor key[0].toInt()).toByte() })

        override fun decryptStream(key: ByteArray, ciphertext: Flow<ByteArray>, aad: ByteArray?): Flow<ByteArray> =
            ciphertext.map { chunk -> ByteArray(chunk.size) { (chunk[it].toInt() xor key[0].toInt()).toByte() } }
    }

    private class FakeHavenAol(var result: Result<ByteArray>) : HavenAol {
        var decryptCalls = 0
        override val canisterId: String = "test-canister"

        override suspend fun decrypt(item: MediaItem, session: WalletSession): Result<ByteArray> {
            decryptCalls++
            return result
        }

        override suspend fun hasCachedKey(item: MediaItem): Boolean = false
        override suspend fun decryptAll(
            items: List<MediaItem>,
            session: WalletSession,
            onProgress: suspend (Int, Int) -> Unit,
        ): List<Result<ByteArray>> = items.map { decrypt(it, session) }

        override suspend fun verificationKey(): Result<ByteArray> = Result.success(ByteArray(48))
        override suspend fun attestationPublicKey(): Result<ByteArray> = Result.success(ByteArray(32))
        override suspend fun clearFor(walletAddress: String) = Unit
    }

    private open class FakeHavenCache(
        var keepUnlocked: Boolean,
        private val remotePieces: Map<String, ByteArray>,
        private val fblBlobs: Map<String, ByteArray> = emptyMap(),
    ) : HavenCache {
        private val stored = LinkedHashMap<String, ByteArray>()
        var fetchCalls = 0
        var legacyFiles = 0
        var readerAfterFetch: cloud.filecoin.foc.cache.RawContentReader? = null
        var failureAfterFetch: Exception? = null
        var availabilityProbes = 0
        var failNextFetch: Throwable? = null
        var rawFailure: Exception? = null
        var rawReader: cloud.filecoin.foc.cache.RawContentReader? = null
        var seekFailure: Exception? = null

        override suspend fun openPlaybackRaw(piece: PieceRef): cloud.filecoin.foc.cache.RawContentReader? {
            if (fetchCalls > 0) {
                failureAfterFetch?.let { throw it }
                readerAfterFetch?.let { return it }
            }
            rawFailure?.let { throw it }
            return rawReader
        }

        override suspend fun openSeekablePiece(ref: PieceRef): PieceByteSource? {
            seekFailure?.let { throw it }
            return null
        }

        override suspend fun openFblPiece(manifestRef: PieceRef): PieceByteSource? {
            val blob = fblBlobs[manifestRef.pieceCid] ?: return null
            return object : PieceByteSource {
                override val totalBytes: Long = blob.size.toLong()
                override fun readAt(offset: Long, length: Int): ByteArray {
                    if (offset >= blob.size) return ByteArray(0)
                    val end = minOf(blob.size.toLong(), offset + length).toInt()
                    return blob.copyOfRange(offset.toInt(), end)
                }
                override fun awaitTotalBytes(): Long = blob.size.toLong()
                override fun close() = Unit
            }
        }

        override suspend fun get(ref: PieceRef): Result<ByteArray> =
            fetch(ref).map { stored.getValue(ref.pieceCid) }

        override fun stream(ref: PieceRef): Flow<ByteArray> = flow {
            val bytes = stored[ref.pieceCid] ?: run {
                fetch(ref).getOrThrow()
                stored.getValue(ref.pieceCid)
            }
            emit(bytes)
        }

        override suspend fun file(ref: PieceRef, transform: PieceTransform?): Result<File> {
            legacyFiles++
            return Result.failure(UnsupportedOperationException("Unexpected legacy file access"))
        }

        override suspend fun storesUnlocked(): Boolean = keepUnlocked

        override suspend fun isAvailable(ref: PieceRef): Boolean {
            availabilityProbes++
            return ref.pieceCid in stored || ref.pieceCid in remotePieces
        }

        override suspend fun exists(pieceCid: String): Boolean = pieceCid in stored

        override suspend fun fetch(ref: PieceRef): Result<Unit> {
            fetchCalls++
            failNextFetch?.let { err ->
                failNextFetch = null
                return Result.failure(err)
            }
            val bytes = remotePieces[ref.pieceCid]
                ?: return Result.failure(HavenError.CacheMiss("Missing ${ref.pieceCid}"))
            stored[ref.pieceCid] = bytes
            return Result.success(Unit)
        }

        override suspend fun remove(pieceCid: String) {
            stored.remove(pieceCid)
        }

        override suspend fun space(): CacheSpace =
            CacheSpace(quotaBytes = 1_000_000L, usedBytes = stored.values.sumOf { it.size.toLong() }, itemCount = stored.size)

        override suspend fun clearFor(walletAddress: String) = stored.clear()
        override suspend fun clearUnlockedFor(walletAddress: String) = Unit
        override suspend fun clearExpiredFor(walletAddress: String) = Unit
    }

    private open class BaseFileStore(private val dir: File) {
        fun findFile(pieceCid: String): File? =
            File(dir, "$pieceCid.bin").takeIf { it.isFile && it.length() > 0 }

        suspend fun writeFile(
            pieceCid: String,
            chunks: Flow<ByteArray>,
            onBytesWritten: (Long) -> Unit,
        ): Result<File> = runCatching {
            dir.mkdirs()
            val target = File(dir, "$pieceCid.bin")
            var written = 0L
            target.outputStream().use { out ->
                chunks.collect { chunk ->
                    out.write(chunk)
                    written += chunk.size
                    onBytesWritten(written)
                }
            }
            target
        }

        fun evictFile(pieceCid: String) {
            File(dir, "$pieceCid.bin").delete()
        }

        fun clearDir() {
            dir.deleteRecursively()
        }

        fun bytesUsed(): Long =
            dir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private class FakeUnlockedStore(dir: File) : BaseFileStore(dir), UnlockedStore {
        var room = true
        override suspend fun hasRoomFor(bytes: Long): Boolean = room
        override suspend fun find(pieceCid: String): File? = findFile(pieceCid)
        override suspend fun exists(pieceCid: String): Boolean = findFile(pieceCid) != null
        override suspend fun write(pieceCid: String, chunks: Flow<ByteArray>, onBytesWritten: (Long) -> Unit): Result<File> =
            writeFile(pieceCid, chunks, onBytesWritten)
        override suspend fun evict(pieceCid: String) = evictFile(pieceCid)
        override suspend fun clearFor(walletAddress: String) = clearDir()
        override suspend fun usedBytes(): Long = bytesUsed()
    }

    private class FakePlaintextSpool(dir: File) : BaseFileStore(dir), PlaintextSpool {
        suspend fun exists(pieceCid: String): Boolean = findFile(pieceCid) != null
        override suspend fun find(pieceCid: String): File? = findFile(pieceCid)
        override suspend fun write(pieceCid: String, chunks: Flow<ByteArray>, onBytesWritten: (Long) -> Unit): Result<File> =
            writeFile(pieceCid, chunks, onBytesWritten)
        override suspend fun evict(pieceCid: String) = evictFile(pieceCid)
        override suspend fun clearFor(walletAddress: String) = clearDir()
        override suspend fun usedBytes(): Long = bytesUsed()
    }
}
