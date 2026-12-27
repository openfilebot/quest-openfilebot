package app.openfilebot.vr.watch

import android.graphics.Bitmap
import android.media.audiofx.LoudnessEnhancer
import android.os.SystemClock
import android.view.Surface
import androidx.annotation.OptIn
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import app.ipfsmedia.core.library.EntryKind
import app.ipfsmedia.core.library.LibraryRepository
import app.ipfsmedia.core.library.OfflineState
import app.ipfsmedia.core.library.PlayableEntry
import app.ipfsmedia.core.library.UserMessage
import app.ipfsmedia.core.player.ArtworkStore
import app.ipfsmedia.core.player.Blocked
import app.ipfsmedia.core.player.MediaStager
import app.ipfsmedia.core.player.PlaybackHost
import app.ipfsmedia.core.player.PlaybackStatus
import app.ipfsmedia.core.player.PlayerConnection
import app.ipfsmedia.core.player.PlayerUiState
import app.ipfsmedia.core.player.StageState
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.model.Words
import app.openfilebot.vr.scene.ScreenSpec
import app.openfilebot.vr.viewing.DecodeLimits
import app.openfilebot.vr.viewing.FilmFormat
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.FormatDetector
import app.openfilebot.vr.viewing.FormatEvidence
import app.openfilebot.vr.viewing.FormatGuess
import app.openfilebot.vr.viewing.FormatSource
import app.openfilebot.vr.viewing.ResumeRule
import app.openfilebot.vr.viewing.SeekRun
import app.openfilebot.vr.viewing.SphericalMetadata
import app.openfilebot.vr.viewing.Stereo
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.viewing.ViewingPrefsStore
import app.openfilebot.vr.viewing.ViewingStore
import haven.mobile.core.wallet.WalletSession
import haven.mobile.core.wallet.WalletSessionImpl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale

/**
 * Watching, from pressing a picture to leaving it. The only thing in the app that touches the player.
 *
 * A film is loaded alone and stays silent and unseen until its shape is known, a screen has been made
 * for that shape, and its first frame is on it. The list it came from is
 * kept here, not in the player, so nothing can move on to the next film before its screen exists.
 * Songs are the opposite: the player holds the whole list and runs from one into the next.
 *
 * Main thread only. [tick] is called every frame.
 */
