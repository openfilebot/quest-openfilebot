package app.openfilebot.vr.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.ItemKind
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.LibraryState
import app.ipfsmedia.core.player.DownloadState
import app.openfilebot.vr.look.Entry
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Pressable
import app.openfilebot.vr.look.Quiet
import app.openfilebot.vr.look.Segments
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Tone
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Waiting
import app.openfilebot.vr.model.Caption
import app.openfilebot.vr.model.Channel
import app.openfilebot.vr.model.Grouping
import app.openfilebot.vr.model.Library
import app.openfilebot.vr.model.SortBy
import app.openfilebot.vr.model.Words
import app.openfilebot.vr.viewing.FilmMemory

/** The middle: every picture there is, four across. Press one and it plays. */
@Composable
fun WallPane() {
    val app = LocalApp.current
    val state = app.state
    val library by app.parts.library().state.collectAsState()
    val films by app.parts.films().films.collectAsState()
    val downloads by app.parts.downloads().states.collectAsState()
    val refresh by app.parts.refresh().state.collectAsState()
    val online by app.reach.online.collectAsState()
    val seen = app.commands.seenBlock

    val results = remember(library, state.channel, state.sort, state.query, seen) {
        Library.wallResults(library, state.channel, state.sort, state.query, seen)
    }
    val items = results.items
    val shelves = remember(items, state.grouping) { Library.shelves(items, state.grouping) }
    var pointed by remember { mutableStateOf<String?>(null) }

    Slab(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 14.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Entry(
                    value = state.query,
                    onChange = {
                        state.query = it
                        app.wall.requestScrollToItem(0)
                    },
                    hint = "Search",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Search,
                    action = ImeAction.Search,
                )
                Segments(Grouping.entries.map { it to it.label }, state.grouping, { state.grouping = it })
                // Search ranks hits independently of the browsing sort.
                if (state.query.isBlank()) {
                    SortButton(state.sort) {
                        state.sort = it
                        app.wall.requestScrollToItem(0)
                    }
                } else if (library.ready) {
                    val count = items.size
                    Txt(if (count == 1) "1 match" else "$count matches", style = Type.Label, color = Look.Ash)
                }
            }
            when {
                !online -> Banner("No network. What is kept here still plays.", Icons.Offline, "Show it") { state.channel = Channel.Kept }
                refresh.error != null && !refresh.running ->
                    Banner(Words.of(refresh.error!!).first, Icons.Warn, "Try again") { app.commands.refreshNow() }
                else -> Unit
            }
            if (items.isEmpty()) {
                Empty(library, state.channel, state.query, results.matchesInAll, looking = !library.ready || refresh.running)
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    state = app.wall,
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    for (shelf in shelves) {
                        if (shelf.name != null) {
                            item(key = "name-${shelf.key}", span = { GridItemSpan(maxLineSpan) }) {
                                Txt(shelf.name, Modifier.padding(top = 10.dp, start = 2.dp), style = Type.Heading, maxLines = 1)
                            }
                        }
                        items(shelf.items, key = { "${shelf.key}/${it.id}" }) { item ->
                            Tile(
                                item = item,
                                memory = films[item.id],
                                download = downloads[item.id],
                                heldBack = pointed != null && pointed != item.id,
                                onPoint = { over -> if (over) pointed = item.id else if (pointed == item.id) pointed = null },
                                onPress = { app.commands.press(item, shelf.items) },
                                onHold = { app.commands.hold(item) },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * One picture. Pointing at it is a spotlight: it stays lit and the others fall back a little. Nothing
 * depends on that, because with look-and-pinch the app is never told where you are looking.
 */
@Composable
private fun Tile(
    item: LibraryItem,
    memory: FilmMemory?,
    download: DownloadState?,
    heldBack: Boolean,
    onPoint: (Boolean) -> Unit,
    onPress: () -> Unit,
    onHold: () -> Unit,
) {
    val light by animateFloatAsState(if (heldBack) 0.6f else 1f, tween(if (heldBack) 260 else 120), label = "spotlight")
    val locked = item.access.isLocked
    val caption = Library.caption(item, memory, download)
    Pressable(
        onPress = onPress,
        onHold = onHold,
        holdName = "More about it",
        name = "${item.title}. ${caption.text}",
        shape = null,
        modifier = Modifier.graphicsLayer { alpha = light },
    ) { hand ->
        LaunchedEffect(hand.over) { onPoint(hand.over) }
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Look.Picture)
                    .border(2.dp, if (hand.on) Look.Amber else Color.Transparent, Look.Picture),
            ) {
                Cover(item.id, Modifier.fillMaxSize().graphicsLayer { alpha = if (locked) 0.38f else 1f }.padding(if (hand.on) 2.dp else 0.dp))
                if (locked) Glyph(Icons.Lock, Modifier.align(Alignment.Center), size = 30.dp)
                if (item.isFavourite) Corner(Icons.HeartFull, Modifier.align(Alignment.TopEnd))
                if (item.kind == ItemKind.ALBUM) Corner(Icons.Music, Modifier.align(Alignment.TopStart))
                Progress(memory, Modifier.align(Alignment.BottomStart))
            }
            Spacer(Modifier.height(7.dp))
            Txt(item.title, Modifier.padding(horizontal = 2.dp), style = Type.Label, maxLines = 1)
            CaptionLine(caption, Modifier.padding(horizontal = 2.dp))
        }
    }
}

@Composable
private fun CaptionLine(caption: Caption, modifier: Modifier = Modifier) {
    val icon = when (caption.kind) {
        Caption.Kind.BUSY -> Icons.Keep
        Caption.Kind.KEPT -> Icons.Kept
        Caption.Kind.TROUBLE -> Icons.Warn
        else -> null
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Glyph(icon, size = 15.dp, color = if (caption.kind == Caption.Kind.TROUBLE) Look.Ember else Look.Ash)
            Spacer(Modifier.width(5.dp))
        }
        Txt(caption.text, style = Type.Small, color = Look.Ash, maxLines = 1)
    }
}

/** A small mark on the picture itself, on its own dark disc so it reads on anything. */
@Composable
private fun Corner(icon: ImageVector, modifier: Modifier = Modifier) {
    Box(modifier.padding(7.dp).size(26.dp).background(Look.Ink.copy(alpha = 0.72f), Look.Round), contentAlignment = Alignment.Center) {
        Glyph(icon, size = 15.dp)
    }
}

/** How far into it you are: amber, because that is the one other thing amber means. */
@Composable
internal fun Progress(memory: FilmMemory?, modifier: Modifier = Modifier) {
    if (memory == null || memory.watched || memory.durationMs <= 0 || memory.positionMs < 15_000) return
    val share = (memory.positionMs.toFloat() / memory.durationMs).coerceIn(0.03f, 1f)
    Box(modifier.fillMaxWidth().height(4.dp).background(Look.Ink.copy(alpha = 0.6f))) {
        Box(Modifier.fillMaxWidth(share).height(4.dp).background(Look.Amber))
    }
}

/** Each press moves to the next order and says which it is: four choices do not need a menu. */
@Composable
private fun SortButton(sort: SortBy, onChange: (SortBy) -> Unit) {
    val next = SortBy.entries[(sort.ordinal + 1) % SortBy.entries.size]
    Pressable(onPress = { onChange(next) }, name = "Sorted by ${sort.label}. Press for ${next.label}") { hand ->
        val ink = if (hand.on) Look.Ink else Look.Paper
        Row(
            Modifier.background(if (hand.on) Look.Amber else Look.Raised, Look.Round).height(52.dp).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(Icons.Sort, size = 20.dp, color = ink)
            Spacer(Modifier.width(8.dp))
            Txt(sort.label, style = Type.Label, color = ink, maxLines = 1)
        }
    }
}

@Composable
internal fun Banner(text: String, icon: ImageVector, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp).background(Look.Raised, Look.Picture)
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Note(text, Modifier.weight(1f).padding(vertical = 10.dp), Tone.PLAIN, icon)
        Pressable(onPress = onAction) { hand ->
            Box(
                Modifier.background(if (hand.on) Look.Amber else Color.Transparent, Look.Round).height(48.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Txt(action, style = Type.Label, color = if (hand.on) Look.Ink else Look.Paper, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Empty(library: LibraryState, channel: Channel, query: String, matchesInAll: Int, looking: Boolean) {
    val app = LocalApp.current
    val fill = Modifier.fillMaxSize()
    when {
        looking && library.items.isEmpty() -> Waiting("Loading the library", fill)
        query.isNotBlank() && channel != Channel.All && matchesInAll > 0 -> Quiet(
            Icons.Search, "No matches in this channel", fill,
            if (matchesInAll == 1) "One title matches in All." else "$matchesInAll titles match in All.",
            "Show in All",
        ) {
            app.state.channel = Channel.All
            app.wall.requestScrollToItem(0)
        }
        query.isNotBlank() -> Quiet(Icons.Search, "Nothing called “$query”", fill, "Search looks at names, uploaders, groups and songs.", "Clear") {
            app.state.query = ""
            app.wall.requestScrollToItem(0)
        }
        channel == Channel.Kept -> Quiet(
            Icons.Keep, "Nothing is kept here yet", fill,
            "Hold a picture and choose Keep on headset. It then plays with no network at all.",
        )
        channel == Channel.New -> Quiet(Icons.New, "Nothing new since last time", fill, action = "Look again") { app.commands.refreshNow() }
        channel is Channel.Group -> Quiet(Icons.Group, "This group has nothing up right now", fill, "Uploads are listed for a limited time.")
        else -> Quiet(Icons.Film, "There is nothing here yet", fill, "New uploads appear after a refresh.", "Look again") { app.commands.refreshNow() }
    }
}

/** A round control for the head of a list. */
@Composable
internal fun HeadButton(icon: ImageVector, name: String, on: Boolean, onPress: () -> Unit) {
    IconButton(icon, name, onPress, size = 52.dp, glyph = 24.dp, on = on)
}
