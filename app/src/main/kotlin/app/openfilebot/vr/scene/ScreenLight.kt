package app.openfilebot.vr.scene

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.PixelCopy
import android.view.Surface
import app.openfilebot.vr.viewing.Rgb
import app.openfilebot.vr.viewing.RoomLight
import app.openfilebot.vr.viewing.Stereo
import timber.log.Timber
import kotlin.math.sqrt

/**
 * What colour the film is right now: left, middle and right.
 *
 * The film goes straight to the compositor and no shader ever sees it. So a few
 * times a second the headset is asked for a copy of the last frame, scaled down to the size of a
 * stamp, and three averages of that light the room. If it says no three times running, it is not
 * asked again, and the room keeps a steady dim glow.
 */
class ScreenLight {
    private val thread = HandlerThread("screen-light").apply { start() }
    private val worker = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private val stamp = Bitmap.createBitmap(STAMP_WIDTH, STAMP_HEIGHT, Bitmap.Config.ARGB_8888)
    private var busy = false
    private var refusals = 0
    private var zeroReads = 0

    /** Main thread only, like everything here that is not the copy itself. */
    var zones: List<Rgb> = DARK
        private set

    val refused: Boolean get() = refusals >= GIVE_UP_AFTER

    /** Asks for the colours of whatever was last drawn to [surface]. The answer lands in [zones]. */
    fun look(surface: Surface, stereo: Stereo) {
        if (busy || refused) return
        busy = true
        copy(surface, stamp) { ok ->
            val found = if (ok) average(stamp, stereo) else null
            main.post {
                busy = false
                if (found != null) {
                    refusals = 0
                    val empty = found.all { it.r < 0.002f && it.g < 0.002f && it.b < 0.002f }
                    val lit = zones.any { it.r > 0.02f || it.g > 0.02f || it.b > 0.02f }
                    if (empty && lit && ++zeroReads < 2) return@post
                    if (!empty) zeroReads = 0
                    zones = found
                } else if (++refusals == GIVE_UP_AFTER) {
                    Timber.i("the film's colours cannot be read here; the room keeps a steady glow")
                    zones = GLOW
                }
            }
        }
    }

    fun dark() {
        zeroReads = 0
        zones = if (refused) GLOW else DARK
    }

    /**
     * A still from the film, one eye of it, to stand for it on the wall. Null when there is none, or
     * when the frame is so dark or so even that it would say nothing.
     */
    fun still(surface: Surface, stereo: Stereo, width: Int, height: Int, onDone: (Bitmap?) -> Unit) {
        if (refused || width <= 0 || height <= 0) return onDone(null)
        val scale = STILL_WIDTH.toFloat() / width
        val whole = Bitmap.createBitmap(
            STILL_WIDTH * (if (stereo == Stereo.SIDE_BY_SIDE) 2 else 1),
            (height * scale).toInt().coerceIn(16, 1600) * (if (stereo == Stereo.TOP_BOTTOM) 2 else 1),
            Bitmap.Config.ARGB_8888,
        )
        copy(surface, whole) { ok ->
            val still = if (ok) oneEye(whole, stereo).takeIf(::saysSomething) else null
            main.post { onDone(still) }
        }
    }

    private fun copy(surface: Surface, into: Bitmap, onDone: (Boolean) -> Unit) {
        val asked = runCatching {
            check(surface.isValid) { "the screen is gone" }
            PixelCopy.request(surface, into, { result -> onDone(result == PixelCopy.SUCCESS) }, worker)
        }
        if (asked.isFailure) worker.post { onDone(false) }
    }

    /** Averages light, not numbers: squaring first keeps a small bright lamp from vanishing. */
    private fun average(bitmap: Bitmap, stereo: Stereo): List<Rgb> {
        val columns = if (stereo == Stereo.SIDE_BY_SIDE) bitmap.width / 2 else bitmap.width
        val rows = if (stereo == Stereo.TOP_BOTTOM) bitmap.height / 2 else bitmap.height
        return List(RoomLight.ZONES) { zone ->
            val from = columns * zone / RoomLight.ZONES
            val until = (columns * (zone + 1) / RoomLight.ZONES).coerceAtLeast(from + 1)
            var r = 0f
            var g = 0f
            var b = 0f
            for (y in 0 until rows) for (x in from until until) {
                val pixel = bitmap.getPixel(x, y)
                val red = Color.red(pixel) / 255f
                val green = Color.green(pixel) / 255f
                val blue = Color.blue(pixel) / 255f
                r += red * red
                g += green * green
                b += blue * blue
            }
            val count = (rows * (until - from)).coerceAtLeast(1)
            Rgb(sqrt(r / count), sqrt(g / count), sqrt(b / count))
        }
    }

    private fun oneEye(bitmap: Bitmap, stereo: Stereo): Bitmap = when (stereo) {
        Stereo.MONO -> bitmap
        Stereo.SIDE_BY_SIDE -> Bitmap.createBitmap(bitmap, 0, 0, bitmap.width / 2, bitmap.height)
        Stereo.TOP_BOTTOM -> Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height / 2)
    }

    private fun saysSomething(bitmap: Bitmap): Boolean {
        var sum = 0f
        var squares = 0f
        var count = 0
        for (y in 0 until bitmap.height step 9) for (x in 0 until bitmap.width step 9) {
            val pixel = bitmap.getPixel(x, y)
            val level = (Color.red(pixel) * 0.3f + Color.green(pixel) * 0.59f + Color.blue(pixel) * 0.11f) / 255f
            sum += level
            squares += level * level
            count++
        }
        if (count == 0) return false
        val mean = sum / count
        return mean > 0.09f && squares / count - mean * mean > 0.003f
    }

    fun close() {
        worker.removeCallbacksAndMessages(null)
        thread.quitSafely()
    }

    private companion object {
        const val STAMP_WIDTH = 36
        const val STAMP_HEIGHT = 18
        const val STILL_WIDTH = 640
        const val GIVE_UP_AFTER = 3
        val DARK = List(RoomLight.ZONES) { Rgb.BLACK }
        val GLOW = List(RoomLight.ZONES) { Rgb(0.13f, 0.14f, 0.18f) }
    }
}
