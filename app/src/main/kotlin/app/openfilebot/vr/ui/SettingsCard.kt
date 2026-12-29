package app.openfilebot.vr.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.ipfsmedia.core.library.formatAge
import app.ipfsmedia.core.library.formatBytes
import app.ipfsmedia.core.player.StorageUse
import app.openfilebot.vr.BuildConfig
import app.openfilebot.vr.CrashNote
import app.openfilebot.vr.look.Glyph
import app.openfilebot.vr.look.HoldButton
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.look.Line
import app.openfilebot.vr.look.Look
import app.openfilebot.vr.look.Meter
import app.openfilebot.vr.look.Note
import app.openfilebot.vr.look.Segments
import app.openfilebot.vr.look.Slide
import app.openfilebot.vr.look.Stepper
import app.openfilebot.vr.look.SwitchLine
import app.openfilebot.vr.look.Tone
import app.openfilebot.vr.look.Txt
import app.openfilebot.vr.look.Type
import app.openfilebot.vr.look.Weight
import app.openfilebot.vr.look.WordButton
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.SettingsTab
import app.openfilebot.vr.viewing.BarStays
import app.openfilebot.vr.viewing.CaptionSize
import app.openfilebot.vr.viewing.ViewingPrefs
import haven.mobile.core.domain.HavenChain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Every line here changes something you can see or hear. What the headset cannot do says so. */
@Composable
internal fun SettingsPage(tab: SettingsTab) {
    val app = LocalApp.current
    val prefs by app.parts.prefs().state.collectAsState()
    CardFrame("Settings") {
        Segments(SettingsTab.entries.map { it to it.label }, tab, { app.state.turnCard(CardPage.Settings(it)) }, Modifier.fillMaxWidth(), stretch = true)
        Spacer(Modifier.height(12.dp))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            when (tab) {
                SettingsTab.GENERAL -> General(prefs)
                SettingsTab.PLAYBACK -> Playback(prefs)
                SettingsTab.DISPLAY -> Display(prefs)
                SettingsTab.CONTROL -> Control(prefs)
                SettingsTab.STORAGE -> Storage()
                SettingsTab.ACCESS -> Access()
            }
        }
    }
}

@Composable
private fun General(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val refresh by app.parts.refresh().state.collectAsState()
    SwitchLine("See my room", prefs.roomVisible, { on -> app.commands.change { it.copy(roomVisible = on) } }, detail = "At home, and around the picture in Void")
    Slide("Dim my room", prefs.roomDim / 100f, { v -> app.commands.change { it.copy(roomDim = (v * 100).toInt()) } }, shown = "${prefs.roomDim}%", enabled = prefs.roomVisible && app.state.roomTracked)
    if (!app.state.roomTracked) {
        Note("Headset tracking is off, so your room stays hidden and the controller steers in the dark. Hold B or Y any time to line the pointer up.", Modifier.padding(14.dp))
    }
    SwitchLine("Sounds when you press", prefs.clickSounds, { on -> app.commands.change { it.copy(clickSounds = on) } })
    Line("Refresh now", { app.commands.refreshNow() }, detail = formatAge(refresh.lastRefreshedAtMillis, System.currentTimeMillis())?.let { "Last time: ${it.replaceFirstChar(Char::lowercase)}" }, icon = Icons.Refresh)
    refresh.note?.let { Note(it, Modifier.padding(14.dp)) }
    Txt("OpenFileBot VR ${BuildConfig.VERSION_NAME}", Modifier.padding(14.dp), style = Type.Small, color = Look.Ash)
}

