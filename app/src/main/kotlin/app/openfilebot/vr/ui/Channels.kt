package app.openfilebot.vr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.DataDao
import app.ipfsmedia.core.library.ItemKind
import app.ipfsmedia.core.library.Membership
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.model.Channel
import app.openfilebot.vr.model.Library

/**
 * The left wing: what kind of thing to look at, then whose. A group you are not in is listed too,
 * after your own, because a film you cannot open yet is still a reason to know it exists.
 */
@Composable
fun ChannelsPane() {
    val app = LocalApp.current
    val library by app.parts.library().state.collectAsState()
    val seen = app.commands.seenBlock
    val now = app.state.channel

    Slab(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = 12.dp),
            state = app.channels,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            item { Box(Modifier.height(14.dp)) }
            item { Entry("All", Channel.All, Icons.Grid, now) }
            item { Entry("New", Channel.New, Icons.New, now, library.items.count { Library.isNew(it, seen) }) }
            item { Entry("Kept here", Channel.Kept, Icons.Kept, now, library.items.count(Library::isKept)) }
            if (library.items.any { it.kind == ItemKind.ALBUM }) {
                item { Entry("Music", Channel.Music, Icons.Music, now) }
            }
            val (inside, outside) = library.daos.filter { !it.isPublicGroup && it.itemCount > 0 }
                .partition { it.membership != Membership.NOT_MEMBER }
            if (inside.isNotEmpty()) {
                item { Heading("Your groups") }
                items(inside, key = { it.key }) { Group(it, now, open = true) }
            }
            if (outside.isNotEmpty()) {
                item { Heading("Other groups") }
                items(outside, key = { it.key }) { Group(it, now, open = false) }
            }
            item { Box(Modifier.height(14.dp)) }
        }
    }
}

@Composable
private fun Entry(name: String, channel: Channel, icon: androidx.compose.ui.graphics.vector.ImageVector, now: Channel, count: Int = 0) {
    val app = LocalApp.current
    Line(
        text = name,
        icon = icon,
        chosen = now == channel,
        onPress = { app.state.channel = channel },
        end = { hand -> if (count > 0) Txt(count.toString(), style = Type.Digits, color = if (hand.on) Look.Ink else Look.Ash) },
    )
}

@Composable
private fun Group(group: DataDao, now: Channel, open: Boolean) {
    val app = LocalApp.current
    val channel = Channel.Group(group.key)
    Line(
        text = group.name,
        detail = when {
            !open -> "Members only"
            group.membership == Membership.UNKNOWN -> "Not checked yet"
            else -> null
        },
        chosen = now == channel,
        onPress = { app.state.channel = channel },
        onHold = { app.commands.openTokens(group.key) },
        holdName = "What it takes to join",
        end = { hand ->
            val ink = if (hand.on) Look.Ink else Look.Ash
            if (open) Txt(group.itemCount.toString(), style = Type.Digits, color = ink) else Glyph(Icons.Lock, size = 18.dp, color = ink)
        },
    )
}

@Composable
internal fun Heading(text: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Look.Edge))
        Box(Modifier.height(12.dp))
        Txt(text, style = Type.Small, color = Look.Ash, maxLines = 1)
    }
}
