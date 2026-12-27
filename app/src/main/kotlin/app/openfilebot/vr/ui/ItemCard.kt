package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.AccessState
import app.ipfsmedia.core.library.ItemKind
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.OfflineState
import app.ipfsmedia.core.library.PlayableEntry
import app.ipfsmedia.core.library.Song
import app.ipfsmedia.core.library.countOf
import app.ipfsmedia.core.library.formatAge
import app.ipfsmedia.core.library.formatBytes
import app.ipfsmedia.core.library.formatClock
import app.ipfsmedia.core.library.formatLength
import app.ipfsmedia.core.library.playEntries
import app.ipfsmedia.core.library.resolveEntry
import app.ipfsmedia.core.library.songEntry
import app.ipfsmedia.core.library.toPlayable
import app.ipfsmedia.core.library.wholeEntry
import app.ipfsmedia.core.player.DownloadState
import app.openfilebot.vr.look.Entry
import app.openfilebot.vr.look.HoldButton
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Quiet
import app.openfilebot.vr.look.Tag
import app.openfilebot.vr.look.Tone
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Weight
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.Library
import app.openfilebot.vr.model.Words
import app.openfilebot.vr.viewing.ResumeRule

/** Everything you can do with one picture besides pressing it. */
@Composable
internal fun ItemPage(id: String) {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val films by app.parts.films().films.collectAsState()
    val downloads by app.parts.downloads().states.collectAsState()
    val item = library.item(id)
    if (item == null) {
        CardFrame("No longer listed") {
            Quiet(Icons.Film, "This is not there any more", Modifier.fillMaxSize(), "Uploads are listed for a limited time.")
        }
        return
    }
    val memory = films[id]
    val now = remember(id) { System.currentTimeMillis() }
    CardFrame(item.title, lead = "By ${item.uploaderName}") {
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            Column(Modifier.width(300.dp).verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Look.Picture)) {
                    Cover(item.id, Modifier.fillMaxSize())
                    Progress(memory, Modifier.align(Alignment.BottomStart))
                }
                Spacer(Modifier.height(14.dp))
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Library.badge(item, memory)?.let { Tag(it, icon = Icons.Glasses) }
                    formatLength(item.durationMs)?.let { Tag(it, icon = Icons.Clock) }
                    Tag(item.daoName ?: "Open to everyone", icon = if (item.daoName == null) Icons.Eye else Icons.Group)
                    item.media.sizeBytes?.let { Tag(formatBytes(it), icon = Icons.Keep) }
                    formatAge(item.createdAtMillis, now)?.let { Tag("Uploaded ${it.replaceFirstChar(Char::lowercase)}", icon = Icons.New) }
                    Words.listing(item, now)?.let { Tag(it, icon = Icons.Clock) }
                }
                item.media.description?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(12.dp))
                    Txt(it, style = Type.Small, color = Look.Ash, maxLines = 12)
                }
            }
            if (item.access.isLocked) Locked(item, Modifier.weight(1f)) else Doings(item, downloads[id], ResumeRule.startAt(memory) != null, Modifier.weight(1f))
        }
    }
}

/** Why it does not open, and what would open it. Never a price, never a place to buy. */
@Composable
private fun Locked(item: LibraryItem, modifier: Modifier) {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val group = library.dao(item.daoKey)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Txt(Words.locked(item) ?: "Locked", style = Type.Heading)
        if (item.access == AccessState.NOT_OPEN_YET) {
            Txt("It opens for every member at once, when its group reaches the target.", color = Look.Ash)
        } else {
            Txt("It opens for any wallet that holds the group’s token.", color = Look.Ash)
            if (group != null) WordButton("What it takes", { app.commands.openTokens(group.key) }, weight = Weight.MAIN, icon = Icons.Token)
        }
        FavouriteLine(item)
    }
}

@Composable
private fun Doings(upload: LibraryItem, download: DownloadState?, started: Boolean, modifier: Modifier) {
    val app = LocalApp.current
    val commands = app.commands
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        item {
            Row(Modifier.padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                WordButton(if (started) "Carry on" else "Play", { commands.press(upload, listOf(upload)) }, weight = Weight.MAIN, icon = Icons.Play)
                if (started) WordButton("Start over", { commands.watch(listOf(upload.wholeEntry()), fromStart = true) }, icon = Icons.Restart)
            }
        }
        item { KeepLine(upload, download) }
        item { FavouriteLine(upload) }
        item {
            Line("Add to a list", { app.state.openCard(CardPage.AddToList(listOf(upload.wholeEntry()))) }, icon = Icons.List)
        }
        val songs = upload.songs
        if (upload.kind == ItemKind.ALBUM) {
            item { Heading(if (songs == null) "Its songs appear once it has been opened" else countOf(songs.size, "song")) }
            if (songs != null) itemsIndexed(songs, key = { _, song -> song.index }) { at, song -> SongLine(upload, song, at) }
        }
    }
}

@Composable
private fun SongLine(album: LibraryItem, song: Song, at: Int) {
    val app = LocalApp.current
    Line(
        text = song.title,
        onPress = { app.commands.watch(album.playEntries(), at) },
        onHold = { app.state.openCard(CardPage.AddToList(listOf(album.songEntry(song)))) },
        holdName = "Add to a list",
        start = { hand -> Txt("${at + 1}", Modifier.width(26.dp), style = Type.Digits, color = if (hand.on) Look.Ink else Look.Ash) },
        end = { hand ->
            song.durationMs?.let { Txt(formatClock(it), style = Type.Digits, color = if (hand.on) Look.Ink else Look.Ash) }
        },
    )
}

