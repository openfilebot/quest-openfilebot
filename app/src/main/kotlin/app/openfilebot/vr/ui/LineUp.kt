package app.openfilebot.vr.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.PlayableEntry
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Pressable
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.clock
import app.openfilebot.vr.viewing.FilmMemory
import kotlinx.coroutines.launch

private const val filmColumns = 4

/** Start at the current film's row, or allow two preceding tracks for context. */
internal fun lineUpAnchor(index: Int, film: Boolean): Int = when {
    index < 0 -> 0
    film -> index - index % filmColumns
    else -> (index - 2).coerceAtLeast(0)
}

/**
 * What this came from, in front of the film while it goes on playing, so another can be picked
 * without leaving the theatre (requirement C-06).
 */
@Composable
fun LineUpPane() {
    val app = LocalApp.current
    val session = app.session
    val current = session.index
    val line = session.line
    val film = session.isFilm
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState(initialFirstVisibleItemIndex = lineUpAnchor(current, true))
    val list = rememberLazyListState(initialFirstVisibleItemIndex = lineUpAnchor(current, false))
    Slab(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(if (session.isFilm) "Line-up" else session.entry?.albumTitle.orEmpty(), Modifier.weight(1f), style = Type.Heading, maxLines = 1)
                if (line.size > 1 && current in line.indices) {
                    WordButton("On now  ${current + 1} / ${line.size}", {
                        scope.launch {
                            val anchor = lineUpAnchor(current, film)
                            if (film) grid.animateScrollToItem(anchor) else list.animateScrollToItem(anchor)
                        }
                    })
                }
                IconButton(Icons.Close, "Close", { app.commands.openLineUp() })
            }
            if (film) Films(line, current, grid) else Songs(line, current, list)
        }
    }
}

@Composable
private fun Films(line: List<PlayableEntry>, current: Int, grid: LazyGridState) {
    val app = LocalApp.current
    val films by app.parts.films().films.collectAsState()
    LazyVerticalGrid(
        GridCells.Fixed(filmColumns),
        Modifier.fillMaxSize(),
        state = grid,
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(line, key = { at, entry -> "$at/${entry.id}" }) { at, entry ->
            Next(entry, films[entry.recordKey], here = at == current) {
                if (at != current) app.session.goTo(at)
                app.commands.closeBar()
            }
        }
    }
}

@Composable
private fun Next(entry: PlayableEntry, memory: FilmMemory?, here: Boolean, onPress: () -> Unit) {
    Pressable(onPress = onPress, name = if (here) "${entry.title}, on now" else entry.title, shape = null) { hand ->
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(Look.Picture)
                    .border(2.dp, if (hand.on) Look.Amber else if (here) Look.Paper else Color.Transparent, Look.Picture),
            ) {
                Cover(entry.recordKey, Modifier.fillMaxSize().padding(if (hand.on || here) 2.dp else 0.dp))
                Progress(memory, Modifier.align(Alignment.BottomStart))
            }
            Spacer(Modifier.height(6.dp))
            Txt(entry.title, Modifier.padding(horizontal = 2.dp), style = Type.Label, maxLines = 1)
            Txt(
                if (here) "On now" else entry.durationMs?.let(::clock).orEmpty(),
                Modifier.padding(horizontal = 2.dp), style = Type.Small, color = Look.Ash, maxLines = 1,
            )
        }
    }
}

@Composable
private fun Songs(line: List<PlayableEntry>, current: Int, list: LazyListState) {
    val app = LocalApp.current
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
        itemsIndexed(line, key = { at, entry -> "$at/${entry.id}" }) { at, entry ->
            Line(
                text = entry.title,
                chosen = at == current,
                onPress = { app.session.goTo(at) },
                start = { hand -> Txt("${at + 1}", Modifier.width(30.dp), style = Type.Digits, color = if (hand.on) Look.Ink else Look.Ash) },
                end = { hand -> Txt(entry.durationMs?.let(::clock).orEmpty(), style = Type.Digits, color = if (hand.on) Look.Ink else Look.Ash) },
            )
        }
    }
}
