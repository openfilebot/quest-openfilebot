package app.openfilebot.vr.scene

import com.meta.spatial.core.SystemBase
import timber.log.Timber

/** Calls [onFrame] once a frame, on the main thread, with everything else the SDK does. */
class FrameSystem(private val onFrame: () -> Unit) : SystemBase() {
    private var complaints = 0

    override fun execute() {
        try {
            onFrame()
        } catch (e: Exception) {
            // One surface that cannot be placed is not worth ending somebody's film for.
            if (complaints++ < 20) Timber.e(e, "a frame went wrong")
        }
    }
}
