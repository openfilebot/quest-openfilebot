package app.openfilebot.vr.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import app.ipfsmedia.core.library.PlayableEntry

enum class Place {
    /** Nobody is signed in: your room, and one card. */
    COMING_IN,
    HOME,
    THEATRE,
}

/** What the wall shows. "Kept" is what plays with no network at all. */
sealed interface Channel {
    data object All : Channel
    data object New : Channel
    data object Kept : Channel
    data object Music : Channel
    data class Group(val key: String) : Channel
}

enum class SortBy(val label: String) { NEWEST("Newest"), NAME("Name"), LONGEST("Longest"), SHORTEST("Shortest") }

enum class Grouping(val label: String) { ALL("All"), GROUPS("By group") }

enum class YoursTab(val label: String) { FAVOURITES("Favourites"), HISTORY("Watched"), KEPT("Kept here"), LISTS("Lists") }

enum class SettingsTab(val label: String) {
    GENERAL("General"), PLAYBACK("Playback"), DISPLAY("Display"), CONTROL("Control"), STORAGE("Storage"), ACCESS("Access")
}

/** What pops up beside the bar. */
enum class BarMenu { SOUND, CAPTIONS, PICTURE, FORMAT, SCENE }

/** What the near card shows. One at a time; going deeper stacks them and Back takes them off. */
sealed interface CardPage {
    data object SignIn : CardPage

    /** The code for a phone's wallet. [why] is null for signing in, or says what it is needed for. */
    data class PhoneCode(val why: String?) : CardPage

    data object WalletMade : CardPage

    /** Null: choose a group first. */
    data class AddTokens(val groupKey: String?) : CardPage
    data object RecoveryWords : CardPage
    data class Item(val id: String) : CardPage
    data class AddToList(val entries: List<PlayableEntry>) : CardPage
    data class ListOfFilms(val id: Long) : CardPage
    data object Me : CardPage
    data class Settings(val tab: SettingsTab) : CardPage
    data object Guide : CardPage
    data class LastCrash(val text: String) : CardPage
}

/** One short answer to something done without opening anything: "+15 s", "72%". */
data class Readout(val text: String, val detail: String? = null, val level: Float? = null, val icon: ImageVector? = null)

/**
 * What is on show. The interface reads it, the scene reads it every frame, and only [Commands]
 * writes it, so there is one place to look when something is where it should not be.
 */
@Stable
class VrState {
    var place: Place by mutableStateOf(Place.COMING_IN)

    private val cards = mutableStateListOf<CardPage>()
    val card: CardPage? get() = cards.lastOrNull()
    val cardDepth: Int get() = cards.size

    // The wall.
    var channel: Channel by mutableStateOf(Channel.All)
    var sort: SortBy by mutableStateOf(SortBy.NEWEST)
    var grouping: Grouping by mutableStateOf(Grouping.ALL)
    var query: String by mutableStateOf("")
    var yours: YoursTab by mutableStateOf(YoursTab.FAVOURITES)

    // The theatre.
    var barOpen: Boolean by mutableStateOf(false)
    var menu: BarMenu? by mutableStateOf(null)
    var lineUpOpen: Boolean by mutableStateOf(false)
    var readout: Readout? by mutableStateOf(null)

    /** The picture is in the viewer's hand. */
    var holding: Boolean by mutableStateOf(false)

    /** The viewer has been looking somewhere else for a while. */
    var lookingAway: Boolean by mutableStateOf(false)

    /** The sign-in code is fixed to the lenses, and nothing else is on show. */
    var lens: Boolean by mutableStateOf(false)

    /** Bare hands: words about pressing say "pinch". */
    var hands: Boolean by mutableStateOf(false)

    /** A sentence about something that happened in the background, shown for a while in the dock. */
    var word: String? by mutableStateOf(null)

    /** Something the headset could not do, for Settings to be honest about. */
    var rateMatching: Boolean by mutableStateOf(true)

    /** 6DoF room tracking is alive. False in the dark or when headset tracking is turned off. */
    var roomTracked: Boolean by mutableStateOf(true)

    fun openCard(page: CardPage) {
        if (card != page) cards += page
    }

    /** Swaps the card on show for another without leaving a way back to it. */
    fun turnCard(page: CardPage) {
        if (cards.isEmpty()) cards += page else cards[cards.lastIndex] = page
    }

    /** Takes the front card off. False when there was none. */
    fun backCard(): Boolean {
        if (cards.isEmpty()) return false
        cards.removeAt(cards.lastIndex)
        return true
    }

    fun closeCards() = cards.clear()

    fun closeTheatreSurfaces() {
        barOpen = false
        menu = null
        lineUpOpen = false
        readout = null
        holding = false
        lookingAway = false
    }
}
