package app.openfilebot.vr

import app.openfilebot.vr.viewing.Rgb

/**
 * Every number that can only be judged with the headset on. They are starting values: nobody has
 * worn this yet (docs/06-DEVICE-TESTS.md, section H).
 */
object Tuning {

    // ── Fades, in milliseconds ──────────────────────────────────────────────────────────────
    const val PANE_IN = 150f
    const val PANE_OUT = 250f
    const val FILM_FADE = 400f

    /** Half of it out, half back in. */
    const val BLINK_HALF = 120f
    const val LIGHTS_DOWN = 500f
    const val LIGHTS_UP = 300f

    // ── Waiting ─────────────────────────────────────────────────────────────────────────────
    /** A ring that appears at once makes everything feel slow. */
    const val RING_AFTER = 400L
    const val READOUT_FOR = 1_000L
    const val NEXT_IN_SECONDS = 8

    /** "Start over" stays this long after a film resumes. */
    const val RESUMED_BAR_FOR = 5_000L

    /** A first frame that never comes must not mean a film that never starts. */
    const val FIRST_FRAME_WITHIN = 4_000L

    // ── Looking away ────────────────────────────────────────────────────────────────────────
    const val AWAY_DEGREES = 55f
    const val AWAY_FOR = 2_500L

    /** Captions in 180° and 360° stay put until the head has turned this far. */
    const val CAPTIONS_FOLLOW_AFTER = 25f

    // ── The film ────────────────────────────────────────────────────────────────────────────
    const val SCREEN_SHAPE = 16f / 9f

    const val SEAT_STEP = 0.15f

    /** A 180° or 360° picture sits this far away: far enough that moving your head changes nothing. */
    const val SPHERE_RADIUS = 60f

    /** Widest a picture may be. Beyond this the edges can only be seen by turning your head. */
    const val WIDEST_DEGREES = 100f
    const val SMALLEST_PERCENT = 40
    const val LARGEST_PERCENT = 180

    /** A proscenium is not much wider than its screen. */
    const val LARGEST_IN_A_THEATRE = 120
    const val SIZE_STEP = 4

    /** Captions, readouts and messages float this much nearer than the film, so they never sit inside it. */
    const val NEARER_THAN_FILM = 0.92f

    // ── Light ───────────────────────────────────────────────────────────────────────────────
    /** How bright a theatre is with its house lights right down, against how it was made. */
    const val DARKEST = 0.08f

    /** What is left of the house lights while a film plays: just enough to know where you are. */
    const val HOUSE_WHILE_PLAYING = 0.05f
    const val HOUSE_WHILE_OPENING = 0.12f

    /** How much of the film's colour a theatre takes on. */
    const val FILM_GAIN = 0.5f
    const val LIGHT_SAMPLES_PER_SECOND = 8

    /** How quickly each smoothing stage of the theatre follows the film. */
    const val LIGHT_FOLLOW = 220f

    // ── Hands ───────────────────────────────────────────────────────────────────────────────
    /** A drag moves the picture this much further than the hand. */
    const val DRAG_GAIN = 1.4f
    const val HAND_DRAG_GAIN = 2.2f

    /** Following the head: how long it takes to catch up. */
    const val FOLLOW_MS = 420f
    const val FOLLOW_AFTER = 4f
}
