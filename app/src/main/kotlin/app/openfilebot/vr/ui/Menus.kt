package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.openfilebot.vr.look.IconButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Segments
import app.openfilebot.vr.look.Slab
import app.openfilebot.vr.look.Slide
import app.openfilebot.vr.look.Stepper
import app.openfilebot.vr.look.SwitchLine
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.BarMenu
import app.openfilebot.vr.model.Sight
import app.openfilebot.vr.model.clock
import app.openfilebot.vr.scene.SdkByName
import app.openfilebot.vr.viewing.AspectChoice
import app.openfilebot.vr.viewing.FilmFormat
import app.openfilebot.vr.viewing.Fisheye
import app.openfilebot.vr.viewing.FormatSource
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.Seat
import app.openfilebot.vr.viewing.Stereo
import app.openfilebot.vr.viewing.Theatre
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.watch.Loop
import kotlin.math.abs

/**
 * What pops up beside the bar. Each one changes the film while it goes on playing and stays open, so
 * you judge a choice by looking at the picture and not at the menu (requirement C-09).
 */
@Composable
fun MenuPane() {
    val app = LocalApp.current
    var last by remember { mutableStateOf<BarMenu?>(null) }
    val menu = app.state.menu ?: last
    SideEffect { last = menu }
    if (menu == null) return
    Slab(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Txt(titleOf(menu), Modifier.weight(1f), style = Type.Heading, maxLines = 1)
                IconButton(Icons.Close, "Close", { app.state.menu = null })
            }
            // Each menu starts at its own top.
            key(menu) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 16.dp)) {
                    val prefs by app.parts.prefs().state.collectAsState()
                    when (menu) {
                        BarMenu.SOUND -> SoundMenu(prefs)
                        BarMenu.CAPTIONS -> CaptionsMenu(prefs)
                        BarMenu.PICTURE -> PictureMenu(prefs)
                        BarMenu.FORMAT -> FormatMenu()
                        BarMenu.SCENE -> SceneMenu(prefs)
                    }
                }
            }
        }
    }
}

private fun titleOf(menu: BarMenu) = when (menu) {
    BarMenu.SOUND -> "Sound"
    BarMenu.CAPTIONS -> "Captions"
    BarMenu.PICTURE -> "Picture"
    BarMenu.FORMAT -> "Flat or all around"
    BarMenu.SCENE -> "Scene"
}

