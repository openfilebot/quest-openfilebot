package app.openfilebot.vr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Meter
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.model.Readout

/** The answer to something done in the dark: "+15 s", "72%". There for a second, then gone. */
@Composable
fun ReadoutPane() {
    val app = LocalApp.current
    var last by remember { mutableStateOf<Readout?>(null) }
    val away = Readout(
        text = "The film is behind you",
        detail = if (app.state.hands) "Pinch twice, then press Re-centre" else "Hold B or Y to bring it here",
        icon = Icons.Recentre,
    )
    // Something just done is the better answer; that you have turned away can wait a second.
    val shown = app.state.readout ?: away.takeIf { app.state.lookingAway } ?: last
    SideEffect { last = shown }
    if (shown == null) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier.background(Look.Ink.copy(alpha = 0.86f), Look.Round).padding(horizontal = 28.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            shown.icon?.let { Glyph(it, size = 30.dp) }
            if (shown.text.isNotEmpty()) {
                Column {
                    Txt(shown.text, style = if (shown.text.length <= 8) Type.BigDigits else Type.Strong, maxLines = 2)
                    shown.detail?.let { Txt(it, style = Type.Label, color = Look.Ash, maxLines = 1) }
                    shown.level?.let {
                        Spacer(Modifier.height(8.dp))
                        Meter(it, Modifier.width(190.dp).height(6.dp))
                    }
                }
            }
        }
    }
}
