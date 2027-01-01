package app.openfilebot.vr.model

import app.ipfsmedia.core.library.ItemKind
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.LibraryState
import app.ipfsmedia.core.library.OfflineState
import app.ipfsmedia.core.library.PlayableEntry
import app.ipfsmedia.core.library.countOf
import app.ipfsmedia.core.library.formatLength
import app.ipfsmedia.core.library.playEntries
import app.ipfsmedia.core.library.search
import app.ipfsmedia.core.library.wholeEntry
import app.ipfsmedia.core.player.DownloadState
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.FormatDetector
import app.openfilebot.vr.viewing.FormatEvidence
import app.openfilebot.vr.viewing.ResumeRule

/** A stretch of the wall with a name over it. Without grouping there is one, with none. */
data class Shelf(val key: String, val name: String?, val items: List<LibraryItem>)

/** What to say under a picture: the one thing that matters most about it, and nothing else. */
data class Caption(val text: String, val kind: Kind) {
    enum class Kind { LOCKED, BUSY, STARTED, KEPT, PLAIN, TROUBLE }
}

/** Turns the library into what the wall shows. No state, no Android: just rules. */
object Library {

    data class WallResults(val items: List<LibraryItem>, val matchesInAll: Int)

    fun wall(state: LibraryState, channel: Channel, sort: SortBy, query: String, seenBlock: Long): List<LibraryItem> =
        wallResults(state, channel, sort, query, seenBlock).items

    /**
     * What goes on the wall. A locked upload is shown, but after everything that opens, so the first
     * screenful is always something to watch.
     */
    fun wallResults(state: LibraryState, channel: Channel, sort: SortBy, query: String, seenBlock: Long): WallResults {
        val from = if (query.isBlank()) state.items else found(state, query)
        val here = when (channel) {
            Channel.All -> from
            Channel.New -> from.filter { isNew(it, seenBlock) }
            Channel.Kept -> from.filter(::isKept)
            Channel.Music -> from.filter { it.kind == ItemKind.ALBUM }
            is Channel.Group -> state.itemsOf(channel.key).let { group -> if (query.isBlank()) group else group.filter { it in from } }
        }
        // Search results are already in order of how well they match.
        val sorted = if (query.isNotBlank()) {
            here
        } else {
            when (sort) {
                SortBy.NEWEST -> here
                SortBy.NAME -> here.sortedBy { it.title.lowercase() }
                SortBy.LONGEST -> here.sortedByDescending { it.durationMs ?: 0L }
                SortBy.SHORTEST -> here.sortedBy { it.durationMs ?: Long.MAX_VALUE }
            }
        }
        val (open, locked) = sorted.partition { it.access.canOpen }
        return WallResults(open + locked, from.size)
    }

    private fun found(state: LibraryState, query: String): List<LibraryItem> {
        val results = search(query, state)
        val bySong = results.songs.map { it.album }
        return (results.videos + results.albums + bySong).distinctBy { it.id }
    }

    fun shelves(items: List<LibraryItem>, grouping: Grouping): List<Shelf> {
        if (grouping == Grouping.ALL) return listOf(Shelf("all", null, items))
        return items.groupBy { it.daoKey }
            .map { (key, group) -> Shelf(key ?: "public", group.first().daoName ?: "Open to everyone", group) }
            .sortedBy { shelf -> if (shelf.items.any { it.access.canOpen }) 0 else 1 }
    }

    /** Plays with no network, whether it was kept on purpose or is still here from being watched. */
    fun isKept(item: LibraryItem): Boolean = item.offline == OfflineState.ON_DEVICE

    fun isNew(item: LibraryItem, seenBlock: Long): Boolean =
        item.access.canOpen && !item.isOwn && seenBlock > 0 && (item.createdAtBlock ?: 0L) > seenBlock

    /** One line, chosen in order of how much it would matter to someone about to press it. */
    fun caption(item: LibraryItem, memory: FilmMemory?, download: DownloadState?): Caption {
        Words.locked(item)?.let { return Caption(it, Caption.Kind.LOCKED) }
        when (download) {
            DownloadState.Queued -> return Caption("Waiting to be kept", Caption.Kind.BUSY)
            DownloadState.Running -> return Caption("Being kept", Caption.Kind.BUSY)
            DownloadState.Paused -> return Caption("Paused", Caption.Kind.BUSY)
            DownloadState.NeedsSignature -> return Caption("Needs your phone", Caption.Kind.TROUBLE)
            is DownloadState.Failed -> return Caption("Could not be kept", Caption.Kind.TROUBLE)
            null -> Unit
        }
        ResumeRule.minutesLeft(memory)?.let { return Caption("$it min left", Caption.Kind.STARTED) }
        val badge = badge(item, memory)
        val length = lengthOf(item)
        val kept = isKept(item)
        // "Kept" is a promise. What is only here from being watched may go when its room is needed.
        val here = if (!kept) null else if (item.keptOnPurpose) "kept" else "on headset"
        val text = listOfNotNull(badge, length, "watched".takeIf { memory?.watched == true }, here).joinToString(" · ")
        return Caption(text.replaceFirstChar { it.uppercase() }, if (kept) Caption.Kind.KEPT else Caption.Kind.PLAIN)
    }

    /** `180° 3D`, from what was chosen for it, or from its name when that is plain about it. */
    fun badge(item: LibraryItem, memory: FilmMemory?): String? {
        if (item.kind != ItemKind.VIDEO) return null
        memory?.format?.let { return it.badge }
        val guess = FormatDetector.detect(FormatEvidence("${item.title} ${item.media.filenameHint.orEmpty()}", 0, 0))
        return guess.format.badge.takeUnless { guess.uncertain }
    }

    private fun lengthOf(item: LibraryItem): String? {
        val songs = item.songs
        if (item.kind == ItemKind.ALBUM && !songs.isNullOrEmpty()) return countOf(songs.size, "song")
        return formatLength(item.durationMs)
    }

    /**
     * What pressing [item] plays, and what follows it. A film brings the rest of its shelf along, so
     * "next" means the next one you could see; an album brings its songs.
     */
    fun lineFrom(item: LibraryItem, shelf: List<LibraryItem>): Pair<List<PlayableEntry>, Int> {
        if (item.kind == ItemKind.ALBUM) return item.playEntries() to 0
        val films = shelf.filter { it.kind == ItemKind.VIDEO && it.access.canOpen }
        val at = films.indexOfFirst { it.id == item.id }
        return if (at < 0) listOf(item.wholeEntry()) to 0 else films.map { it.wholeEntry() } to at
    }
}