@Composable
private fun Playback(prefs: ViewingPrefs) {
    val change = LocalApp.current.commands::change
    SwitchLine("Carry on where I left off", prefs.continuePlayback, { on -> change { it.copy(continuePlayback = on) } }, detail = "Three seconds earlier, with a way to start over")
    SwitchLine("Play the next one by itself", prefs.autoNext, { on -> change { it.copy(autoNext = on) } }, detail = "After eight seconds you can stop")
    SwitchLine("Precise seeking", prefs.preciseSeeking, { on -> change { it.copy(preciseSeeking = on) } }, detail = "Lands on the exact frame. Slower in large films")
    val at = ViewingPrefs.SKIP_CHOICES.indexOf(prefs.skipSeconds).coerceAtLeast(0)
    Stepper(
        "Each skip", "${prefs.skipSeconds} s",
        { change { it.copy(skipSeconds = ViewingPrefs.SKIP_CHOICES[(at - 1).coerceAtLeast(0)]) } },
        { change { it.copy(skipSeconds = ViewingPrefs.SKIP_CHOICES[(at + 1).coerceAtMost(ViewingPrefs.SKIP_CHOICES.lastIndex)]) } },
        canLess = at > 0, canMore = at < ViewingPrefs.SKIP_CHOICES.lastIndex,
    )
    SwitchLine("Sound comes from the screen", prefs.soundFromScreen, { on -> change { it.copy(soundFromScreen = on) } }, detail = "Off: plain stereo, wherever you look. From the next film on")
    CaptionLook(prefs)
}

/** Shared with the captions menu in the theatre, so there is one way to set them. */
@Composable
internal fun CaptionLook(prefs: ViewingPrefs) {
    val change = LocalApp.current.commands::change
    val sizes = CaptionSize.entries
    Stepper(
        "Caption size", prefs.captionSize.label,
        { change { it.copy(captionSize = sizes[(it.captionSize.ordinal - 1).coerceAtLeast(0)]) } },
        { change { it.copy(captionSize = sizes[(it.captionSize.ordinal + 1).coerceAtMost(sizes.lastIndex)]) } },
        canLess = prefs.captionSize.ordinal > 0, canMore = prefs.captionSize.ordinal < sizes.lastIndex,
    )
    Stepper(
        "Caption height", listOf("Low", "A little up", "Higher", "Highest")[prefs.captionHeight],
        { change { it.copy(captionHeight = (it.captionHeight - 1).coerceAtLeast(0)) } },
        { change { it.copy(captionHeight = (it.captionHeight + 1).coerceAtMost(3)) } },
        canLess = prefs.captionHeight > 0, canMore = prefs.captionHeight < 3,
    )
}

@Composable
private fun Display(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val change = app.commands::change
    if (app.state.rateMatching) {
        val at = ViewingPrefs.RATE_CHOICES.indexOf(prefs.refreshRate).coerceAtLeast(0)
        Stepper(
            "Refresh rate", if (prefs.refreshRate == 0) "Auto" else "${prefs.refreshRate} Hz",
            { change { it.copy(refreshRate = ViewingPrefs.RATE_CHOICES[(at - 1).coerceAtLeast(0)]) } },
            { change { it.copy(refreshRate = ViewingPrefs.RATE_CHOICES[(at + 1).coerceAtMost(ViewingPrefs.RATE_CHOICES.lastIndex)]) } },
            detail = "Auto matches the film, so motion is even", canLess = at > 0, canMore = at < ViewingPrefs.RATE_CHOICES.lastIndex,
        )
    } else {
        Note("This headset chooses its own refresh rate. The app could not ask for another.", Modifier.padding(14.dp))
    }
    Tenths("Brightness", prefs.brightness, 50, 150) { v -> change { it.copy(brightness = v) } }
    Tenths("Contrast", prefs.contrast, 50, 150) { v -> change { it.copy(contrast = v) } }
    SwitchLine("Trim the screen to the film", prefs.masked, { on -> change { it.copy(masked = on) } }, detail = "Off: black above and below stays part of the screen")
    Slide("Light from the film on the theatre", prefs.screenLight / 100f, { v -> change { it.copy(screenLight = (v * 100).toInt()) } }, shown = "${prefs.screenLight}%")
    Slide("House lights when paused", prefs.houseLight / 100f, { v -> change { it.copy(houseLight = (v * 100).toInt()) } }, shown = "${prefs.houseLight}%")
}

