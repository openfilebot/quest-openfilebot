package app.openfilebot.vr.model

import app.openfilebot.vr.Tuning
import app.openfilebot.vr.viewing.AspectChoice
import app.openfilebot.vr.viewing.FilmMemory
import app.openfilebot.vr.viewing.Seat
import app.openfilebot.vr.viewing.Theatre
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.viewing.ViewingPrefsStore
import app.openfilebot.vr.watch.WatchSession

/**
 * How the film on show is to be seen: what was chosen for it, and for anything not chosen, what is
 * usual. One value, so the scene, the menus and the readouts cannot disagree about it.
 */
data class Sight(
    /** A [Theatre.id], or [Theatre.VOID]. */
    val theatre: String,
    val seat: Seat,
    val sizePercent: Int,
    val curved: Boolean,
    val masked: Boolean,
    val aspect: AspectChoice,
    val zoomPercent: Int,
) {
    companion object {
        fun of(memory: FilmMemory?, prefs: ViewingPrefs) = Sight(
            theatre = memory?.theatre ?: prefs.theatre,
            seat = memory?.seat ?: prefs.seat,
            sizePercent = (memory?.sizePercent ?: 100),
            curved = memory?.curved ?: prefs.curved,
            masked = prefs.masked,
            aspect = memory?.aspect ?: AspectChoice.AS_FILMED,
            zoomPercent = memory?.zoomPercent ?: 100,
        )

        fun of(session: WatchSession, prefs: ViewingPrefsStore): Sight =
            of(session.memory.takeIf { session.isFilm }, prefs.value)

        /** The largest a picture may be: what a theatre has room for, or what a neck has. */
        fun largest(theatre: String, seat: Seat): Int = if (theatre != Theatre.VOID) {
            Tuning.LARGEST_IN_A_THEATRE
        } else {
            (100f * wide(Tuning.WIDEST_DEGREES) / wide(seat.screenDegrees)).toInt().coerceAtMost(Tuning.LARGEST_PERCENT)
        }

        private fun wide(degrees: Float): Float = kotlin.math.tan(Math.toRadians(degrees / 2.0)).toFloat()
    }
}
