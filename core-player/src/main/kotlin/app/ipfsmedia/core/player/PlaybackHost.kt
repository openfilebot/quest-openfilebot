package app.ipfsmedia.core.player

import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A handle on the service's player for callers that cannot go through a controller.
 *
 * Upstream has one such caller: the identity cleanup, which has to stop playback and empty the queue
 * *before* it deletes the files being played.
 *
 * This app adds a second: the theatre. It draws the picture itself and needs what a controller does
 * not carry (seek precision, pausing at the end of an item, the audio session, the surface without a
 * trip through the session). Service and theatre are one process and both use the main thread, so
 * [exoPlayer] is the real thing.
 */
@Singleton
class PlaybackHost @Inject constructor() {
    private val _exoPlayer = MutableStateFlow<ExoPlayer?>(null)

    /** The running player, or null while the playback service is not up. Main thread only. */
    val exoPlayer: StateFlow<ExoPlayer?> = _exoPlayer.asStateFlow()

    internal fun attach(player: ExoPlayer) {
        _exoPlayer.value = player
    }

    internal fun detach(player: ExoPlayer) {
        _exoPlayer.compareAndSet(player, null)
    }

    /** Stops playback and empties the queue. Does nothing when the service is not running. */
    suspend fun stopAndClear() {
        withContext(Dispatchers.Main.immediate) {
            _exoPlayer.value?.run {
                stop()
                clearMediaItems()
            }
        }
    }
}
