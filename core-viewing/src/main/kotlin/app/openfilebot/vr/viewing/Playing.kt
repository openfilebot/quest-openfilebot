package app.openfilebot.vr.viewing

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Meta's published decode maximums at 60 frames a second (requirements §6). Above them a film
 * stutters, and it is kinder to say so first.
 */
object DecodeLimits {

    data class Verdict(val fits: Boolean, val limit: String)

    fun check(format: FilmFormat, width: Int, height: Int, fps: Float): Verdict {
        val (maxWidth, maxHeight) = when (format.projection) {
            Projection.DOME_180, Projection.FISHEYE -> if (format.is3d) 8192 to 4096 else 5760 to 5760
            Projection.SPHERE_360 -> if (format.is3d) 5760 to 5760 else 8192 to 4096
            Projection.FLAT -> 8192 to 4320
        }
        val limit = "$maxWidth × $maxHeight at 60 fps"
        if (width <= 0 || height <= 0) return Verdict(true, limit)
        val rate = if (fps.isFinite() && fps > 0f) fps else 30f
        // The two square-ish shapes hold the same pixels to within 1%, so compare areas, not sides.
        val largest = maxWidth.toLong() * maxHeight * SLACK
        val pixels = (width.toLong() * height).toDouble()
        val fits = maxOf(width, height) <= LONGEST_SIDE && pixels <= largest && pixels * rate <= largest * 60
        return Verdict(fits, limit)
    }

    private const val LONGEST_SIDE = 8192
    private const val SLACK = 1.02
}

/** Which display rate shows every frame of a film for the same time (requirements §6). */
object FrameRateMatch {

    val QUEST_RATES = listOf(72f, 80f, 90f, 120f)

    /**
     * The lowest rate that is a whole multiple of [fps]; lowest because heat and battery follow the
     * rate. When none is, the one that comes nearest. Null when the frame rate is not known.
     */
    fun best(fps: Float, rates: List<Float> = QUEST_RATES): Float? {
        if (!fps.isFinite() || fps < 5f || rates.isEmpty()) return null
        val least = rates.minOf { unevenness(it, fps) }
        return rates.sorted().first { unevenness(it, fps) <= least + SAME }
    }

    /** How far each frame's time on screen is from even. 23.976 on 72 is 0.001: nobody can see it. */
    internal fun unevenness(rate: Float, fps: Float): Float {
        val times = rate / fps
        val whole = times.roundToInt().coerceAtLeast(1)
        return abs(times - whole) / whole
    }

    /** Closer together than this counts as a tie. */
    private const val SAME = 0.005f
}

/**
 * Skips that add up. Each press while a run is open moves the target on from where the run is, not
 * from where the player has got to, so ten quick presses are always ten steps.
 */
class SeekRun(private val openForMs: Long = 1_000L) {

    data class Step(val targetMs: Long, val offsetMs: Long)

    private var startMs = 0L
    private var offsetMs = 0L
    private var lastPressAt: Long? = null

    fun press(nowMs: Long, positionMs: Long, durationMs: Long?, stepMs: Long): Step {
        val last = lastPressAt
        if (last == null || nowMs - last > openForMs) {
            startMs = positionMs.coerceAtLeast(0L)
            offsetMs = 0L
        }
        lastPressAt = nowMs
        val end = durationMs?.takeIf { it > 0 }?.let { (it - END_MARGIN_MS).coerceAtLeast(0L) } ?: Long.MAX_VALUE
        val target = (startMs + offsetMs + stepMs).coerceIn(0L, end)
        offsetMs = target - startMs
        return Step(target, offsetMs)
    }

    fun end() {
        lastPressAt = null
    }

    private companion object {
        /** Skipping to the very end would finish the film; stop a breath short of it. */
        const val END_MARGIN_MS = 1_000L
    }
}

/** Where a film starts (requirements §3): three seconds early, and from the top once it was seen. */
object ResumeRule {
    const val REWIND_MS = 3_000L
    const val WORTH_RESUMING_MS = 15_000L
    const val WATCHED_PERCENT = 95

    fun isWatched(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs * 100 >= durationMs * WATCHED_PERCENT

    /** Null when the film should start from the beginning. */
    fun startAt(memory: FilmMemory?): Long? {
        if (memory == null || memory.watched) return null
        if (memory.positionMs < WORTH_RESUMING_MS || isWatched(memory.positionMs, memory.durationMs)) return null
        return memory.positionMs - REWIND_MS
    }

    /** Minutes left, for the line under a picture. Null when it was not started or is finished. */
    fun minutesLeft(memory: FilmMemory?): Int? {
        if (memory == null || memory.durationMs <= 0 || startAt(memory) == null) return null
        return ((memory.durationMs - memory.positionMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
    }
}
