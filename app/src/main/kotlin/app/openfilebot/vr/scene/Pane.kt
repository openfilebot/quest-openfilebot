package app.openfilebot.vr.scene

import androidx.annotation.IdRes
import app.openfilebot.vr.R
import app.openfilebot.vr.viewing.Size2
import app.openfilebot.vr.viewing.Sizes

/**
 * Every surface there is, and where it lives when nothing says otherwise. Angles are from "forward":
 * right and up are positive.
 *
 * @property wide degrees across, @property tall degrees high: with the degree rule these also fix how
 * many dp fit on it.
 * @property bent wraps around the viewer, so its edges are as far away as its middle.
 * @property scrolls takes the thumbstick for itself while the ray is on it.
 */
enum class Pane(
    @param:IdRes val panelId: Int,
    val yaw: Float,
    val pitch: Float,
    val distance: Float,
    val wide: Float,
    val tall: Float,
    val bent: Boolean = false,
    val pressable: Boolean = true,
    val scrolls: Boolean = false,
) {
    // Home. The three wings leave two degrees between them, which reads as a gap, not a seam.
    CHANNELS(R.id.pane_channels, yaw = -31.5f, pitch = 1f, distance = 1.6f, wide = 15f, tall = 30f, bent = true, scrolls = true),
    WALL(R.id.pane_wall, yaw = 0f, pitch = 1f, distance = 1.6f, wide = 44f, tall = 30f, bent = true, scrolls = true),
    YOURS(R.id.pane_yours, yaw = 34f, pitch = 1f, distance = 1.6f, wide = 20f, tall = 30f, bent = true, scrolls = true),
    DOCK(R.id.pane_dock, yaw = 0f, pitch = -18.5f, distance = 1.5f, wide = 38f, tall = 6f),

    /** One thing at a time, nearer than anything it covers. */
    CARD(R.id.pane_card, yaw = 0f, pitch = -1f, distance = 1.25f, wide = 46f, tall = 31f, scrolls = true),

    // The theatre.
    /** What the film itself has to say: opening, needs your phone, too big, failed, next. */
    MARQUEE(R.id.pane_marquee, yaw = 0f, pitch = -1f, distance = 4f, wide = 40f, tall = 20f),
    BAR(R.id.pane_bar, yaw = 0f, pitch = -22f, distance = 1.2f, wide = 42f, tall = 18f),
    MENU(R.id.pane_menu, yaw = 0f, pitch = -1.5f, distance = 1.12f, wide = 24f, tall = 22f, scrolls = true),
    LINE_UP(R.id.pane_line_up, yaw = 0f, pitch = 1f, distance = 1.3f, wide = 44f, tall = 26f, scrolls = true),
    READOUT(R.id.pane_readout, yaw = 0f, pitch = -14f, distance = 3f, wide = 26f, tall = 8f, pressable = false),
    CAPTIONS(R.id.pane_captions, yaw = 0f, pitch = -14f, distance = 3f, wide = 52f, tall = 14f, pressable = false),

    /** The sign-in code, fixed to the lenses so a phone can read it through one of them. */
    LENS(R.id.pane_lens, yaw = 0f, pitch = 0f, distance = 0.9f, wide = 38f, tall = 38f, pressable = false),
    ;

    /** Metres. */
    val size: Size2 = Size2(
        width = if (bent) Sizes.arcWidth(wide, distance) else Sizes.flatWidth(wide, distance),
        height = Sizes.flatWidth(tall, distance),
    )

    val dpPerMeter: Float = Sizes.dpPerMeter(distance)
}