@Composable
private fun SoundMenu(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val session = app.session
    Slide(
        "Volume", prefs.volume / ViewingPrefs.MAX_VOLUME.toFloat(),
        { app.commands.setVolume((it * ViewingPrefs.MAX_VOLUME).toInt()) }, shown = "${prefs.volume}%",
    )
    if (prefs.volume > 100) Note("Past 100% the film is made louder than it was mixed.", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    SwitchLine("Comes from the screen", prefs.soundFromScreen, { on -> app.commands.change { it.copy(soundFromScreen = on) } }, detail = "From the next film on")
    if (session.audio.size > 1 || session.audio.any { !it.playable }) {
        Heading("Tracks")
        for (track in session.audio) {
            Line(
                track.label, { session.chooseAudio(track) },
                detail = if (track.playable) track.detail else "This headset cannot play it",
                chosen = track.selected, enabled = track.playable,
            )
        }
    } else {
        session.audio.firstOrNull()?.detail?.let { Txt(it, Modifier.padding(14.dp), style = Type.Small, color = Look.Ash) }
    }
}

@Composable
private fun CaptionsMenu(prefs: ViewingPrefs) {
    val session = LocalApp.current.session
    val tracks = session.captionTracks
    if (tracks.isEmpty()) {
        Note("This film has no captions in it.", Modifier.padding(14.dp))
        return
    }
    Line("Off", { session.chooseCaptions(null) }, chosen = tracks.none { it.selected })
    for (track in tracks) {
        Line(
            track.label, { session.chooseCaptions(track) }, chosen = track.selected, enabled = track.playable,
            detail = "This headset cannot show it".takeUnless { track.playable },
        )
    }
    Heading("How they look")
    CaptionLook(prefs)
}

@Composable
private fun PictureMenu(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val session = app.session
    val commands = app.commands
    val films by app.parts.films().films.collectAsState()
    val sight = Sight.of(session.entry?.let { films[it.recordKey] }, prefs)
    val flat = session.format.isFlat
    if (flat) {
        val largest = Sight.largest(sight.theatre, sight.seat)
        val size = sight.sizePercent.coerceAtMost(largest)
        Stepper("Size", "$size%", { commands.resize(-1, say = false) }, { commands.resize(1, say = false) }, canLess = size > 40, canMore = size < largest)
        val shapes = AspectChoice.entries
        Stepper(
            "Shape", sight.aspect.label,
            { commands.chooseShape(shapes[(sight.aspect.ordinal - 1).coerceAtLeast(0)]) },
            { commands.chooseShape(shapes[(sight.aspect.ordinal + 1).coerceAtMost(shapes.lastIndex)]) },
            canLess = sight.aspect.ordinal > 0, canMore = sight.aspect.ordinal < shapes.lastIndex,
        )
        SwitchLine("Curved", sight.curved, { commands.chooseCurve(it) }, detail = "Bent around you, so the edges are as near as the middle")
        SwitchLine("Trim the screen to the film", prefs.masked, { on -> commands.change { it.copy(masked = on) } })
    } else if (session.format.projection != Projection.SPHERE_360) {
        Stepper("Nearness", "${sight.zoomPercent}%", { commands.resize(-1, say = false) }, { commands.resize(1, say = false) }, canLess = sight.zoomPercent > 70, canMore = sight.zoomPercent < 160)
    }
    if (session.format.projection == Projection.FISHEYE) {
        // Its dome can only be darkened (FilmScreen.fade). What would do nothing is not offered.
        Tenths("Brightness", prefs.brightness.coerceAtMost(100), 50, 100) { v -> commands.change { it.copy(brightness = v) } }
    } else {
        Tenths("Brightness", prefs.brightness, 50, 150) { v -> commands.change { it.copy(brightness = v) } }
        Tenths("Contrast", prefs.contrast, 50, 150) { v -> commands.change { it.copy(contrast = v) } }
    }
    WordButton("Back to how it was", { commands.resetPicture() }, Modifier.padding(horizontal = 14.dp, vertical = 6.dp), icon = Icons.Restart)

    Heading("Playing")
    val at = SPEEDS.indexOfFirst { abs(it - session.speed) < 0.01f }.coerceAtLeast(0)
    Stepper(
        "Speed", "${SPEEDS[at].toString().removeSuffix(".0")}×",
        { session.changeSpeed(SPEEDS[(at - 1).coerceAtLeast(0)]) }, { session.changeSpeed(SPEEDS[(at + 1).coerceAtMost(SPEEDS.lastIndex)]) },
        canLess = at > 0, canMore = at < SPEEDS.lastIndex,
    )
    LoopChoice(session.loop) { session.changeLoop(it) }
    val from = session.repeatFrom
    val to = session.repeatTo
    Line(
        when {
            from == null -> "Repeat a stretch from here"
            to == null -> "…to here"
            else -> "Stop repeating"
        },
        { session.markRepeat() },
        detail = when {
            from == null -> null
            to == null -> "From ${clock(from)}"
            else -> "${clock(from)} to ${clock(to)}"
        },
        icon = Icons.Between,
    )
}

@Composable
private fun LoopChoice(loop: Loop, onChoose: (Loop) -> Unit) {
    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Txt("Again and again", style = Type.Strong)
        Segments(Loop.entries.map { it to it.label }, loop, onChoose, Modifier.fillMaxWidth(), stretch = true)
    }
}