@Composable
internal fun Tenths(text: String, value: Int, least: Int, most: Int, onChange: (Int) -> Unit) {
    Stepper(
        text, "$value%",
        { onChange((value - 10).coerceAtLeast(least)) }, { onChange((value + 10).coerceAtMost(most)) },
        canLess = value > least, canMore = value < most,
    )
}

@Composable
private fun Control(prefs: ViewingPrefs) {
    val app = LocalApp.current
    val change = app.commands::change
    SwitchLine("Stick up and down changes volume", prefs.stickChangesVolume, { on -> change { it.copy(stickChangesVolume = on) } }, detail = "Off: it changes the size of the picture, and grip with the stick changes volume")
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Column(Modifier.weight(1f)) {
            Txt("The bar stays for", style = Type.Strong)
            Txt("Once your hand has left it", style = Type.Small, color = Look.Ash)
        }
        Segments(BarStays.entries.map { it to it.label }, prefs.barStays, { v -> change { it.copy(barStays = v) } })
    }
    SwitchLine("Stay with me", prefs.stayWithMe, { on -> change { it.copy(stayWithMe = on) } }, detail = "In Void, 180° and 360° the picture follows as you turn over. A theatre never does")
    Line("Show me the controls again", { app.state.openCard(CardPage.Guide) }, icon = Icons.Stick)
}

@Composable
private fun Storage() {
    val app = LocalApp.current
    val settings = app.parts.settings()
    val quota by settings.cacheQuotaBytes.collectAsState(initial = null)
    val days by settings.cacheTtlDays.collectAsState(initial = null)
    val unlocked by settings.keepUnlocked.collectAsState(initial = null)
    val states by app.parts.downloads().states.collectAsState()
    val library by app.parts.library().state.collectAsState()
    val use by produceState<StorageUse?>(null, states, library, quota, unlocked) {
        value = withContext(Dispatchers.IO) { runCatching { app.parts.downloads().storageUse() }.getOrNull() }
    }
    val now = use
    // Kept for good only while unlocked copies are stored: locked ones all go by age alone.
    val forGood = unlocked == true
    if (now != null) {
        val limit = now.cacheQuotaBytes
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("${formatBytes(now.usedBytes)} of films on this headset", style = Type.Strong)
            Meter(if (limit > 0) now.usedBytes.toFloat() / limit else 0f, Modifier.fillMaxWidth().height(8.dp))
            Txt(
                if (forGood) {
                    "When room runs out, what you only watched goes, longest ago first. What you keep stays until you remove it."
                } else {
                    "The oldest are removed when room runs out."
                },
                style = Type.Small, color = Look.Ash,
            )
            if (forGood && limit > 0 && now.keptBytes > limit) {
                Note("What you keep takes ${formatBytes(now.keptBytes)}, more than the room it has. Remove some, or allow more.", tone = Tone.TROUBLE)
            }
        }
    }
    val room = quota
    if (room != null) {
        val at = ROOMS.indexOfFirst { it >= room }.let { if (it < 0) ROOMS.lastIndex else it }
        Stepper(
            "Room for films", if (room == 0L) "Automatic" else formatBytes(room),
            { app.commands.allowRoom(ROOMS[(at - 1).coerceAtLeast(0)]) },
            { app.commands.allowRoom(ROOMS[(at + 1).coerceAtMost(ROOMS.lastIndex)]) },
            canLess = at > 0, canMore = at < ROOMS.lastIndex,
        )
    }
    days?.let { kept ->
        val at = DAYS.indexOfFirst { it >= kept }.let { if (it < 0) DAYS.lastIndex else it }
        Stepper(
            if (forGood) "Keep watched films for" else "Keep each for", "$kept days",
            { app.commands.keepForDays(DAYS[(at - 1).coerceAtLeast(0)]) },
            { app.commands.keepForDays(DAYS[(at + 1).coerceAtMost(DAYS.lastIndex)]) },
            canLess = at > 0, canMore = at < DAYS.lastIndex,
        )
    }
    unlocked?.let { on ->
        SwitchLine("Keep them unlocked", on, { app.commands.keepUnlocked(it) }, detail = "They open with no network and no phone. Off: only locked copies stay, and a film without one is fetched again if it is still listed")
    }
    HoldButton("Hold to remove everything kept", { app.commands.letAllGo() }, Modifier.padding(14.dp), icon = Icons.Trash, grave = true)
}

