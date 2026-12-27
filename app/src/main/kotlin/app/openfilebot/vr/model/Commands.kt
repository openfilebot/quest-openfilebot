package app.openfilebot.vr.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import app.ipfsmedia.core.library.LibraryItem
import app.ipfsmedia.core.library.PlayableEntry
import app.ipfsmedia.core.library.buildFeed
import app.ipfsmedia.core.library.newestBlock
import app.ipfsmedia.core.library.toSnapshot
import app.ipfsmedia.core.library.wholeEntry
import app.ipfsmedia.core.player.DownloadState
import app.ipfsmedia.core.player.Downloads
import app.ipfsmedia.core.social.RefreshCoordinator
import app.ipfsmedia.core.userdata.PrefKeys
import app.ipfsmedia.core.userdata.UserDataRepository
import app.ipfsmedia.core.library.LibraryRepository
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.look.Icons
import app.openfilebot.vr.viewing.AspectChoice
import app.openfilebot.vr.viewing.Gesture
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.SceneKind
import app.openfilebot.vr.viewing.Seat
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.viewing.ViewingPrefsStore
import app.openfilebot.vr.watch.Phase
import app.openfilebot.vr.watch.WatchSession
import haven.mobile.core.cache.mirror.SettingsRepository
import haven.mobile.core.domain.HavenChain
import haven.mobile.core.wallet.WalletSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

/** What only the scene can do. */
interface Stage {
    /** This way is forward. [onBar]: it was pressed on the bar, so the head is turned to the button. */
    fun recentre(onBar: Boolean)

    /** The picture follows the hand by these many degrees. */
    fun drag(yaw: Float, pitch: Float)

    /** Something was pressed: a sound, a tap in the hand. */
    fun touched()
}

/**
 * Everything that can be done, by whatever means: a press on a surface, a thumbstick, a button. Both
 * the interface and the input come through here, so the same thing always happens the same way.
 *
 * Main thread only.
 */
