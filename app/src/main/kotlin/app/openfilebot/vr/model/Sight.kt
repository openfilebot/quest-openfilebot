package app.openfilebot.vr.model

import app.openfilebot.vr.Tuning
import app.openfilebot.vr.viewing.AspectChoice
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.Hall
import app.openfilebot.vr.viewing.SceneKind
import app.openfilebot.vr.viewing.Seat
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.viewing.ViewingPrefsStore
import app.openfilebot.vr.watch.WatchSession

/**
 * How the film on show is to be seen: what was chosen for it, and for anything not chosen, what is
 * usual. One value, so the scene, the menus and the readouts cannot disagree about it.
 */
data class Sight(
    val scene: SceneKind,
    val seat: Seat,
    val sizePercent: Int,
    val curved: Boolean,
    val masked: Boolean,
    val aspect: AspectChoice,
    val zoomPercent: Int,
) {
    companion object {
        fun of(memory: FilmMemory?, prefs: ViewingPrefs) = Sight(
            scene = memory?.scene ?: prefs.scene,
            seat = memory?.seat ?: prefs.seat,
            sizePercent = (memory?.sizePercent ?: 100),
            curved = memory?.curved ?: prefs.curved,
            masked = prefs.masked,
            aspect = memory?.aspect ?: AspectChoice.AS_FILMED,
            zoomPercent = memory?.zoomPercent ?: 100,
        )

        fun of(session: WatchSession, prefs: ViewingPrefsStore): Sight =
            of(session.memory.takeIf { session.isFilm }, prefs.value)

        /** The largest a picture may be: what the hall has room for, or what a neck has. */
        fun largest(scene: SceneKind, seat: Seat): Int = when (scene) {
            SceneKind.CINEMA -> room(Hall.CINEMA)
            SceneKind.GRAND -> room(Hall.GRAND)
            SceneKind.MOON -> 150
            SceneKind.VOID -> (100f * wide(Tuning.WIDEST_DEGREES) / wide(seat.screenDegrees)).toInt().coerceAtMost(Tuning.LARGEST_PERCENT)
        }

        /** It grows upwards from where its foot is, until it meets the ceiling. */
        private fun room(hall: Hall): Int = (100f * (1f + (hall.above - 0.25f) / hall.screen.height)).toInt()

        private fun wide(degrees: Float): Float = kotlin.math.tan(Math.toRadians(degrees / 2.0)).toFloat()
    }
}
