package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.LibraryState
import app.ipfsmedia.core.library.PlayableEntry
import app.ipfsmedia.core.library.countOf
import app.ipfsmedia.core.library.formatAge
import app.ipfsmedia.core.library.resolveEntry
import app.ipfsmedia.core.library.toPlayable
import app.ipfsmedia.core.library.wholeEntry
import app.openfilebot.vr.look.HoldButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Quiet
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.Library
import app.openfilebot.vr.model.YoursTab
import app.openfilebot.vr.model.clock
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.ResumeRule

/** The right wing: what is yours. All of it lives on this headset and nowhere else. */
@Composable
fun YoursPane() {
    val app = LocalApp.current
    val state = app.state
    Slab(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            ) {
                HeadButton(Icons.Heart, YoursTab.FAVOURITES.label, state.yours == YoursTab.FAVOURITES) { state.yours = YoursTab.FAVOURITES }
                HeadButton(Icons.Clock, YoursTab.HISTORY.label, state.yours == YoursTab.HISTORY) { state.yours = YoursTab.HISTORY }
                HeadButton(Icons.Keep, YoursTab.KEPT.label, state.yours == YoursTab.KEPT) { state.yours = YoursTab.KEPT }
                HeadButton(Icons.List, YoursTab.LISTS.label, state.yours == YoursTab.LISTS) { state.yours = YoursTab.LISTS }
            }
            Txt(state.yours.label, Modifier.fillMaxWidth().padding(bottom = 6.dp), style = Type.Label, color = Look.Ash, align = TextAlign.Center)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (state.yours) {
                    YoursTab.FAVOURITES -> Favourites()
                    YoursTab.HISTORY -> History()
                    YoursTab.KEPT -> Kept()
                    YoursTab.LISTS -> Lists()
                }
            }
        }
    }
}

@Composable
private fun Favourites() {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val rows by app.parts.userData().favourites.collectAsState(initial = null)
    val entries = remember(rows) { rows?.map { it.entry.toPlayable() } } ?: return
    if (entries.isEmpty()) {
        Quiet(Icons.Heart, "No favourites yet", Modifier.fillMaxSize(), "Hold a picture, or use the heart while you watch.")
    } else {
        Rows(entries, library, second = null)
    }
}

@Composable
private fun Kept() {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val entries = remember(library) { library.items.filter(Library::isKept).map { it.wholeEntry() } }
    if (entries.isEmpty()) {
        Quiet(Icons.Keep, "Nothing kept here", Modifier.fillMaxSize(), "What you keep plays with no network.")
    } else {
        Rows(entries, library, second = null)
    }
}

@Composable
private fun History() {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val rows by app.parts.userData().history.collectAsState(initial = null)
    // Each film once, as last watched: a list of evenings, not a log.
    val watched = remember(rows) { rows?.distinctBy { it.entry.recordKey to it.entry.chapterIndex } } ?: return
    if (watched.isEmpty()) {
        Quiet(Icons.Clock, "Nothing watched yet", Modifier.fillMaxSize(), "This list never leaves the headset.")
        return
    }
    val now = remember(rows) { System.currentTimeMillis() }
    val ages = remember(watched) { watched.associate { "${it.entry.recordKey}#${it.entry.chapterIndex}" to formatAge(it.playedAtMs, now) } }
    Column(Modifier.fillMaxSize()) {
        Rows(remember(watched) { watched.map { it.entry.toPlayable() } }, library, second = { ages[it.id] }, Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.CenterEnd) {
            HoldButton("Hold to clear", { app.commands.forgetAllWatched() }, forMs = 1_200, icon = Icons.Trash)
        }
    }
}

@Composable
private fun Lists() {
    val app = LocalApp.current
    val lists by app.parts.userData().playlists.collectAsState(initial = null)
    val known = lists ?: return
    Column(Modifier.fillMaxSize()) {
        if (known.isEmpty()) {
            Quiet(Icons.List, "No lists yet", Modifier.weight(1f).fillMaxWidth(), "Line films up for an evening, or for someone.")
        } else {
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                items(known, key = { it.playlist.id }) { list ->
                    Line(
                        text = list.playlist.name,
                        detail = countOf(list.entryCount, "film"),
                        icon = Icons.List,
                        onPress = { app.state.openCard(CardPage.ListOfFilms(list.playlist.id)) },
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.CenterEnd) {
            WordButton("New list", { app.state.openCard(CardPage.AddToList(emptyList())) }, icon = Icons.Plus)
        }
    }
}

/** Films as rows. Pressing one plays the list from there; what can no longer be opened says so and stays put. */
@Composable
internal fun Rows(
    entries: List<PlayableEntry>,
    library: LibraryState,
    second: ((PlayableEntry) -> String?)?,
    modifier: Modifier = Modifier,
) {
    val app = LocalApp.current
    val films by app.parts.films().films.collectAsState()
    val resolved = remember(entries, library) { entries.map { resolveEntry(it, library) } }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
        // The same film may be in a list twice, so its place is part of its key.
        itemsIndexed(resolved, key = { at, row -> "$at/${row.entry.id}" }) { at, row ->
            val item = row.item
            val playable = row.isPlayable
            Line(
                text = row.entry.title,
                detail = when {
                    item == null -> "No longer listed"
                    !playable -> "Cannot be opened"
                    else -> listOfNotNull(left(row.entry, films[row.entry.recordKey]), second?.invoke(row.entry)).joinToString(" · ").ifEmpty { null }
                },
                enabled = item != null,
                onPress = {
                    if (playable) {
                        val line = resolved.filter { it.isPlayable }.map { it.entry }
                        app.commands.watch(line, resolved.take(at).count { it.isPlayable })
                    } else if (item != null) {
                        app.commands.hold(item)
                    }
                },
                onHold = item?.let { known -> { app.commands.hold(known) } },
                holdName = "More about it",
                start = { Cover(row.entry.recordKey, Modifier.size(72.dp, 41.dp).clip(Look.Picture)) },
            )
        }
    }
}

/** `00:27:24` of a film that was started, its length otherwise. */
private fun left(entry: PlayableEntry, memory: FilmMemory?): String? = when {
    memory != null && ResumeRule.startAt(memory) != null -> clock(memory.positionMs)
    memory?.watched == true -> "Watched"
    else -> entry.durationMs?.let(::clock)
}
