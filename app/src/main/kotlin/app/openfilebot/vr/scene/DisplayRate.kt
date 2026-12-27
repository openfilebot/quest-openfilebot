package app.openfilebot.vr.scene

import app.openfilebot.vr.viewing.FrameRateMatch
import timber.log.Timber

/**
 * Matches the display to the film, so every frame of it is shown for the same time (requirements
 * §6). The SDK's method for this is looked up by name; when it is not there the headset decides, and
 * Settings says so.
 */
class DisplayRate(vararg owners: Any?) {
    private val request = SdkByName.rateRequest(*owners)
    private val offered = SdkByName.rates(*owners) ?: FrameRateMatch.QUEST_RATES
    private var asked: Float? = null

    val available: Boolean get() = request != null

    /** @param chosen a rate from Settings, or 0 to match the film. @param fps null outside a film. */
    fun set(chosen: Int, fps: Float?) {
        val wanted = when {
            chosen > 0 -> chosen.toFloat()
            fps != null -> FrameRateMatch.best(fps, offered)
            // Home and menus: text is steadiest at 90, and it costs less than 120.
            else -> offered.filter { it <= 90f }.maxOrNull()
        } ?: return
        if (wanted == asked) return
        val api = request ?: return
        if (api.ask(wanted)) {
            asked = wanted
            Timber.i("display asked for %s Hz (film at %s fps)", wanted, fps ?: "none")
        }
    }
}
