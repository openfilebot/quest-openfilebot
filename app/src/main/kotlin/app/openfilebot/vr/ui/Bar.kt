package app.openfilebot.vr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.PlayableEntry
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.LightLine
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.RoundButton
import app.openfilebot.vr.look.Tag
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Weight
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.BarMenu
import app.openfilebot.vr.model.clock
import app.openfilebot.vr.watch.Phase

/** Everything while watching, below the picture: five round buttons, and the bar (requirement C-01). */
@Composable
fun BarPane() {
    val app = LocalApp.current
    val session = app.session
    val commands = app.commands
    val state = app.state
    val entry = session.entry
    // A room can only be changed when there is one: inside a sphere there is not.
    val hasScenes = !session.isFilm || session.format.isFlat

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
        Row(horizontalArrangement = Arrangement.spacedBy(26.dp)) {
            RoundButton(Icons.Leave, "Leave", { commands.leave() }, rest = Look.Ink)
            RoundButton(Icons.LineUp, "Line-up", { commands.openLineUp() }, rest = Look.Ink, on = state.lineUpOpen, enabled = session.line.size > 1)
            RoundButton(Icons.Recentre, "Re-centre", { commands.recentre(onBar = true) }, rest = Look.Ink)
            FavouriteButton(entry)
            if (hasScenes) RoundButton(Icons.Scene, "Scene", { commands.openMenu(BarMenu.SCENE) }, rest = Look.Ink, on = state.menu == BarMenu.SCENE)
        }
        Spacer(Modifier.height(8.dp))
        val idle = remember { MutableInteractionSource() }
        Column(
            Modifier.fillMaxWidth().background(Look.Ink, Look.Surface).border(1.dp, Look.Edge, Look.Surface)
                // Between the buttons is still the bar: a press there must not fall through to the film.
                .clickable(interactionSource = idle, indication = null, onClick = {})
                .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                Txt(entry?.title.orEmpty(), Modifier.weight(1f, fill = false), style = Type.Label, maxLines = 1, align = TextAlign.Center)
                session.format.badge?.takeIf { session.isFilm }?.let { Tag(it, Modifier.padding(start = 12.dp)) }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val prefs by app.parts.prefs().state.collectAsState()
                    IconButton(
                        when {
                            prefs.volume == 0 -> Icons.VolumeOff
                            prefs.volume < 50 -> Icons.VolumeLow
                            else -> Icons.Volume
                        },
                        "Sound", { commands.openMenu(BarMenu.SOUND) }, on = state.menu == BarMenu.SOUND,
                    )
                    if (session.isFilm) IconButton(Icons.Captions, "Captions", { commands.openMenu(BarMenu.CAPTIONS) }, on = state.menu == BarMenu.CAPTIONS)
                    if (session.resumed) WordButton("Start over", { session.startOver() })
                }
                Transport()
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    if (session.isFilm) {
                        IconButton(Icons.Sliders, "Picture", { commands.openMenu(BarMenu.PICTURE) }, on = state.menu == BarMenu.PICTURE)
                        IconButton(Icons.Glasses, "Flat, 3D, 180°, 360°, fisheye", { commands.openMenu(BarMenu.FORMAT) }, on = state.menu == BarMenu.FORMAT)
                    }
                }
            }
            TimeLine()
        }
        Spacer(Modifier.height(6.dp))
        StatusLine()
    }
}

@Composable
private fun FavouriteButton(entry: PlayableEntry?) {
    val app = LocalApp.current
    val favourites by app.parts.userData().favourites.collectAsState(initial = emptyList())
    val liked = entry != null && favourites.any { it.entry.recordKey == entry.recordKey && it.entry.chapterIndex == entry.chapterIndex }
    RoundButton(
        if (liked) Icons.HeartFull else Icons.Heart, if (liked) "Not a favourite" else "Favourite",
        { entry?.let { app.commands.toggleFavourite(it, !liked) } },
        rest = Look.Ink, enabled = entry != null,
    )
}

/** Previous and next in a list; skips for a film on its own (requirement C-10). */
@Composable
private fun Transport() {
    val app = LocalApp.current
    val session = app.session
    val commands = app.commands
    val inList = session.line.size > 1
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (inList) {
            IconButton(Icons.Previous, "Previous", { commands.previous() }, size = 54.dp, glyph = 28.dp)
        } else {
            IconButton(Icons.Rewind, "Back", { commands.skip(-1, say = false) }, size = 54.dp, glyph = 28.dp)
        }
        RoundButton(
            if (session.wanted && session.phase !is Phase.Ended) Icons.Pause else Icons.Play,
            if (session.wanted && session.phase !is Phase.Ended) "Pause" else "Play",
            { commands.playPause() }, named = false, rest = Look.RaisedMore,
        )
        if (inList) {
            IconButton(Icons.Next, "Next", { commands.next() }, size = 54.dp, glyph = 28.dp, enabled = !session.isFilm || session.nextUp != null)
        } else {
            IconButton(Icons.Forward, "Forward", { commands.skip(1, say = false) }, size = 54.dp, glyph = 28.dp)
        }
    }
}

@Composable
private fun TimeLine() {
    val session = LocalApp.current.session
    val total = session.durationMs
    val position = if (total > 0) session.positionMs.toFloat() / total else 0f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Txt(clock(session.positionMs), Modifier.padding(bottom = 13.dp), style = Type.Digits, maxLines = 1)
        LightLine(
            position = position,
            ready = session.ready,
            label = { clock((total * it).toLong()) },
            onScrub = { session.scrub(it) },
            onLand = { session.land(it) },
            modifier = Modifier.weight(1f),
            notches = marks(session.repeatFrom, session.repeatTo, total),
            enabled = total > 0,
        )
        Txt(if (total > 0) clock(total) else "", Modifier.width(76.dp).padding(bottom = 13.dp), style = Type.Digits, color = Look.Ash, maxLines = 1)
    }
}

/** Where a repeated stretch begins and ends. */
private fun marks(from: Long?, to: Long?, total: Long): List<Float> =
    if (total <= 0) emptyList() else listOfNotNull(from, to).map { it.toFloat() / total }
