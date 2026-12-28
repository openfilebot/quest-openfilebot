package app.openfilebot.vr.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Ring
import app.openfilebot.vr.look.RoundButton
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.SettingsTab
import kotlinx.coroutines.delay
import java.util.Date

/** Under the wall: the time, the room, and the few things that are about the app and not about films. */
@Composable
fun DockPane() {
    val app = LocalApp.current
    val prefs by app.parts.prefs().state.collectAsState()
    val refresh by app.parts.refresh().state.collectAsState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        val word = app.state.word
        if (word != null) Word(word) else Row(
            Modifier.fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.background(Look.Ink, Look.Round).size(width = 146.dp, height = 60.dp), contentAlignment = Alignment.Center) { StatusLine() }
            NowPlaying()
            val seeingRoom = prefs.roomVisible && app.state.roomTracked
            RoundButton(
                icon = if (seeingRoom) Icons.Eye else Icons.EyeOff,
                name = if (seeingRoom) "Hide my room" else "Show my room",
                onPress = {
                    if (!app.state.roomTracked) {
                        if (!prefs.roomVisible) app.commands.change { it.copy(roomVisible = true) }
                        app.commands.say("Headset tracking is off, so your room stays hidden in the dark.")
                    } else {
                        app.commands.change { it.copy(roomVisible = !it.roomVisible) }
                    }
                },
                rest = Look.Ink,
            )
            if (refresh.running) {
                Box(Modifier.size(60.dp).background(Look.Ink, Look.Round).semantics { contentDescription = "Refreshing" }, contentAlignment = Alignment.Center) {
                    Ring(size = 26.dp)
                }
            } else {
                RoundButton(Icons.Refresh, "Refresh", { app.commands.refreshNow() }, rest = Look.Ink)
            }
            RoundButton(Icons.Person, "Me", { app.state.openCard(CardPage.Me) }, rest = Look.Ink)
            RoundButton(Icons.Sliders, "Settings", { app.state.openCard(CardPage.Settings(SettingsTab.GENERAL)) }, rest = Look.Ink)
        }
    }
}

/** Something happened that you did not see happen. One sentence, then the dock comes back. */
@Composable
private fun Word(text: String) {
    Box(Modifier.background(Look.Ink, Look.Round).padding(horizontal = 24.dp, vertical = 16.dp)) {
        Txt(text, style = Type.Label, maxLines = 2)
    }
}

/** Music you left playing: what it is, a pause, and the way back to it. */
@Composable
private fun NowPlaying() {
    val app = LocalApp.current
    val session = app.session
    val entry = session.entry
    if (!session.open || session.isFilm || entry == null) return
    Row(
        Modifier.background(Look.Ink, Look.Round).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(if (session.wanted) Icons.Pause else Icons.Play, if (session.wanted) "Pause" else "Play", { session.togglePlay() })
        Txt(entry.title, Modifier.widthIn(max = 150.dp).padding(horizontal = 4.dp), style = Type.Label, maxLines = 1)
        IconButton(Icons.Up, "Back to the music", { app.commands.backToMusic() })
    }
}

/** Battery and time, as small as the scale goes: there when you look for them. */
@Composable
internal fun StatusLine(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var time by remember { mutableStateOf("") }
    var charge by remember { mutableStateOf<Pair<Int, Boolean>?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            time = DateFormat.getTimeFormat(context).format(Date())
            delay(60_000 - System.currentTimeMillis() % 60_000)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiving: Context?, intent: Intent?) {
                charge = intent?.let(::chargeOf)
            }
        }
        // A sticky broadcast: registering answers at once with how things are.
        val now = runCatching {
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        }.getOrNull()
        charge = now?.let(::chargeOf)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        charge?.let { (percent, charging) -> Battery(percent, charging) }
        Txt(time, style = Type.Digits, maxLines = 1)
    }
}

private fun chargeOf(intent: Intent): Pair<Int, Boolean>? {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    if (level < 0 || scale <= 0) return null
    return level * 100 / scale to (intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
}

@Composable
private fun Battery(percent: Int, charging: Boolean) {
    val low = percent <= 15 && !charging
    Row(
        Modifier.semantics { contentDescription = "Battery $percent percent" + if (charging) ", charging" else "" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Canvas(Modifier.size(26.dp, 13.dp)) {
            val line = 1.6.dp.toPx()
            val tip = 2.6.dp.toPx()
            val body = Size(size.width - tip - line, size.height - line)
            val ink = if (low) Look.Ember else Look.Paper
            drawRoundRect(ink, Offset(line / 2, line / 2), body, CornerRadius(3.dp.toPx()), style = Stroke(line))
            drawRoundRect(ink, Offset(size.width - tip + 0.5f, size.height * 0.3f), Size(tip * 0.7f, size.height * 0.4f), CornerRadius(tip))
            val inside = line * 1.9f
            val room = body.width - 2 * (inside - line / 2)
            drawRoundRect(ink, Offset(inside, inside), Size((room * percent / 100f).coerceAtLeast(1f), size.height - 2 * inside), CornerRadius(1.5.dp.toPx()))
        }
        // The number says it too: how full a drawing is cannot be read at a glance from two metres.
        Txt(if (charging) "$percent+" else "$percent", style = Type.Digits, color = if (low) Look.Ember else Look.Ash, maxLines = 1)
    }
}