@Composable
private fun Access() {
    val app = LocalApp.current
    val chains by app.parts.settings().enabledChains.collectAsState(initial = null)
    Txt("Where to look for your tokens and theatres. Fewer is quicker; a group on a network that is off stays closed.", Modifier.padding(14.dp), color = Look.Ash)
    val on = chains ?: return
    for (chain in HavenChain.entries) {
        SwitchLine(
            chain.label, chain in on, { app.commands.lookOn(chain, it) },
            detail = "A test network".takeIf { chain.isTestnet }, enabled = on.size > 1 || chain !in on,
        )
    }
}

/** What every button does, for whichever hands are in use. */
@Composable
internal fun GuidePage() {
    val app = LocalApp.current
    val hands = app.state.hands
    CardFrame("While a film plays", lead = if (hands) "With your hands" else "With a controller. Everything works with bare hands too.") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (hands) {
                Move(Icons.Sliders, "Pinch twice", "Brings up the bar. One pinch does nothing, so your hands can rest")
                Move(Icons.Pause, "With the bar up, pinch away from it", "Puts it away again")
                Move(Icons.Glasses, "With the bar up, pinch and move", "Takes the picture somewhere else")
                Move(Icons.Recentre, "The round Re-centre button", "Brings the film to where you were looking when the bar came up")
                Move(Icons.Headset, "Palm to your face, pinch and hold", "The headset’s own way to re-centre. It brings the film to you too")
            } else {
                Move(Icons.Sliders, "Trigger, pointing at nothing", "Brings up the bar, and puts it away")
                Move(Icons.Pause, "Trigger twice", "Pause and play")
                Move(Icons.Forward, "Stick left and right", "Skips. Hold it to run")
                Move(Icons.Scene, "Stick up and down", "Makes the picture bigger or smaller. With the grip: volume")
                Move(Icons.Glasses, "Hold the trigger and move", "Takes the picture somewhere else")
                Move(Icons.Recentre, "Hold B or Y", "Makes wherever you are looking the front, even the ceiling, and lines up the pointer. So does holding the Meta button")
            }
        }
        WordButton("Got it", { app.commands.guideRead() }, weight = Weight.MAIN)
    }
}

@Composable
private fun Move(icon: ImageVector, title: String, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Glyph(icon, Modifier.padding(top = 2.dp), size = 30.dp)
        Column {
            Txt(title, style = Type.Strong)
            Txt(text, color = Look.Ash)
        }
    }
}

/** Shown once after a run that ended badly. It never left the headset. */
@Composable
internal fun LastCrashPage(text: String) {
    val app = LocalApp.current
    val context = LocalContext.current
    CardFrame("The app stopped last time", lead = "This stays on the headset. A photo of it helps whoever fixes it.") {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Txt(text.take(2_400), style = Type.Small, color = Look.Ash)
        }
        Spacer(Modifier.height(14.dp))
        WordButton("Forget it", {
            CrashNote.clear(context)
            app.commands.closeCard()
        }, weight = Weight.MAIN)
    }
}

private const val GB = 1024L * 1024 * 1024
private val ROOMS = listOf(0L, 4 * GB, 8 * GB, 16 * GB, 32 * GB, 64 * GB, 128 * GB)
private val DAYS = listOf(1, 3, 7, 14, 30, 60, 90)
