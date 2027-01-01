package app.ipfsmedia.core.player

import dev.ic.kotlin.crypto.fee.FeeRangeSource
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class PlaybackSessionsTest {
    private var wallet = "first"
    private val sessions = PlaybackSessions { wallet }
    private val media = record("sample", gated = true, pieceCid = "primary")
    private fun candidate(piece: String = "primary") =
        StreamingSession(media.id, piece, mockk<FeeRangeSource>(), null, ByteArray(32) { 4 }, 20)

    @Test fun compatibleOpensShareOneSessionAndRetireTheLoser() {
        val first = sessions.begin(media.id)
        val second = sessions.begin(media.id)
        // A later seek may finish its catalog lookup first.
        assertNull(sessions.resolve(second, wallet, media))
        assertNull(sessions.resolve(first, wallet, media))
        val winner = sessions.publish(first, candidate())
        val loser = candidate()
        assertSame(winner, sessions.publish(second, loser))
        assertTrue(loser.isClosed)
        assertArrayEquals(ByteArray(32), loser.cek)
        sessions.finish(first)
        sessions.finish(second)
        val seek = sessions.begin(media.id)
        assertSame(winner, sessions.resolve(seek, wallet, media))
        sessions.clear()
    }

    @Test fun forgottenAndReplacedOpensCannotPublish() {
        val first = sessions.begin(media.id)
        sessions.resolve(first, wallet, media)
        val next = sessions.begin(media.id)
        sessions.resolve(next, wallet, record(media.id, gated = true, pieceCid = "replacement"))
        val late = candidate()
        assertThrows(CancellationException::class.java) { sessions.publish(first, late) }
        assertTrue(late.isClosed)
        sessions.forget(media.id)
        val forgotten = candidate("replacement")
        assertThrows(CancellationException::class.java) { sessions.publish(next, forgotten) }
        assertTrue(forgotten.isClosed)
        val pending = sessions.begin(media.id)
        sessions.clear()
        assertThrows(CancellationException::class.java) { sessions.resolve(pending, wallet, media) }
    }

    @Test fun walletAndGateChangesRetireEvenWhenPieceMatches() {
        val first = sessions.begin(media.id)
        sessions.resolve(first, wallet, media)
        val old = sessions.publish(first, candidate())
        old.acquire()
        sessions.finish(first)
        wallet = "second"
        val second = sessions.begin(media.id)
        assertNull(sessions.resolve(second, wallet, media))
        assertTrue(old.isClosed)
        assertEquals(4, old.cek!!.first().toInt())
        old.release()
        assertArrayEquals(ByteArray(32), old.cek)
        val current = sessions.publish(second, candidate())
        val changed = sessions.begin(media.id)
        assertNull(sessions.resolve(changed, wallet, media.copy(gate = null)))
        assertTrue(current.isClosed)
        wallet = "third"
        val stale = candidate()
        assertThrows(CancellationException::class.java) { sessions.publish(changed, stale) }
        assertTrue(stale.isClosed)
    }
}
