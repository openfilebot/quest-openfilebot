package app.openfilebot.vr.viewing

import org.json.JSONObject

enum class CaptionSize(val label: String, val scale: Float) {
    SMALL("Small", 0.8f), MEDIUM("Medium", 1f), LARGE("Large", 1.25f), HUGE("Very large", 1.6f)
}

/** How long the bar stays once your hand has left it. */
enum class BarStays(val label: String, val ms: Long?) {
    BRIEFLY("3 seconds", 3_000L), LONGER("8 seconds", 8_000L), UNTIL_DISMISSED("Until I close it", null)
}

/** Choices that hold for every film, whoever is watching. */
data class ViewingPrefs(
    /** A [Theatre.id], or [Theatre.VOID]. */
    val theatre: String = Theatre.BUNDLED.first().id,
    val seat: Seat = Seat.MIDDLE,
    /** Steps of 15 cm. */
    val seatHeight: Int = 0,
    val curved: Boolean = false,
    /** Shrinks the black screen to the picture. */
    val masked: Boolean = false,
    val screenLight: Int = 60,
    val houseLight: Int = 80,

    val continuePlayback: Boolean = true,
    val autoNext: Boolean = true,
    val preciseSeeking: Boolean = false,
    val skipSeconds: Int = 5,

    val captionsOn: Boolean = false,
    val captionSize: CaptionSize = CaptionSize.MEDIUM,
    /** 0 lowest to 3. */
    val captionHeight: Int = 0,

    /** 0 to 150. Above 100 the sound is boosted. */
    val volume: Int = 100,
    val soundFromScreen: Boolean = true,

    /** 0 = match the film. */
    val refreshRate: Int = 0,
    val brightness: Int = 100,
    val contrast: Int = 100,

    val stickChangesVolume: Boolean = false,
    val barStays: BarStays = BarStays.BRIEFLY,
    val stayWithMe: Boolean = false,
    val clickSounds: Boolean = true,

    /** See your own room at home, and in Void. */
    val roomVisible: Boolean = true,
    /** How much of the room is dimmed away, 0 to 100. */
    val roomDim: Int = 55,

    val guideSeen: Boolean = false,
) {
    companion object {
        val SKIP_CHOICES = listOf(5, 10, 15, 30)
        val RATE_CHOICES = listOf(0, 72, 80, 90, 120)
        const val MAX_VOLUME = 150
    }
}

object ViewingPrefsCodec {

    fun encode(p: ViewingPrefs): String = JSONObject()
        .put("theatre", p.theatre).put("seat", p.seat.name).put("seatHeight", p.seatHeight)
        .put("curved", p.curved).put("masked", p.masked)
        .put("screenLight", p.screenLight).put("houseLight", p.houseLight)
        .put("continue", p.continuePlayback).put("autoNext", p.autoNext)
        .put("precise", p.preciseSeeking).put("skip", p.skipSeconds)
        .put("captionsOn", p.captionsOn).put("captionSize", p.captionSize.name).put("captionHeight", p.captionHeight)
        .put("volume", p.volume).put("fromScreen", p.soundFromScreen)
        .put("rate", p.refreshRate).put("brightness", p.brightness).put("contrast", p.contrast)
        .put("stickVolume", p.stickChangesVolume).put("barStays", p.barStays.name)
        .put("stayWithMe", p.stayWithMe).put("clicks", p.clickSounds)
        .put("roomVisible", p.roomVisible).put("roomDim", p.roomDim)
        .put("guideSeen", p.guideSeen)
        .toString()

    /** Missing or strange values fall back to the default, one by one. */
    fun decode(text: String?): ViewingPrefs {
        val d = ViewingPrefs()
        val o = text?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return d
        return ViewingPrefs(
            theatre = o.optString("theatre").ifEmpty { d.theatre },
            seat = named(o, "seat", d.seat),
            seatHeight = o.optInt("seatHeight", d.seatHeight).coerceIn(-3, 4),
            curved = o.optBoolean("curved", d.curved),
            masked = o.optBoolean("masked", d.masked),
            screenLight = percent(o, "screenLight", d.screenLight),
            houseLight = percent(o, "houseLight", d.houseLight),
            continuePlayback = o.optBoolean("continue", d.continuePlayback),
            autoNext = o.optBoolean("autoNext", d.autoNext),
            preciseSeeking = o.optBoolean("precise", d.preciseSeeking),
            skipSeconds = o.optInt("skip", d.skipSeconds).takeIf { it in ViewingPrefs.SKIP_CHOICES } ?: d.skipSeconds,
            captionsOn = o.optBoolean("captionsOn", d.captionsOn),
            captionSize = named(o, "captionSize", d.captionSize),
            captionHeight = o.optInt("captionHeight", d.captionHeight).coerceIn(0, 3),
            volume = o.optInt("volume", d.volume).coerceIn(0, ViewingPrefs.MAX_VOLUME),
            soundFromScreen = o.optBoolean("fromScreen", d.soundFromScreen),
            refreshRate = o.optInt("rate", d.refreshRate).takeIf { it in ViewingPrefs.RATE_CHOICES } ?: d.refreshRate,
            brightness = o.optInt("brightness", d.brightness).coerceIn(50, 150),
            contrast = o.optInt("contrast", d.contrast).coerceIn(50, 150),
            stickChangesVolume = o.optBoolean("stickVolume", d.stickChangesVolume),
            barStays = named(o, "barStays", d.barStays),
            stayWithMe = o.optBoolean("stayWithMe", d.stayWithMe),
            clickSounds = o.optBoolean("clicks", d.clickSounds),
            roomVisible = o.optBoolean("roomVisible", d.roomVisible),
            roomDim = percent(o, "roomDim", d.roomDim),
            guideSeen = o.optBoolean("guideSeen", d.guideSeen),
        )
    }

    private fun percent(o: JSONObject, field: String, default: Int): Int = o.optInt(field, default).coerceIn(0, 100)

    private inline fun <reified T : Enum<T>> named(o: JSONObject, field: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == o.optString(field) } ?: default
}
