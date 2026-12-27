package haven.mobile.core.cache

import cloud.filecoin.foc.cache.FblReader
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest

/** [FblPieceSource] adapts foc's FBL session/reader to the player's byte-source contract. */
class FblPieceSourceTest {

    private fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    private fun rawCid(data: ByteArray): ByteArray =
        byteArrayOf(1, 0x55, 0x12, 32) + sha256(data)

    @Test
    fun bareBytesRootReadsAndClamps() {
        val data = "hello fbl world".toByteArray()
        val source = FblPieceSource(FblReader(rawCid(data)) { data })
        assertEquals(data.size.toLong(), source.totalBytes)
        assertEquals(data.size.toLong(), source.awaitTotalBytes())
        assertArrayEquals("llo".toByteArray(), source.readAt(2, 3))
        // Reads past the end clamp instead of raising, per PieceByteSource.
        assertArrayEquals("ld".toByteArray(), source.readAt(data.size - 2L, 8))
        assertArrayEquals(ByteArray(0), source.readAt(data.size.toLong(), 4))
        assertArrayEquals(ByteArray(0), source.readAt(0, 0))
    }

    @Test
    fun twoLeafTreeReadsAcrossLeaves() {
        val leafA = "aaaa".toByteArray()
        val leafB = "bbb".toByteArray()
        val cidA = rawCid(leafA)
        val cidB = rawCid(leafB)
        // Root block [[4, link A], [3, link B]] as DAG-CBOR (hand-built, as in
        // foc-cache's own reader tests).
        fun link(cid: ByteArray) = byteArrayOf(0xD8.toByte(), 0x2A, 0x58, 0x25, 0) + cid
        val rootBlock = byteArrayOf(0x82.toByte()) +
            byteArrayOf(0x82.toByte(), 0x04) + link(cidA) +
            byteArrayOf(0x82.toByte(), 0x03) + link(cidB)
        val rootCid = byteArrayOf(1, 0x71, 0x12, 32) + sha256(rootBlock)
        val store = mapOf(
            rootCid.joinToString("") { "%02x".format(it.toInt() and 0xFF) } to rootBlock,
            cidA.joinToString("") { "%02x".format(it.toInt() and 0xFF) } to leafA,
            cidB.joinToString("") { "%02x".format(it.toInt() and 0xFF) } to leafB,
        )
        val reader = FblReader(rootCid) { cid ->
            store[cid.joinToString("") { "%02x".format(it.toInt() and 0xFF) }]
                ?: throw IllegalStateException("missing block")
        }
        val source = FblPieceSource(reader)
        assertEquals(7L, source.totalBytes)
        assertArrayEquals("aaaabbb".toByteArray(), source.readAt(0, 7))
        assertArrayEquals("ab".toByteArray(), source.readAt(3, 2))
    }

    @Test
    fun fblFailuresSurfaceAsIOException() {
        val data = "abc".toByteArray()
        val source = FblPieceSource(FblReader(rawCid(data)) {
            throw IllegalStateException("no network")
        })
        assertThrows(IOException::class.java) { source.readAt(0, 3) }
        assertThrows(IOException::class.java) { source.readAt(-1, 1) }
        assertThrows(IOException::class.java) { source.readAt(0, -1) }
    }

    @Test
    fun interruptedLeafFetchPropagatesInterruptedIOExceptionAndRestoresInterruptFlag() {
        val leafA = "aaaa".toByteArray()
        val cidA = rawCid(leafA)
        val rootBlock = byteArrayOf(0x81.toByte(), 0x82.toByte(), 0x04, 0xD8.toByte(), 0x2A, 0x58, 0x25, 0) + cidA
        val rootCid = byteArrayOf(1, 0x71, 0x12, 32) + sha256(rootBlock)

        val reader = FblReader(rootCid) { cid ->
            if (cid.contentEquals(rootCid)) rootBlock
            else throw InterruptedException("exoplayer seek cancellation")
        }
        val source = FblPieceSource(reader)
        try {
            assertThrows(InterruptedIOException::class.java) { source.readAt(0, 4) }
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
    }

    @Test
    fun bareReaderImplementsVerifiedCompletionSource() {
        val data = "ready".toByteArray()
        val source = FblPieceSource(FblReader(rawCid(data)) { data })
        assertTrue(source.isComplete)
        var fired = 0
        source.onVerifiedComplete { fired++ }.close()
        assertEquals(1, fired)
    }
}
