package app.openfilebot.vr.watch

import android.graphics.Bitmap
import androidx.media3.common.Tracks
import app.ipfsmedia.core.library.PlayableEntry

/**
 * Where watching stands. One explicit state for every kind of screen (requirements §15); whether it
 * is playing, paused or waiting for bytes is beside it, because those change without the state
 * changing.
 */
sealed interface Phase {
    /** Nothing is open. */
    data object Idle : Phase

    /** On its way. [doing] is what it is waiting for, once that is worth saying. */
    data class Opening(val doing: String?) : Phase

    /**
     * The key for this needs one signature, and the wallet is on a phone. Nothing has been sent to it
     * yet: a request nobody explained is how people learn to sign blind.
     */
    data object NeedsPhone : Phase

    /** More than this headset can decode smoothly. Said before it stutters, not after. */
    data class TooBig(val film: String, val limit: String) : Phase

    data object Watching : Phase

    /** @property secondsLeft null when nothing is about to happen by itself. */
    data class Ended(val next: PlayableEntry?, val secondsLeft: Int?) : Phase

    data class Failed(val what: String, val todo: String?, val canRetry: Boolean, val waitingForNetwork: Boolean = false) : Phase
}

/** The film's own numbers. */
data class Picture(val width: Int, val height: Int, val pixelRatio: Float, val fps: Float)

/** One sound track or one set of captions. */
data class Track(
    val label: String,
    val detail: String?,
    val group: Tracks.Group,
    val index: Int,
    val selected: Boolean,
    /** False when nothing here can decode it: shown, and said, rather than silently missing. */
    val playable: Boolean,
)

/** What the captions say right now. */
data class Captions(val lines: List<String> = emptyList(), val pictures: List<CaptionPicture> = emptyList()) {
    val isEmpty: Boolean get() = lines.isEmpty() && pictures.isEmpty()
}

/** Captions that are drawings, as on discs. Places and sizes are shares of the picture. */
data class CaptionPicture(val bitmap: Bitmap, val left: Float, val top: Float, val width: Float, val height: Float)

enum class Loop(val label: String) { OFF("Off"), ONE("This one"), ALL("Whole list") }
