package app.ipfsmedia.core.player

import cloud.filecoin.foc.cache.PieceRef
import haven.mobile.core.domain.GateMetadata
import haven.mobile.core.domain.MediaItem
import haven.mobile.core.domain.TokenGate
import kotlinx.coroutines.CancellationException

/** One owner per record. No file, key or transfer work runs under the registry lock. */
internal class PlaybackSessions(private val wallet: () -> String?) {
    internal data class Identity(
        val wallet: String,
        val piece: PieceRef,
        val encrypted: Boolean,
        val gate: TokenGate?,
        val metadata: GateMetadata?,
    )

    internal class Opening(val record: String, val order: Long) {
        var identity: Identity? = null
    }

    private class Entry {
        var latest = 0L
        var identity: Identity? = null
        var session: StreamingSession? = null
        val pending = mutableSetOf<Opening>()
    }

    private val records = mutableMapOf<String, Entry>()
    private var sequence = 0L

    @Synchronized fun begin(record: String): Opening {
        val opening = Opening(record, ++sequence)
        records.getOrPut(record) { Entry() }.pending.add(opening)
        return opening
    }

    private fun expired(): Nothing = throw CancellationException("Playback request expired")

    fun resolve(opening: Opening, address: String, media: MediaItem): StreamingSession? {
        val identity = Identity(address, requireNotNull(media.pieceRef), media.isEncrypted, media.gate, media.encryptionMetadata)
        var retired: StreamingSession? = null
        val live = synchronized(this) {
            val entry = records[opening.record] ?: expired()
            if (opening !in entry.pending || wallet() != address) expired()
            if (entry.identity != identity) {
                if (opening.order < entry.latest) expired()
                // A change and subsequent return to the same piece must not revive an old open.
                if (entry.identity != null) entry.pending.removeAll { it.order < opening.order }
                retired = entry.session
                entry.session = null
                entry.identity = identity
            }
            opening.identity = identity
            entry.latest = maxOf(entry.latest, opening.order)
            entry.session?.takeUnless { it.isClosed }
        }
        retired?.close()
        return live
    }

    /** Takes ownership of the candidate even when it loses a race or has been revoked. */
    fun publish(opening: Opening, candidate: StreamingSession): StreamingSession {
        val winner = synchronized(this) {
            val entry = records[opening.record]
            val identity = opening.identity
            if (entry == null || identity == null || opening !in entry.pending ||
                entry.identity != identity || wallet() != identity.wallet ||
                candidate.recordKey != opening.record || candidate.pieceCid != identity.piece.pieceCid
            ) null else entry.session?.takeUnless { it.isClosed } ?: candidate.also { entry.session = it }
        }
        if (winner !== candidate) candidate.close()
        return winner ?: expired()
    }

    @Synchronized fun finish(opening: Opening) {
        val entry = records[opening.record] ?: return
        entry.pending.remove(opening)
        if (entry.pending.isEmpty() && entry.session == null) records.remove(opening.record)
    }

    @Synchronized fun isBorrowed(record: String) = (records[record]?.session?.borrowerCount ?: 0) > 0

    fun forget(record: String) {
        synchronized(this) { records.remove(record)?.session }?.close()
    }

    fun clear() {
        val retired = synchronized(this) {
            records.values.mapNotNull { it.session }.also { records.clear() }
        }
        retired.forEach { it.close() }
    }
}