@OptIn(UnstableApi::class)
@Stable
class WatchSession(
    private val scope: CoroutineScope,
    private val player: PlayerConnection,
    private val host: PlaybackHost,
    private val status: PlaybackStatus,
    private val stager: MediaStager,
    private val artwork: ArtworkStore,
    private val films: ViewingStore,
    private val prefs: ViewingPrefsStore,
    private val wallet: WalletSession,
    private val library: LibraryRepository,
    private val reach: Reach,
) {
    /** The scene's half of opening a film. */
    interface Screen {
        /** Makes a screen for [spec], unseen, and hands over what to draw on. */
        fun make(spec: ScreenSpec, onSurface: (Surface) -> Unit)

        /** It has a frame on it now. */
        fun reveal()

        fun clear()

        /** A still of what is on it, or null. */
        fun still(onDone: (Bitmap?) -> Unit)
    }

    var screen: Screen? = null

    // ── What is on ──────────────────────────────────────────────────────────────────────────

    var phase: Phase by mutableStateOf(Phase.Idle)
        private set
    var entry: PlayableEntry? by mutableStateOf(null)
        private set

    /** What it came from: a wall, a list, an album. */
    var line: List<PlayableEntry> by mutableStateOf(emptyList())
        private set
    var index: Int by mutableIntStateOf(0)
        private set

    /** A picture with a screen of its own, as against music. */
    var isFilm: Boolean by mutableStateOf(false)
        private set
    var picture: Picture? by mutableStateOf(null)
        private set
    var guess: FormatGuess by mutableStateOf(FormatGuess(FilmFormat.FLAT_2D, FormatSource.DEFAULT))
        private set
    var format: FilmFormat by mutableStateOf(FilmFormat.FLAT_2D)
        private set
    var oneEye: Boolean by mutableStateOf(false)
        private set

    /** The format could easily be wrong, and nobody has said otherwise yet. */
    var unsure: Boolean by mutableStateOf(false)
        private set

    // ── How it is going ─────────────────────────────────────────────────────────────────────

    var positionMs: Long by mutableLongStateOf(0L)
        private set
    var durationMs: Long by mutableLongStateOf(0L)
        private set
    var bufferedMs: Long by mutableLongStateOf(0L)
        private set

    /** Moving: sound and picture. */
    var playing: Boolean by mutableStateOf(false)
        private set

    /** Meant to be moving, whether or not the bytes are here. This is what the pause button shows. */
    var wanted: Boolean by mutableStateOf(false)
        private set

    /** Has been out of bytes long enough to say so. */
    var waiting: Boolean by mutableStateOf(false)
        private set

    /** Set for a moment after a film carried on from where it was left. */
    var resumed: Boolean by mutableStateOf(false)
        private set
    var audio: List<Track> by mutableStateOf(emptyList())
        private set
    var captionTracks: List<Track> by mutableStateOf(emptyList())
        private set
    var captions: Captions by mutableStateOf(Captions())
        private set
    var speed: Float by mutableFloatStateOf(1f)
        private set
    var loop: Loop by mutableStateOf(Loop.OFF)
        private set
    var repeatFrom: Long? by mutableStateOf(null)
        private set
    var repeatTo: Long? by mutableStateOf(null)
        private set

    /** For placing the sound at the screen. Null until something is audible. */
    var sound: Sound? by mutableStateOf(null)
        private set

    data class Sound(val sessionId: Int, val channels: Int)

    val memory: FilmMemory? get() = entry?.let { films.of(it.recordKey) }

    /** There is something to go back to. */
    val open: Boolean get() = phase != Phase.Idle

    val watching: Boolean get() = phase == Phase.Watching

    /** Stretches that play without the network, 0 to 1. */
    val ready: List<ClosedFloatingPointRange<Float>>
        get() {
            val total = durationMs.takeIf { it > 0 } ?: return emptyList()
            if (library.state.value.item(entry?.recordKey.orEmpty())?.offline == OfflineState.ON_DEVICE) return listOf(0f..1f)
            val from = (positionMs.toFloat() / total).coerceIn(0f, 1f)
            return listOf(from..(bufferedMs.toFloat() / total).coerceIn(from, 1f))
        }

    private var exo: ExoPlayer? = null
    private val seeks = SeekRun()
    private var enhancer: LoudnessEnhancer? = null
    private var enhancerFor = 0

    // Per opening.
    private var judged = false
    private var allowTooBig = false
    private var begun = false
    private var approved = false
    private var retriedForNetwork = false
    private var frameDue = 0L
    private var frameAwaited = false
    private var stillTaken = false
    private var resumedUntil = 0L

    private var waitingSince = 0L
    private var lastPositionAt = 0L
    private var lastSavedAt = 0L
    private var lastSeekAt = 0L
    private var pendingSeek: Long? = null
    private var countdown: Job? = null
    private var networkWatch: Job? = null
    private val interruptions = HashSet<String>()
    private var playAfterInterruption = false

    fun start() {
        player.connect()
        scope.launch { host.exoPlayer.collect { attach(it) } }
        scope.launch { player.state.collect { follow(it) } }
        // Read at the source, not through the player's combined state: that one lags a moment behind, and a
        // moment-old "needs a signature" arriving after the viewer said yes would ask them again.
        scope.launch { status.blocked.collect { onBlocked(it) } }
        scope.launch { prefs.state.collect { applySound(it) } }
    }

    private fun attach(next: ExoPlayer?) {
        exo?.removeListener(listener)
        releaseEnhancer()
        exo = next
        next?.addListener(listener)
        if (next != null) applySound(prefs.value)
    }

    // ── Opening ─────────────────────────────────────────────────────────────────────────────

    /** Opens [entries] at [at]. For a film, [fromStart] ignores the place it was left. */
    fun open(entries: List<PlayableEntry>, at: Int = 0, fromStart: Boolean = false) {
        if (entries.isEmpty()) return
        leaveCurrent()
        line = entries
        index = at.coerceIn(entries.indices)
        val chosen = entries[index]
        entry = chosen
        isFilm = chosen.kind == EntryKind.VIDEO
        applyLoop()
        phase = Phase.Opening(null)
        // The key on this headset signs only unlock requests and needs nobody's permission; a phone
        // is always asked for first.
        if (keyIsHere()) stager.approveSignature(chosen.recordKey)
        val outcome = if (isFilm) {
            val start = if (fromStart || !prefs.value.continuePlayback) null else ResumeRule.startAt(films.of(chosen.recordKey))
            resumed = start != null
            player.playEntries(listOf(chosen), startPositionMs = start ?: 0L, autoPlay = false)
        } else {
            player.playEntries(entries, startIndex = index, continueFromSaved = false)
        }
        if (outcome.nothingAdded) {
            phase = Phase.Failed("This can't be opened right now.", "It may be locked, or no longer there. Refresh and look again.", canRetry = false)
        }
    }

    private fun leaveCurrent() {
        remember()
        countdown?.cancel()
        networkWatch?.cancel()
        exo?.let { old ->
            // The surface goes back before the screen that owns it does.
            old.clearVideoSurface()
            old.stop()
            old.clearMediaItems()
            old.setPlaybackSpeed(1f)
            old.trackSelectionParameters = old.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        }
        screen?.clear()
        picture = null
        unsure = false
        oneEye = false
        positionMs = 0L
        durationMs = 0L
        bufferedMs = 0L
        playing = false
        wanted = false
        waiting = false
        resumed = false
        audio = emptyList()
        captionTracks = emptyList()
        captions = Captions()
        speed = 1f
        repeatFrom = null
        repeatTo = null
        sound = null
        judged = false
        allowTooBig = false
        begun = false
        approved = false
        retriedForNetwork = false
        frameAwaited = false
        stillTaken = false
        waitingSince = 0L
        pendingSeek = null
        seeks.end()
        interruptions.clear()
        playAfterInterruption = false
    }

    /** Stops and lets go of everything. */
    fun close() {
        leaveCurrent()
        player.clear()
        phase = Phase.Idle
        entry = null
        line = emptyList()
        isFilm = false
    }

    /** The player is on what was asked for, and not on something from before. */
    private fun ours(): Boolean = !isFilm || exo?.currentMediaItem?.mediaId == entry?.id

    private val listener = object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) = tracksKnown(tracks)
        override fun onRenderedFirstFrame() = frameArrived()

        override fun onPlaybackStateChanged(playbackState: Int) {
            when (playbackState) {
                Player.STATE_READY -> loaded()
                Player.STATE_ENDED -> ended()
                else -> Unit
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) remember()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Nothing may be heard before it can be seen, whoever pressed play.
            if (playWhenReady && isFilm && phase is Phase.Opening) exo?.playWhenReady = false
        }

        override fun onCues(cueGroup: CueGroup) {
            captions = TrackNames.captionsOf(cueGroup.cues)
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            applySound(prefs.value)
            describeSound()
        }
    }

    private fun tracksKnown(tracks: Tracks) {
        if (tracks.isEmpty || !open || !ours()) return
        audio = TrackNames.of(tracks, C.TRACK_TYPE_AUDIO)
        captionTracks = TrackNames.of(tracks, C.TRACK_TYPE_TEXT)
        describeSound()
        if (!isFilm || judged || phase !is Phase.Opening) return
        judged = true
        chooseRememberedTracks()

        val video = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.length > 0 }?.getTrackFormat(0)
        if (video == null) {
            // Published as a video, but there is nothing to see: treat it as something to hear.
            isFilm = false
            begin()
            return
        }
        picture = Picture(video.width, video.height, video.pixelWidthHeightRatio, video.frameRate)
        judge(video)
    }

    /** What it is, and whether this headset can show it. Settled before there is a screen. */
    private fun judge(video: Format) {
        val film = entry ?: return
        val remembered = films.of(film.recordKey)
        val hint = library.mediaItem(film.recordKey)?.filenameHint.orEmpty()
        guess = FormatDetector.detect(
            FormatEvidence(
                name = "${film.title} $hint",
                width = video.width,
                height = video.height,
                containerStereo = when (video.stereoMode) {
                    C.STEREO_MODE_MONO -> Stereo.MONO
                    C.STEREO_MODE_LEFT_RIGHT -> Stereo.SIDE_BY_SIDE
                    C.STEREO_MODE_TOP_BOTTOM -> Stereo.TOP_BOTTOM
                    else -> null
                },
                containerProjection = SphericalMetadata.projectionOf(video.projectionData),
                containerMesh = SphericalMetadata.isMesh(video.projectionData),
            ),
        )
        format = remembered?.format ?: guess.format
        oneEye = remembered?.oneEye == true && format.is3d
        unsure = remembered?.format == null && guess.uncertain
        Timber.i("format %s from %s, %d x %d at %s fps", format, guess.source, video.width, video.height, video.frameRate)

        val verdict = DecodeLimits.check(format, video.width, video.height, video.frameRate)
        if (!verdict.fits && !allowTooBig) {
            val rate = if (video.frameRate > 0f) " at ${video.frameRate.toInt()} fps" else ""
            phase = Phase.TooBig("${video.width} × ${video.height}$rate", verdict.limit)
        } else {
            makeScreen()
        }
    }

    fun playAnyway() {
        if (phase !is Phase.TooBig) return
        allowTooBig = true
        phase = Phase.Opening(null)
        makeScreen()
    }

    private fun makeScreen() {
        val size = picture ?: return
        frameAwaited = true
        frameDue = SystemClock.uptimeMillis() + Tuning.FIRST_FRAME_WITHIN
        screen?.make(ScreenSpec(format, size.width, size.height, oneEye)) { surface -> exo?.setVideoSurface(surface) }
    }

    private fun frameArrived() {
        if (!frameAwaited) return
        frameAwaited = false
        screen?.reveal()
        if (phase is Phase.Opening) begin()
    }

    private fun begin() {
        begun = true
        phase = Phase.Watching
        if (resumed) resumedUntil = SystemClock.uptimeMillis() + Tuning.RESUMED_BAR_FOR
        if (interruptions.isEmpty()) exo?.play() else playAfterInterruption = true
    }

    private fun loaded() {
        if (!open || !ours()) return
        durationMs = exo?.duration?.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        describeSound()
        if (!isFilm && phase is Phase.Opening) {
            begun = true
            phase = Phase.Watching
        }
    }

    // ── When something is in the way ────────────────────────────────────────────────────────

    /** What the pipeline underneath has to say: it is fetching, it needs a signature, it gave up. */
    private fun follow(state: PlayerUiState) {
        if (!open) return
        if (!isFilm && !state.isEmpty) {
            // The player's own list is the truth for music: an album turns into its songs on arrival.
            line = state.queue.map { it.entry }
            index = state.currentIndex.coerceAtLeast(0)
            state.current?.let { entry = it.entry }
            durationMs = state.durationMs ?: 0L
        }
        if (phase is Phase.Opening) phase = Phase.Opening(Words.doing(state.stage as? StageState.Working, keyIsHere()))
    }

    private fun onBlocked(blocked: Blocked?) {
        if (!open || blocked == null || blocked.recordKey != entry?.recordKey) return
        when (blocked) {
            is Blocked.NeedsSignature -> needsSignature()
            is Blocked.Failed -> failed(blocked.message)
        }
    }

    private fun needsSignature() {
        if (phase == Phase.NeedsPhone) return
        when {
            !keyIsHere() -> {
                remember()
                phase = Phase.NeedsPhone
            }
            !approved -> approve()
            // Asked once, answered, and asked again: something else is wrong.
            else -> phase = Phase.Failed("This headset's wallet could not open it.", "Check that it still holds the unlock token.", canRetry = true)
        }
    }

    /** The viewer has read why and pressed the button. The request goes to their phone now. */
    fun askPhone() {
        if (phase == Phase.NeedsPhone) approve()
    }

    private fun approve() {
        approved = true
        phase = Phase.Opening(Words.askingWallet(keyIsHere()))
        player.approveSignature(autoPlay = !isFilm)
    }

    private fun failed(message: UserMessage) {
        val offline = message.code in Words.NETWORK_CODES
        val words = Words.of(message)
        val was = phase
        if (was is Phase.Failed && was.what == words.first) return
        remember()
        countdown?.cancel()
        // Once per film: a line that keeps dropping should not keep restarting it unasked.
        val waitForIt = offline && !retriedForNetwork
        phase = Phase.Failed(words.first, words.second, canRetry = true, waitingForNetwork = waitForIt)
        if (!waitForIt) return
        networkWatch?.cancel()
        networkWatch = scope.launch {
            // It may say it is online while the connection it had is gone; give it a moment.
            delay(NETWORK_SETTLES_MS)
            reach.online.first { it }
            retriedForNetwork = true
            retry()
        }
    }

    fun retry() {
        if (phase !is Phase.Failed) return
        networkWatch?.cancel()
        approved = false
        if (keyIsHere()) entry?.let { stager.approveSignature(it.recordKey) }
        if (begun) {
            // The screen is still there with the last frame on it. Carry on from it.
            phase = Phase.Watching
            player.retry(autoPlay = true)
        } else {
            judged = false
            phase = Phase.Opening(null)
            player.retry(autoPlay = !isFilm)
        }
    }

    // ── Playing ─────────────────────────────────────────────────────────────────────────────

    fun togglePlay() {
        val ended = phase as? Phase.Ended
        when {
            ended != null -> again()
            phase != Phase.Watching -> Unit
            exo?.playWhenReady == true -> pause()
            else -> play()
        }
    }

    fun play() {
        if (phase == Phase.Watching) exo?.play()
    }

    fun pause() {
        exo?.pause()
    }

    /**
     * Something came between the viewer and the film: the system menu, the headset coming off. It
     * carries on afterwards only if it was playing, and only when nothing is in the way any more.
     */
    fun interrupt(cause: String) {
        if (interruptions.isEmpty()) playAfterInterruption = exo?.playWhenReady == true
        interruptions += cause
        exo?.pause()
        remember()
        films.saveNow()
    }

    fun carryOn(cause: String) {
        if (!interruptions.remove(cause) || interruptions.isNotEmpty()) return
        if (playAfterInterruption && phase == Phase.Watching) exo?.play()
        playAfterInterruption = false
    }

    /** [steps] presses of the stick or a skip button. Null when nothing can be skipped. */
    fun skip(steps: Int): SeekRun.Step? {
        val current = exo ?: return null
        if (phase is Phase.Ended && steps < 0) resumeFromEnd()
        if (phase != Phase.Watching) return null
        val step = seeks.press(
            nowMs = SystemClock.uptimeMillis(),
            positionMs = current.currentPosition,
            durationMs = durationMs.takeIf { it > 0 },
            stepMs = steps * prefs.value.skipSeconds * 1_000L,
        )
        seek(step.targetMs, if (steps > 0) SeekParameters.NEXT_SYNC else SeekParameters.PREVIOUS_SYNC)
        return step
    }

    /** While the time line is held: whatever frame is nearest and quickest. */
    fun scrub(share: Float) {
        if (durationMs <= 0 || phase == Phase.Idle) return
        if (phase is Phase.Ended) resumeFromEnd()
        seek((durationMs * share).toLong(), SeekParameters.CLOSEST_SYNC)
    }

    fun land(share: Float) {
        if (durationMs <= 0 || phase == Phase.Idle) return
        if (phase is Phase.Ended) resumeFromEnd()
        pendingSeek = null
        lastSeekAt = 0L
        seek((durationMs * share).toLong(), SeekParameters.CLOSEST_SYNC)
        seeks.end()
        remember()
    }

    fun startOver() {
        resumed = false
        pendingSeek = null
        exo?.setSeekParameters(SeekParameters.EXACT)
        exo?.seekTo(0L)
        positionMs = 0L
        if (phase is Phase.Ended) resumeFromEnd()
        play()
    }

    /**
     * Fifty quick skips must not become fifty seeks: each would throw away what the one before had
     * begun to fetch. One goes at once, the rest collapse into the last ([tick] sends it).
     */
    private fun seek(target: Long, loosely: SeekParameters) {
        val now = SystemClock.uptimeMillis()
        positionMs = target
        exo?.setSeekParameters(if (prefs.value.preciseSeeking) SeekParameters.EXACT else loosely)
        if (now - lastSeekAt < SEEK_EVERY_MS) {
            pendingSeek = target
        } else {
            lastSeekAt = now
            pendingSeek = null
            exo?.seekTo(target)
        }
    }

    fun changeSpeed(value: Float) {
        speed = value
        exo?.setPlaybackSpeed(value)
    }

    fun changeLoop(value: Loop) {
        loop = value
        applyLoop()
    }

    /** The player repeats songs itself. A film is always alone in it, so there this class does it. */
    private fun applyLoop() {
        exo?.repeatMode = when {
            isFilm -> Player.REPEAT_MODE_OFF
            loop == Loop.ONE -> Player.REPEAT_MODE_ONE
            loop == Loop.ALL -> Player.REPEAT_MODE_ALL
            else -> Player.REPEAT_MODE_OFF
        }
    }

    /** A, then B, then neither. */
    fun markRepeat() {
        val here = positionMs
        when {
            repeatFrom == null -> repeatFrom = here
            repeatTo == null && here > (repeatFrom ?: 0L) + 1_000L -> repeatTo = here
            else -> {
                repeatFrom = null
                repeatTo = null
            }
        }
    }

    // ── From one to the next ────────────────────────────────────────────────────────────────

    private fun nextIndex(): Int? = when {
        index + 1 < line.size -> index + 1
        loop == Loop.ALL && line.isNotEmpty() -> 0
        else -> null
    }

    val nextUp: PlayableEntry? get() = nextIndex()?.let(line::getOrNull)

    fun next() {
        if (!isFilm) return player.next()
        nextIndex()?.let { open(line, it) }
    }

    /** Back to the start; pressed again near the start, the one before. */
    fun previous() {
        when {
            !isFilm -> player.previous()
            positionMs > BACK_TO_START_AFTER_MS || index == 0 -> startOver()
            else -> open(line, index - 1)
        }
    }

    fun goTo(at: Int) {
        if (at !in line.indices) return
        if (isFilm) open(line, at) else player.state.value.queue.getOrNull(at)?.let { player.skipTo(it.uid) }
    }

    private fun ended() {
        if (phase != Phase.Watching || !ours()) return
        remember(finished = true)
        if (loop == Loop.ONE) {
            exo?.seekTo(0L)
            exo?.play()
            return
        }
        if (!isFilm) {
            phase = Phase.Ended(null, null)
            return
        }
        val next = nextUp
        val soon = next != null && prefs.value.autoNext
        phase = Phase.Ended(next, if (soon) Tuning.NEXT_IN_SECONDS else null)
        if (!soon) return
        countdown = scope.launch {
            var left = Tuning.NEXT_IN_SECONDS
            while (left > 0) {
                phase = Phase.Ended(next, left)
                delay(1_000)
                // Nobody is there to stop it while the headset is off.
                if (interruptions.isEmpty()) left--
            }
            next()
        }
    }

    /** "Stay": no countdown, but the next one is still one press away. */
    fun stay() {
        countdown?.cancel()
        (phase as? Phase.Ended)?.let { phase = it.copy(secondsLeft = null) }
    }

    fun again() {
        countdown?.cancel()
        if (phase !is Phase.Ended) return
        exo?.seekTo(0L)
        resumeFromEnd()
        exo?.play()
    }

    private fun resumeFromEnd() {
        countdown?.cancel()
        phase = Phase.Watching
    }

    // ── Choices ─────────────────────────────────────────────────────────────────────────────

    /** Null goes back to what was detected. Applies at once, on a new screen, without stopping. */
    fun chooseFormat(chosen: FilmFormat?, withOneEye: Boolean = false) {
        val film = entry ?: return
        val now = chosen ?: guess.format
        val eye = withOneEye && now.is3d
        films.update(film.recordKey) { it.copy(format = chosen, oneEye = eye) }
        unsure = false
        if (now == format && eye == oneEye) return
        format = now
        oneEye = eye
        makeScreen()
    }

    fun keepGuess() {
        unsure = false
        entry?.let { film -> films.update(film.recordKey) { it.copy(format = format) } }
    }

    /** Remembers how this film is shown: size, seat, scene, shape. */
    fun remember(change: (FilmMemory) -> FilmMemory) {
        entry?.takeIf { isFilm }?.let { films.update(it.recordKey, change) }
    }

    fun chooseAudio(track: Track) {
        select(track)
        remember { it.copy(audioTrack = track.label) }
    }

    /** Null turns captions off. */
    fun chooseCaptions(track: Track?) {
        val current = exo ?: return
        if (track == null) {
            current.trackSelectionParameters = current.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            captions = Captions()
        } else {
            select(track)
        }
        remember { it.copy(captionTrack = track?.label ?: FilmMemory.CAPTIONS_OFF) }
        prefs.update { it.copy(captionsOn = track != null) }
    }

    private fun select(track: Track) {
        val current = exo ?: return
        current.trackSelectionParameters = current.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(track.group.type, false)
            .setOverrideForType(TrackSelectionOverride(track.group.mediaTrackGroup, track.index))
            .build()
    }

    private fun chooseRememberedTracks() {
        val remembered = memory
        audio.firstOrNull { it.label == remembered?.audioTrack && !it.selected && it.playable }?.let(::select)
        val wantedCaption = remembered?.captionTrack
        val track = when {
            wantedCaption == FilmMemory.CAPTIONS_OFF -> null
            wantedCaption != null -> captionTracks.firstOrNull { it.label == wantedCaption }
            prefs.value.captionsOn -> {
                val language = Locale.getDefault().displayLanguage
                captionTracks.firstOrNull { it.label.startsWith(language, ignoreCase = true) } ?: captionTracks.firstOrNull()
            }
            else -> null
        }
        track?.takeIf { it.playable }?.let(::select)
    }

    // ── Sound ───────────────────────────────────────────────────────────────────────────────

    private fun applySound(wanted: ViewingPrefs) {
        val current = exo ?: return
        current.volume = (wanted.volume / 100f).coerceIn(0f, 1f)
        val boost = (wanted.volume - 100).coerceIn(0, ViewingPrefs.MAX_VOLUME - 100)
        val session = current.audioSessionId
        if (boost == 0) {
            runCatching { enhancer?.enabled = false }
            return
        }
        if (session == C.AUDIO_SESSION_ID_UNSET) return
        if (enhancer == null || enhancerFor != session) {
            releaseEnhancer()
            enhancer = runCatching { LoudnessEnhancer(session) }
                .onFailure { Timber.w(it, "sound cannot be boosted on this headset") }
                .getOrNull()
            enhancerFor = session
        }
        runCatching {
            // 50 steps to nine decibels, limited rather than clipped by the effect itself.
            enhancer?.setTargetGain(boost * 18)
            enhancer?.enabled = true
        }
    }

    private fun releaseEnhancer() {
        runCatching { enhancer?.release() }
        enhancer = null
        enhancerFor = 0
    }

    private fun describeSound() {
        val current = exo ?: return
        val session = current.audioSessionId
        val channels = current.audioFormat?.channelCount?.takeIf { it > 0 } ?: 2
        sound = if (session == C.AUDIO_SESSION_ID_UNSET) null else Sound(session, channels)
    }

    // ── Every frame ─────────────────────────────────────────────────────────────────────────

    fun tick(now: Long) {
        val current = exo ?: return
        if (!open) return
        // Read, not listened for: a change of film can leave these as they were, and then nothing is told.
        if (playing != current.isPlaying) playing = current.isPlaying
        if (wanted != current.playWhenReady) wanted = current.playWhenReady

        // The player tells about tracks once; if that came before we were listening, ask.
        if (isFilm && !judged && phase is Phase.Opening && ours() && !current.currentTracks.isEmpty) tracksKnown(current.currentTracks)
        if (frameAwaited && now > frameDue && current.playbackState == Player.STATE_READY) {
            Timber.w("no first frame was reported; starting anyway")
            frameArrived()
        }
        pendingSeek?.let { target ->
            if (now - lastSeekAt >= SEEK_EVERY_MS) {
                pendingSeek = null
                lastSeekAt = now
                current.seekTo(target)
            }
        }

        val dry = current.playbackState == Player.STATE_BUFFERING && phase == Phase.Watching
        if (!dry) waitingSince = 0L else if (waitingSince == 0L) waitingSince = now
        val waitingNow = dry && now - waitingSince > Tuning.RING_AFTER
        if (waiting != waitingNow) waiting = waitingNow
        if (resumed && resumedUntil != 0L && now > resumedUntil) {
            resumed = false
            resumedUntil = 0L
        }

        if (phase != Phase.Watching || now - lastPositionAt < POSITION_EVERY_MS) return
        lastPositionAt = now
        if (pendingSeek == null) positionMs = current.currentPosition.coerceAtLeast(0L)
        bufferedMs = current.bufferedPosition.coerceAtLeast(0L)
        if (isFilm) current.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let { durationMs = it }
        val to = repeatTo
        if (to != null && positionMs >= to) current.seekTo(repeatFrom ?: 0L)
        if (playing && now - lastSavedAt > SAVE_EVERY_MS) {
            lastSavedAt = now
            remember()
        }
        if (playing && isFilm && !stillTaken && positionMs > stillAt()) takeStill()
    }

    /** Past the titles, if it is long enough to have any. */
    private fun stillAt(): Long = (durationMs / 8).coerceIn(10_000L, 150_000L)

    /** A film with no picture of its own gets one from itself. */
    private fun takeStill() {
        val film = entry ?: return
        stillTaken = true
        if (artwork.find(film.recordKey) != null) return
        screen?.still { still ->
            if (still == null) {
                // Too dark or too plain. Try again further on.
                scope.launch {
                    delay(STILL_AGAIN_MS)
                    if (entry?.recordKey == film.recordKey) stillTaken = false
                }
            } else {
                scope.launch { artwork.offer(film.recordKey, still) }
            }
        }
    }

    private fun remember(finished: Boolean = false) {
        val film = entry ?: return
        if (!isFilm || !begun) return
        val here = positionMs
        val length = durationMs
        films.update(film.recordKey) { before ->
            before.copy(
                positionMs = if (finished) 0L else here,
                durationMs = if (length > 0) length else before.durationMs,
                watched = when {
                    finished -> true
                    // Dipping into something already seen does not un-see it.
                    here < ResumeRule.WORTH_RESUMING_MS -> before.watched
                    else -> ResumeRule.isWatched(here, length)
                },
            )
        }
    }

    fun stop() {
        remember()
        films.saveNow()
        countdown?.cancel()
        networkWatch?.cancel()
        exo?.run {
            removeListener(listener)
            clearVideoSurface()
            stop()
            clearMediaItems()
        }
        releaseEnhancer()
        exo = null
        player.disconnect()
    }

    private fun keyIsHere(): Boolean = wallet.activeIdentity.value?.connector == WalletSessionImpl.DEVICE_CONNECTOR

    private companion object {
        const val POSITION_EVERY_MS = 100L
        const val SAVE_EVERY_MS = 5_000L
        const val SEEK_EVERY_MS = 140L
        const val BACK_TO_START_AFTER_MS = 5_000L
        const val NETWORK_SETTLES_MS = 1_500L
        const val STILL_AGAIN_MS = 60_000L
    }
}