/** How the picture is laid out in the file. A wrong answer here is the one thing that ruins a film. */
@Composable
private fun FormatMenu() {
    val app = LocalApp.current
    val session = app.session
    val format = session.format
    val chosen = session.memory?.format != null
    fun set(next: FilmFormat, eye: Boolean = session.oneEye) = session.chooseFormat(next, eye)

    Group("Shape") {
        Segments(Projection.entries.map { it to it.label }, format.projection, { set(format.copy(projection = it)) }, Modifier.fillMaxWidth(), stretch = true)
    }
    if (format.projection == Projection.FISHEYE) {
        Group("Lens") {
            Segments(Fisheye.LENSES.map { it to "${it}°" }, format.lensDegrees, { set(format.copy(lensDegrees = it)) }, Modifier.fillMaxWidth(), stretch = true)
            Txt("The right one is where straight edges look straight", Modifier.padding(top = 8.dp), style = Type.Small, color = Look.Ash)
        }
    }
    Group("Eyes") {
        Segments(
            listOf(Stereo.MONO to "Same", Stereo.SIDE_BY_SIDE to "Side by side", Stereo.TOP_BOTTOM to "Stacked"),
            format.stereo, { set(format.copy(stereo = it)) }, Modifier.fillMaxWidth(), stretch = true,
        )
    }
    val halves = if (format.stereo == Stereo.TOP_BOTTOM) SdkByName.upperHalfOnly else SdkByName.leftHalfOnly
    // A fisheye film's dome picks its half by itself. The other shapes need the SDK to.
    if (format.is3d && (halves != null || format.projection == Projection.FISHEYE)) {
        SwitchLine("Watch it without depth", session.oneEye, { set(format, it) }, detail = "One eye’s picture for both")
    }
    Line(
        "Decide for me", { session.chooseFormat(null) },
        detail = when {
            !chosen && session.guess.source == FormatSource.CONTAINER -> "The file says what it is"
            !chosen && session.guess.source == FormatSource.NAME -> "Worked out from its name"
            !chosen && session.guess.source == FormatSource.SHAPE -> "Guessed from its shape"
            !chosen -> "Nothing says otherwise, so it is flat"
            else -> "You chose this one. Press to go back"
        },
        icon = Icons.New, chosen = !chosen,
    )
    session.picture?.let {
        Txt(
            "${it.width} × ${it.height}" + if (it.fps > 0f) ", ${"%.3f".format(it.fps).trimEnd('0').trimEnd('.')} fps" else "",
            Modifier.padding(14.dp), style = Type.Small, color = Look.Ash,
        )
    }
}

@Composable
private fun Group(name: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)) {
        Txt(name, style = Type.Strong)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun SceneMenu(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val commands = app.commands
    val films by app.parts.films().films.collectAsState()
    val sight = Sight.of(app.session.entry?.takeIf { app.session.isFilm }?.let { films[it.recordKey] }, prefs)
    val theatres by app.theatres.offered.collectAsState()
    // A wallet may have gained one since the list was last read.
    LaunchedEffect(Unit) { app.theatres.refresh() }
    val inside = sight.theatre != Theatre.VOID
    val showing = Theatre.choose(sight.theatre, theatres).id
    for (theatre in theatres) {
        val chosen = inside && theatre.id == showing
        Line(
            theatre.name, { commands.chooseTheatre(theatre.id) },
            detail = app.theatres.notes[theatre.id] ?: theatre.network?.let { "From your wallet, on $it" } ?: "Comes with the app",
            icon = Icons.Scene, chosen = chosen,
        )
    }
    if (app.theatres.unsearched.isNotEmpty()) {
        Note("Could not search ${app.theatres.unsearched.joinToString()}.", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    }
    Line("Void", { commands.chooseTheatre(Theatre.VOID) }, detail = "Nothing, or your own room", icon = Icons.Eye, chosen = !inside)
    if (inside) {
        Group("Your seat") {
            Segments(Seat.entries.map { it to it.label }, sight.seat, { commands.chooseSeat(it) }, Modifier.fillMaxWidth(), stretch = true)
        }
        Stepper(
            "Seat height", if (prefs.seatHeight == 0) "Usual" else "${if (prefs.seatHeight > 0) "+" else "−"}${abs(prefs.seatHeight) * 15} cm",
            { commands.change { it.copy(seatHeight = (it.seatHeight - 1).coerceAtLeast(-3)) } },
            { commands.change { it.copy(seatHeight = (it.seatHeight + 1).coerceAtMost(4)) } },
            canLess = prefs.seatHeight > -3, canMore = prefs.seatHeight < 4,
        )
        Slide("Light from the film", prefs.screenLight / 100f, { v -> commands.change { it.copy(screenLight = (v * 100).toInt()) } }, shown = "${prefs.screenLight}%")
        Slide("House lights", prefs.houseLight / 100f, { v -> commands.change { it.copy(houseLight = (v * 100).toInt()) } }, shown = "${prefs.houseLight}%")
    } else {
        Group("How big") {
            Segments(Seat.entries.map { it to "${it.screenDegrees.toInt()}°" }, sight.seat, { commands.chooseSeat(it) }, Modifier.fillMaxWidth(), stretch = true)
        }
        SwitchLine("See my room", prefs.roomVisible, { on -> commands.change { it.copy(roomVisible = on) } })
        Slide("Dim my room", prefs.roomDim / 100f, { v -> commands.change { it.copy(roomDim = (v * 100).toInt()) } }, shown = "${prefs.roomDim}%", enabled = prefs.roomVisible && app.state.roomTracked)
        if (!app.state.roomTracked) {
            Note("Headset tracking is off, so Void stays dark.", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        }
    }
}

private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
