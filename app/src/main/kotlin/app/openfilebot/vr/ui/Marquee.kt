package app.openfilebot.vr.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.PlayableEntry
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Ring
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Weight
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.viewing.FilmFormat
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.Stereo
import app.openfilebot.vr.watch.Phase
import kotlinx.coroutines.delay

/**
 * Where the picture will be, or was: what the film itself has to say. It has no surface of its own
 * unless there is something to press, so opening a film is a ring in the dark and not a window.
 */
@Composable
fun MarqueePane() {
    val app = LocalApp.current
    val session = app.session
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val phase = session.phase) {
            Phase.Idle -> Unit
            is Phase.Opening -> Opening(phase.doing)
            Phase.NeedsPhone -> Plate(
                "One tap on your phone opens this", "It proves that you hold the token. It costs nothing, and it is asked once.",
            ) {
                WordButton("Ask my phone", { app.commands.unlockWithPhone() }, weight = Weight.MAIN, icon = Icons.Phone)
                WordButton("Back", { app.commands.leave() })
            }
            is Phase.TooBig -> Plate(
                "This is more than the headset can show smoothly", "It is ${phase.film}. The most it can do for this kind is ${phase.limit}. It may stutter, or not play at all.",
            ) {
                WordButton("Play it anyway", { session.playAnyway() })
                WordButton("Back", { app.commands.leave() }, weight = Weight.MAIN)
            }
            is Phase.Failed -> Failed(phase)
            is Phase.Ended -> Ended(phase)
            Phase.Watching -> when {
                !session.isFilm -> Hearing(session.entry)
                session.waiting -> Ring(size = 56.dp, color = Look.Paper)
                session.unsure -> DoesThisLookWrong()
                else -> Unit
            }
        }
    }
}

/** The ring comes after a moment, and the words after another: most films open before either. */
@Composable
private fun Opening(doing: String?) {
    var ring by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(Tuning.RING_AFTER)
        ring = true
    }
    if (!ring) return
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Ring(size = 56.dp, color = Look.Paper)
        Spacer(Modifier.height(22.dp))
        // The line keeps its height, so the ring does not jump when words arrive.
        Txt(doing.orEmpty(), style = Type.Strong, color = Look.Ash, maxLines = 1)
    }
}

@Composable
private fun Plate(title: String, text: String?, buttons: @Composable () -> Unit) {
    Column(
        Modifier.widthIn(max = 640.dp).background(Look.Ink, Look.Surface).border(1.dp, Look.Edge, Look.Surface).padding(horizontal = 36.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Txt(title, style = Type.Title, align = TextAlign.Center)
        if (text != null) {
            Spacer(Modifier.height(8.dp))
            Txt(text, color = Look.Ash, align = TextAlign.Center)
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
    }
}

@Composable
private fun Failed(phase: Phase.Failed) {
    val app = LocalApp.current
    Plate(phase.what, if (phase.waitingForNetwork) "Your place is kept. It carries on by itself when the network is back." else phase.todo) {
        if (phase.canRetry) WordButton("Try again", { app.session.retry() }, weight = Weight.MAIN, icon = Icons.Refresh)
        WordButton("Back", { app.commands.leave() })
    }
}

@Composable
private fun Ended(phase: Phase.Ended) {
    val app = LocalApp.current
    val session = app.session
    val next = phase.next
    if (next == null) {
        Plate("The end", null) {
            WordButton("Watch again", { session.again() }, weight = Weight.MAIN, icon = Icons.Restart)
            WordButton("Back", { app.commands.leave() })
        }
        return
    }
    Row(
        Modifier.background(Look.Ink, Look.Surface).border(1.dp, Look.Edge, Look.Surface).padding(28.dp),
        horizontalArrangement = Arrangement.spacedBy(28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(230.dp).aspectRatio(16f / 9f).clip(Look.Picture)) { Cover(next.recordKey, Modifier.fillMaxSize()) }
        Column(Modifier.widthIn(max = 380.dp)) {
            Txt(phase.secondsLeft?.let { "Next, in $it" } ?: "Next", style = Type.Label, color = Look.Ash)
            Spacer(Modifier.height(2.dp))
            Txt(next.title, style = Type.Heading, maxLines = 2)
            Spacer(Modifier.height(18.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WordButton("Play now", { session.next() }, weight = Weight.MAIN)
                if (phase.secondsLeft != null) WordButton("Stay", { session.stay() }) else WordButton("Watch again", { session.again() })
            }
        }
    }
}

/** Music in a cinema: what it is, large, where the picture would be. */
@Composable
private fun Hearing(entry: PlayableEntry?) {
    if (entry == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(30.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(230.dp).aspectRatio(1f).clip(Look.Block)) { Cover(entry.recordKey, Modifier.fillMaxSize()) }
        Column(Modifier.widthIn(max = 400.dp)) {
            Txt(entry.title, style = Type.Title, maxLines = 3)
            Spacer(Modifier.height(8.dp))
            if (entry.albumTitle != entry.title) Txt(entry.albumTitle, style = Type.Strong, color = Look.Ash, maxLines = 2)
            Txt(entry.uploaderName, color = Look.Ash, maxLines = 1)
        }
    }
}

/**
 * The film is on and could be the wrong shape. The question sits low, over the picture, with the two
 * likely answers one press away.
 */
@Composable
private fun DoesThisLookWrong() {
    val session = LocalApp.current.session
    val flat = session.format.isFlat
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.background(Look.Ink.copy(alpha = 0.92f), Look.Surface).padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Glyph(Icons.Glasses, color = Look.Ash)
            Txt("Does this look wrong?", style = Type.Strong)
            if (flat) {
                WordButton("Try 180°", { session.chooseFormat(FilmFormat(Projection.DOME_180, Stereo.SIDE_BY_SIDE)) })
                WordButton("Try 360°", { session.chooseFormat(FilmFormat(Projection.SPHERE_360, Stereo.MONO)) })
            } else {
                // Two round pictures in the same frame are either redrawn for 180° or still as the lens drew them.
                if (session.format.projection == Projection.DOME_180) {
                    WordButton("Try fisheye", { session.chooseFormat(session.format.copy(projection = Projection.FISHEYE)) })
                }
                WordButton("Try flat", { session.chooseFormat(FilmFormat.FLAT_2D) })
            }
            WordButton("It’s right", { session.keepGuess() })
        }
    }
}