@Stable
class Commands(
    private val scope: CoroutineScope,
    private val state: VrState,
    private val session: WatchSession,
    private val account: Account,
    private val wallet: WalletSession,
    private val library: LibraryRepository,
    private val userData: UserDataRepository,
    private val refresh: RefreshCoordinator,
    private val downloads: Downloads,
    private val settings: SettingsRepository,
    private val prefs: ViewingPrefsStore,
) {
    var stage: Stage? = null

    /** The newest upload there was when this visit began: what came after it is new. */
    var seenBlock: Long by mutableLongStateOf(0L)
        private set

    private var readoutJob: Job? = null
    private var wordJob: Job? = null

    // ── Coming and going ────────────────────────────────────────────────────────────────────

    /** Waits until it is known whether anyone is signed in, then goes to the right place. */
    fun begin(lastCrash: String?) {
        scope.launch {
            wallet.isRestored.first { it }
            if (wallet.address.value == null) comeIn() else goHome(firstTime = true)
            if (lastCrash != null) state.openCard(CardPage.LastCrash(lastCrash))
        }
        // A wallet removed or switched, from anywhere: whatever was on belonged to the one before.
        scope.launch {
            wallet.address.map { it?.lowercase() }.distinctUntilChanged().drop(1).collect { address ->
                if (!wallet.isRestored.value) return@collect
                if (session.open) session.close()
                if (address == null) comeIn()
            }
        }
    }

    private fun comeIn() {
        state.closeTheatreSurfaces()
        state.closeCards()
        state.place = Place.COMING_IN
        state.openCard(CardPage.SignIn)
    }

    fun goHome(firstTime: Boolean = false) {
        state.closeTheatreSurfaces()
        state.closeCards()
        state.place = Place.HOME
        scope.launch {
            // Remembered once per visit, or everything would stop being new the moment it was shown.
            if (firstTime || seenBlock == 0L) seenBlock = userData.getPref(PrefKeys.FEED_SEEN_BLOCK)?.toLongOrNull() ?: 0L
            refresh.refreshOnOpen()
            val feed = buildFeed(library.state.first { it.ready }, seenBlock)
            newestBlock(feed).takeIf { it > 0L }?.let { userData.setPref(PrefKeys.FEED_SEEN_BLOCK, it.toString()) }
        }
        if (!prefs.value.guideSeen) state.openCard(CardPage.Guide)
    }

    fun guideRead() {
        prefs.update { it.copy(guideSeen = true) }
        back()
    }

    fun refreshNow() = refresh.refresh()

    // ── Signing in ──────────────────────────────────────────────────────────────────────────

    fun signInWithPhone() {
        state.openCard(CardPage.PhoneCode(why = null))
        askPhone()
    }

    fun askPhone() {
        val here = wallet.address.value
        val signingIn = (state.card as? CardPage.PhoneCode)?.why == null
        account.askPhone(again = !signingIn) { address ->
            state.lens = false
            when {
                signingIn -> goHome(firstTime = true)
                !address.equals(here, ignoreCase = true) -> {
                    if (session.open) session.close()
                    goHome(firstTime = true)
                    say("Another wallet answered, so you are now signed in with that one.")
                }
                else -> {
                    state.backCard()
                    session.askPhone()
                }
            }
        }
    }

    fun makeWallet() = account.makeWallet { state.turnCard(CardPage.WalletMade) }

    /** The film needs a signature. Ask the phone at once if it is connected, or connect it first. */
    fun unlockWithPhone() {
        if (wallet.isLive.value) {
            session.askPhone()
        } else {
            state.openCard(CardPage.PhoneCode(why = "Connect the wallet you signed in with. Then it is asked to unlock this."))
            askPhone()
        }
    }

    fun openTokens(groupKey: String?) {
        state.openCard(CardPage.AddTokens(groupKey))
        groupKey?.let(account::watchFor)
    }

    fun chooseGroup(groupKey: String) {
        state.turnCard(CardPage.AddTokens(groupKey))
        account.watchFor(groupKey)
    }

    // ── The wall ────────────────────────────────────────────────────────────────────────────

    /** One press to a film. What cannot open says why instead. */
    fun press(item: LibraryItem, shelf: List<LibraryItem>) {
        if (item.access.isLocked) return hold(item)
        val (line, at) = Library.lineFrom(item, shelf)
        watch(line, at)
    }

    fun hold(item: LibraryItem) = state.openCard(CardPage.Item(item.id))

    fun watch(entries: List<PlayableEntry>, at: Int = 0, fromStart: Boolean = false) {
        if (entries.isEmpty()) return
        account.stopWatching()
        state.closeCards()
        state.closeTheatreSurfaces()
        state.place = Place.THEATRE
        session.open(entries, at, fromStart)
        // Music has no picture for the bar to be in the way of.
        if (!session.isFilm) state.barOpen = true
    }

    /** Music carries on while you look for something else; a film needs you there. */
    fun leave() {
        if (session.isFilm || session.phase !is Phase.Watching) session.close()
        goHome()
    }

    fun backToMusic() {
        if (!session.open) return
        state.closeCards()
        state.place = Place.THEATRE
        state.barOpen = true
    }

    fun toggleFavourite(entry: PlayableEntry, favourite: Boolean) {
        scope.launch {
            if (favourite) {
                userData.addFavourites(listOf(entry.toSnapshot()))
            } else {
                userData.removeFavourite(entry.recordKey, entry.chapterIndex)
            }
        }
    }

    fun toggleFavourite(item: LibraryItem) = toggleFavourite(item.wholeEntry(), !item.isFavourite)

    // ── Keeping things here ─────────────────────────────────────────────────────────────────

    fun keep(item: LibraryItem) {
        val keyIsHere = account.isHere(wallet.activeIdentity.value)
        val asked = downloads.states.value[item.id] is DownloadState.NeedsSignature
        if (asked && !keyIsHere && !wallet.isLive.value) {
            state.openCard(CardPage.PhoneCode(why = "Connect the wallet you signed in with, then keep this again."))
            account.askPhone(again = true) {
                state.backCard()
                downloads.download(item.id, approveSignature = true)
            }
            return
        }
        // The second press, after it said it needs the phone, is the viewer agreeing to be asked.
        downloads.dismiss(item.id)
        downloads.download(item.id, approveSignature = keyIsHere || asked)
    }

    fun stopKeeping(item: LibraryItem) = downloads.pause(item.id)
    fun carryOnKeeping(item: LibraryItem) = downloads.resume(item.id)
    fun letGo(item: LibraryItem) = downloads.remove(item.id)

    /** 0 lets the cache size itself. */
    fun allowRoom(bytes: Long) {
        scope.launch { settings.setCacheQuotaBytes(bytes) }
    }

    fun keepForDays(days: Int) {
        scope.launch { settings.setCacheTtlDays(days) }
    }

    /** Off: what is kept stays locked on the headset, and opening it takes the key again. */
    fun keepUnlocked(on: Boolean) {
        val owner = wallet.address.value ?: return
        scope.launch {
            settings.setKeepUnlocked(on)
            downloads.unlockedModeChanged(owner, on)
        }
    }

    fun letAllGo() {
        val owner = wallet.address.value ?: return
        scope.launch {
            downloads.clearAll(owner)
            say("Nothing is kept on this headset now.")
        }
    }

    /** Which networks are asked whether this wallet holds a token. At least one stays on. */
    fun lookOn(chain: HavenChain, on: Boolean) {
        scope.launch {
            val now = settings.enabledChains.first()
            val next = if (on) now + chain else now - chain
            if (next.isEmpty()) return@launch
            settings.setEnabledChains(next)
            refresh.refresh()
        }
    }

    // ── Lists and history ───────────────────────────────────────────────────────────────────

    fun newList(name: String, entries: List<PlayableEntry>) {
        scope.launch {
            userData.createPlaylist(name, entries.map { it.toSnapshot() })
            say(if (entries.isEmpty()) "List made." else "Added to “${name.trim()}”.")
        }
        state.backCard()
    }

    fun addToList(id: Long, name: String, entries: List<PlayableEntry>) {
        scope.launch {
            userData.addToPlaylist(id, entries.map { it.toSnapshot() })
            say("Added to “$name”.")
        }
        state.backCard()
    }

    fun deleteList(id: Long) {
        scope.launch { userData.deletePlaylist(id) }
        state.backCard()
    }

    fun takeOffList(entryId: Long) {
        scope.launch { userData.removePlaylistEntries(listOf(entryId)) }
    }

    fun forgetAllWatched() {
        scope.launch {
            userData.clearHistory()
            say("What you watched is forgotten.")
        }
    }

    // ── The theatre ─────────────────────────────────────────────────────────────────────────

    fun toggleBar() {
        if (state.barOpen || state.menu != null || state.lineUpOpen) closeBar() else openBar()
    }

    fun openBar() {
        state.readout = null
        state.barOpen = true
    }

    fun closeBar() {
        state.barOpen = false
        state.menu = null
        state.lineUpOpen = false
    }

    fun openMenu(menu: BarMenu) {
        state.lineUpOpen = false
        state.menu = if (state.menu == menu) null else menu
    }

    fun openLineUp() {
        state.menu = null
        state.lineUpOpen = !state.lineUpOpen
    }

    fun playPause(say: Boolean = false) {
        val willPlay = !session.wanted
        session.togglePlay()
        if (say && session.phase == Phase.Watching) show(Readout("", icon = if (willPlay) Icons.Play else Icons.Pause))
    }

    fun skip(steps: Int, say: Boolean) {
        val step = session.skip(steps) ?: return
        if (!say) return
        val seconds = step.offsetMs / 1_000
        val sign = if (seconds < 0) "−" else "+"
        show(
            Readout(
                text = "$sign${abs(seconds)} s",
                detail = clock(step.targetMs),
                icon = if (steps > 0) Icons.Forward else Icons.Rewind,
            ),
        )
    }

    fun next(say: Boolean = false) {
        if (session.isFilm && session.nextUp == null) {
            if (say) show(Readout("That was the last one"))
            return
        }
        session.next()
        if (say) sayTitle(Icons.Next)
    }

    fun previous(say: Boolean = false) {
        session.previous()
        if (say) sayTitle(Icons.Previous)
    }

    private fun sayTitle(icon: ImageVector) {
        scope.launch {
            // A song's name is only known once the player has moved to it.
            delay(120)
            session.entry?.let { show(Readout(it.title, icon = icon), Tuning.READOUT_FOR * 2) }
        }
    }

    fun volume(change: Int) {
        val now = (prefs.value.volume + change).coerceIn(0, ViewingPrefs.MAX_VOLUME)
        prefs.update { it.copy(volume = now) }
        show(
            Readout(
                text = "$now%",
                detail = "Louder than the film".takeIf { now > 100 },
                level = now / ViewingPrefs.MAX_VOLUME.toFloat(),
                icon = when {
                    now == 0 -> Icons.VolumeOff
                    now < 50 -> Icons.VolumeLow
                    else -> Icons.Volume
                },
            ),
        )
    }

    fun setVolume(percent: Int) = prefs.update { it.copy(volume = percent.coerceIn(0, ViewingPrefs.MAX_VOLUME)) }

    /** Bigger or smaller. In a 180° or fisheye film the same thumb brings the picture nearer. */
    fun resize(steps: Int, say: Boolean) {
        if (!session.isFilm) return
        val sight = Sight.of(session, prefs)
        if (!session.format.isFlat) {
            if (session.format.projection == Projection.SPHERE_360) return
            val zoom = (sight.zoomPercent + steps * 5).coerceIn(70, 160)
            session.remember { it.copy(zoomPercent = zoom) }
            if (say) show(Readout("$zoom%", detail = "Nearer".takeIf { zoom > 100 } ?: "Further".takeIf { zoom < 100 }))
            return
        }
        val largest = Sight.largest(sight.scene, sight.seat)
        val size = (sight.sizePercent.coerceAtMost(largest) + steps * Tuning.SIZE_STEP).coerceIn(Tuning.SMALLEST_PERCENT, largest)
        session.remember { it.copy(sizePercent = size) }
        if (say) show(Readout("$size%", detail = "As big as it goes here".takeIf { size == largest }))
    }

    fun chooseScene(scene: SceneKind) {
        prefs.update { it.copy(scene = scene) }
        session.remember { it.copy(scene = scene) }
    }

    fun chooseSeat(seat: Seat) {
        prefs.update { it.copy(seat = seat) }
        session.remember { it.copy(seat = seat) }
    }

    fun chooseCurve(curved: Boolean) {
        prefs.update { it.copy(curved = curved) }
        session.remember { it.copy(curved = curved) }
    }

    fun chooseShape(aspect: AspectChoice) = session.remember { it.copy(aspect = aspect) }

    fun resetPicture() {
        session.remember { it.copy(sizePercent = null, aspect = null, zoomPercent = null) }
        prefs.update { it.copy(brightness = 100, contrast = 100) }
    }

    fun change(update: (ViewingPrefs) -> ViewingPrefs) = prefs.update(update)

    fun recentre(onBar: Boolean = false) {
        state.lookingAway = false
        stage?.recentre(onBar)
    }

    // ── What the hands did ──────────────────────────────────────────────────────────────────

    /** A gesture that did not land on a surface. */
    fun did(gesture: Gesture) {
        when (gesture) {
            Gesture.Recentre -> recentre()
            Gesture.Back -> back()
            Gesture.Menu -> if (state.place == Place.THEATRE) toggleBar() else back()
            else -> if (state.place == Place.THEATRE) inTheatre(gesture)
        }
    }

    private fun inTheatre(gesture: Gesture) {
        val picture = session.watching && session.isFilm
        when (gesture) {
            // In the dark a hand at rest pinches by itself now and then. It takes two to mean it.
            Gesture.Click -> if (!state.hands || state.barOpen) toggleBar()
            Gesture.DoubleClick -> if (state.hands && !state.barOpen) openBar() else playPause(say = true)
            Gesture.DragStart -> if (picture && (!state.hands || state.barOpen)) state.holding = true
            is Gesture.DragMove -> if (state.holding) {
                val gain = if (state.hands) Tuning.HAND_DRAG_GAIN else Tuning.DRAG_GAIN
                stage?.drag(gesture.yaw * gain, gesture.pitch * gain)
            }
            Gesture.DragEnd -> state.holding = false
            is Gesture.Stick -> stick(gesture)
            Gesture.Back, Gesture.Menu, Gesture.Recentre -> Unit
        }
    }

    private fun stick(push: Gesture.Stick) {
        when {
            push.x != 0 && push.grip -> if (!push.repeat) {
                if (push.x > 0) next(say = true) else previous(say = true)
            }
            push.x != 0 -> skip(push.x, say = !state.barOpen)
            push.grip || prefs.value.stickChangesVolume -> volume(push.y * 5)
            else -> resize(push.y, say = true)
        }
    }

    /** One step back. From the picture itself it never leaves: it brings the bar, which can. */
    fun back() {
        when {
            state.lens -> state.lens = false
            state.card != null -> closeCard()
            state.menu != null -> state.menu = null
            state.lineUpOpen -> state.lineUpOpen = false
            state.barOpen -> closeBar()
            state.place == Place.THEATRE && session.phase == Phase.Watching -> openBar()
            state.place == Place.THEATRE -> leave()
            else -> Unit
        }
    }

    fun closeCard() {
        val leaving = state.card
        // Signing in is the way in. There is nothing behind it to go back to.
        if (leaving == CardPage.SignIn) return
        state.lens = false
        when (leaving) {
            is CardPage.PhoneCode -> account.stopAsking()
            is CardPage.AddTokens -> account.stopWatching()
            CardPage.RecoveryWords -> account.hideWords()
            CardPage.Guide -> prefs.update { it.copy(guideSeen = true) }
            CardPage.WalletMade -> return goHome(firstTime = true)
            else -> Unit
        }
        account.clearTrouble()
        state.backCard()
        if (state.card == null && state.place == Place.COMING_IN) state.openCard(CardPage.SignIn)
    }

    // ── Saying things ───────────────────────────────────────────────────────────────────────

    fun show(readout: Readout, forMs: Long = Tuning.READOUT_FOR) {
        state.readout = readout
        readoutJob?.cancel()
        readoutJob = scope.launch {
            delay(forMs)
            state.readout = null
        }
    }

    /** Something happened that was not seen happening. At home the dock says it; in the dark, a readout. */
    fun say(word: String) {
        if (state.place == Place.THEATRE) return show(Readout(word), forMs = 3_500L)
        state.word = word
        wordJob?.cancel()
        wordJob = scope.launch {
            delay(6_000)
            state.word = null
        }
    }

    fun touched() {
        stage?.touched()
    }
}

/** `00:05:34`: always the same width, so it can sit in one place while it changes. */
fun clock(ms: Long): String {
    val seconds = (ms / 1_000).coerceAtLeast(0)
    return "%02d:%02d:%02d".format(Locale.US, seconds / 3_600, seconds % 3_600 / 60, seconds % 60)
}