@Composable
private fun FavouriteLine(item: LibraryItem) {
    val app = LocalApp.current
    Line(
        if (item.isFavourite) "In your favourites" else "Add to favourites",
        { app.commands.toggleFavourite(item) },
        icon = if (item.isFavourite) Icons.HeartFull else Icons.Heart,
    )
}

/** One line that is always about the same thing: whether this plays with no network. */
@Composable
private fun KeepLine(item: LibraryItem, download: DownloadState?) {
    val app = LocalApp.current
    val commands = app.commands
    // Without unlocked copies nothing stays for good, so there is no difference to point out.
    val unlocked by app.parts.settings().keepUnlocked.collectAsState(initial = true)
    when (download) {
        DownloadState.Queued -> Line("Waiting to be kept", { commands.stopKeeping(item) }, detail = "Press to pause", icon = Icons.Keep)
        DownloadState.Running -> Line("Being kept", { commands.stopKeeping(item) }, detail = "It arrives in one piece, so there is no percentage. Press to pause", icon = Icons.Keep)
        DownloadState.Paused -> Line("Paused", { commands.carryOnKeeping(item) }, detail = "Press to carry on", icon = Icons.Pause)
        DownloadState.NeedsSignature -> Line(
            "Needs one tap on your phone", { commands.keep(item) },
            detail = "It is here, but still locked. Press to ask your phone. It proves what you hold and costs nothing", icon = Icons.Phone,
        )
        is DownloadState.Failed -> Line("Could not be kept", { commands.keep(item) }, detail = "${Words.of(download.message).first} Press to try again", icon = Icons.Warn)
        null -> when (item.offline) {
            OfflineState.ON_DEVICE -> Column {
                val onlyWatched = unlocked && !item.keptOnPurpose
                Note(Words.here(item, onlyWatched), Modifier.padding(horizontal = 14.dp, vertical = 12.dp), Tone.DONE, Icons.Kept)
                if (onlyWatched) Line("Keep on headset", { commands.keep(item) }, detail = "Then it stays until you remove it", icon = Icons.Keep)
                if (item.isListed) {
                    Line("Remove from headset", { commands.letGo(item) }, icon = Icons.Trash)
                } else {
                    // There is nowhere left to get it from.
                    HoldButton("Hold to remove it for good", { commands.letGo(item) }, Modifier.padding(14.dp), icon = Icons.Trash, grave = true)
                }
            }
            OfflineState.PARTIAL -> Line("Keep the rest", { commands.keep(item) }, detail = "Part of it is here from watching", icon = Icons.Keep)
            OfflineState.EXPIRED -> Line("Keep on headset again", { commands.keep(item) }, detail = "The copy here is older than you allow in Settings", icon = Icons.Keep)
            OfflineState.NOT_DOWNLOADED -> Line("Keep on headset", { commands.keep(item) }, detail = "Then it plays with no network", icon = Icons.Keep)
        }
    }
}

/** With nothing to add, this only makes a new list. */
@Composable
internal fun AddToListPage(entries: List<PlayableEntry>) {
    val app = LocalApp.current
    val lists by app.parts.userData().playlists.collectAsState(initial = emptyList())
    var name by remember { mutableStateOf("") }
    val make = { if (name.isNotBlank()) app.commands.newList(name, entries) }
    CardFrame(if (entries.isEmpty()) "New list" else "Add to which list?") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Entry(
                value = name, onChange = { name = it.take(60) }, hint = "Name of a new list", modifier = Modifier.weight(1f),
                action = ImeAction.Done, capitals = true, takeFocus = entries.isEmpty(), onDone = { make() },
            )
            WordButton("Make it", { make() }, weight = Weight.MAIN, enabled = name.isNotBlank())
        }
        Spacer(Modifier.height(14.dp))
        if (entries.isNotEmpty()) {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(lists, key = { it.playlist.id }) { list ->
                    Line(
                        list.playlist.name, { app.commands.addToList(list.playlist.id, list.playlist.name, entries) },
                        detail = countOf(list.entryCount, "film"), icon = Icons.List,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ListPage(id: Long) {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val list by remember(id) { app.parts.userData().playlist(id) }.collectAsState(initial = null)
    val rows by remember(id) { app.parts.userData().playlistEntries(id) }.collectAsState(initial = null)
    val known = rows
    CardFrame(list?.name.orEmpty()) {
        when {
            known == null -> Unit
            known.isEmpty() -> Quiet(Icons.List, "This list is empty", Modifier.weight(1f).fillMaxWidth(), "Hold a picture on the wall and choose Add to a list.")
            else -> {
                val resolved = remember(known, library) { known.map { it to resolveEntry(it.entry.toPlayable(), library) } }
                LazyColumn(Modifier.weight(1f)) {
                    itemsIndexed(resolved, key = { _, row -> row.first.id }) { at, (row, entry) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Line(
                                text = entry.entry.title,
                                modifier = Modifier.weight(1f),
                                detail = if (entry.isPlayable) formatLength(entry.entry.durationMs) else "Cannot be opened right now",
                                onPress = {
                                    if (entry.isPlayable) {
                                        app.commands.watch(
                                            resolved.filter { it.second.isPlayable }.map { it.second.entry },
                                            resolved.take(at).count { it.second.isPlayable },
                                        )
                                    }
                                },
                                start = { Cover(entry.entry.recordKey, Modifier.width(72.dp).aspectRatio(16f / 9f).clip(Look.Picture)) },
                            )
                            IconButton(Icons.Minus, "Take off this list", { app.commands.takeOffList(row.id) })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        HoldButton("Hold to delete this list", { app.commands.deleteList(id) }, forMs = 1_200, icon = Icons.Trash)
    }
}
