package app.openfilebot.vr.scene

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.model.BarMenu
import app.openfilebot.vr.model.CardPage
import app.openfilebot.vr.model.Place
import app.openfilebot.vr.model.Sight
import app.openfilebot.vr.model.Stage
import app.openfilebot.vr.ui.App
import app.openfilebot.vr.viewing.AimMode
import app.openfilebot.vr.viewing.Anchor
import app.openfilebot.vr.viewing.AnchorStyle
import app.openfilebot.vr.viewing.FormatDetector
import app.openfilebot.vr.viewing.Gesture
import app.openfilebot.vr.viewing.Gestures
import app.openfilebot.vr.viewing.Hall
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.Quat
import app.openfilebot.vr.viewing.Rgb
import app.openfilebot.vr.viewing.RoomLight
import app.openfilebot.vr.viewing.Rooms
import app.openfilebot.vr.viewing.SceneKind
import app.openfilebot.vr.viewing.Size2
import app.openfilebot.vr.viewing.Sizes
import app.openfilebot.vr.viewing.TrackingJudge
import app.openfilebot.vr.viewing.Vec3
import app.openfilebot.vr.viewing.ViewingPrefs
import app.openfilebot.vr.viewing.fitInside
import app.openfilebot.vr.viewing.toRadians
import app.openfilebot.vr.watch.Phase
import app.openfilebot.vr.watch.WatchSession
import com.meta.spatial.core.Lut
import com.meta.spatial.core.SpatialInterface
import com.meta.spatial.core.Vector3
import com.meta.spatial.runtime.ReferenceSpace
import com.meta.spatial.runtime.SceneAudioAsset
import com.meta.spatial.spatialaudio.AudioSessionId
import com.meta.spatial.spatialaudio.AudioType
import com.meta.spatial.spatialaudio.SpatialAudioFeature
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.AvatarSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/**
 * The place itself. Every frame it looks at what should be on show and makes it so: which surfaces,
 * where they are, how bright the room is, where the picture hangs.
 *
 * Everything hangs from one [Anchor]: where your head was, and which way was forward, when you last
 * said so. Nothing is placed any other way, so re-centring can leave nothing behind.
 */
class Theater(
    private val activity: AppSystemActivity,
    private val app: App,
    private val rig: PaneRig,
    private val scope: CoroutineScope,
    private val spatialAudio: SpatialAudioFeature,
    /** Handed over because only the activity itself may read it. */
    private val spatial: SpatialInterface,
) : Stage, WatchSession.Screen {

    private val state = app.state
    private val session = app.session
    private val commands = app.commands
    private val prefs: ViewingPrefs get() = app.parts.prefs().value

    private val film = FilmScreen(activity)
    private val rooms = RoomSet(activity)
    private val edge = HoldEdge(activity)
    private val aimMark = AimMark(activity)
    private val screenLight = ScreenLight()
    private val pads = PadReader(activity, rig)
    private val gestures = Gestures()
    private val tracking = TrackingJudge()
    private var rate: DisplayRate? = null
    private var tap: SdkByName.Tap? = null
    private var click: SceneAudioAsset? = null

    // ── Where things are ────────────────────────────────────────────────────────────────────
    private var anchor = Anchor(Vec3(0f, 1.3f, 0f), Quat.IDENTITY)
    private var style = AnchorStyle.EXACT
    private var placed = false

    /** Where you were looking when the controls opened. In a 180° or 360° film, that is where they are. */
    private var controls = anchor

    /** The picture was out of sight when the bar was opened, so the bar came to you instead of to it. */
    private var barCame = false
    private var glance = anchor
    private var captionAnchor = anchor
    private var captionsMoving = false
    private var following = false

    /** How far a picture in a room has been lifted by hand, in metres. */
    private var lift = 0f

    // ── Time ────────────────────────────────────────────────────────────────────────────────
    private var lastFrame = 0L
    private var veil = 1f
    private var blinking = 0f
    private var afterBlink: (() -> Unit)? = null
    private var barTouchedAt = 0L
    private var barHeldUntil = 0L
    private var awaySince = 0L
    private var lastLookAt = 0L

    // ── What was last told to the headset ───────────────────────────────────────────────────
    private var barWasOpen = false
    private var readoutWasShown = false
    private var wasWanted = false
    private var wasResumed = false
    private var passthrough: Boolean? = null
    private var dimStep = -1
    private var dim = 0f
    private var house = 0f
    private var stagedZones = List(RoomLight.ZONES) { Rgb.BLACK }
    private var zones = List(RoomLight.ZONES) { Rgb.BLACK }
    private var controllersShown: Boolean? = null
    private var soundPlaced: Pair<Int, WatchSession.Sound>? = null
    private val building = HashSet<SceneKind>()

    /** The system menu is over us, or the headset is off: buttons are not ours to act on. */
    var focused = true
        set(value) {
            if (field == value) return
            field = value
            gestures.reset()
            state.holding = false
            if (!value) pads.clearFallback()
        }

    fun onKeyEvent(event: KeyEvent) = pads.onKeyEvent(event)

    fun onMotionEvent(event: MotionEvent) = pads.onMotionEvent(event)

    private class Head(val position: Vec3, val rotation: Quat)

    /** Where the picture is and how big, and how far from you. */
    private class Framed(val placement: Placement, val picture: Size2, val board: Placement, val boardScale: Float, val distance: Float)

    // ── Starting ────────────────────────────────────────────────────────────────────────────

    /** The scene exists. */
    fun open() {
        val scene = activity.scene
        runCatching { scene.setReferenceSpace(ReferenceSpace.LOCAL_FLOOR) }
            .onFailure { runCatching { scene.setReferenceSpace(ReferenceSpace.LOCAL) } }
        scene.setViewOrigin(0f, 0f, 0f, 0f)
        // Only the controllers' own models are lit; everything else brings its light with it.
        scene.setLightingEnvironment(
            ambientColor = Vector3(0.55f),
            sunColor = Vector3(0f),
            sunDirection = -Vector3(1f, 3f, 2f),
        )
        runCatching { scene.enableHolePunching(true) }.onFailure { Timber.w(it, "no hole punching") }
        rig.create()
        pads.start()
        rate = DisplayRate(scene, spatial, activity)
        state.rateMatching = rate?.available == true
        tap = SdkByName.tap(spatial)
        click = runCatching { SceneAudioAsset.loadLocalFile("data/common/audio/ui_press_direct.ogg") }
            .onFailure { Timber.w(it, "presses make no sound") }.getOrNull()
        commands.stage = this
        session.screen = this
    }

    // ── Every frame ─────────────────────────────────────────────────────────────────────────

    fun frame() {
        val now = SystemClock.uptimeMillis()
        val delta = (now - lastFrame).coerceIn(1L, 100L).toFloat()
        lastFrame = now
        val head = head(now) ?: return
        if (!placed) {
            placed = true
            // Nobody has said which way is forward yet, so a head tipped down at the start means nothing.
            anchor = Anchor.from(head.position, head.rotation, AnchorStyle.ROOM)
            pads.recentre(anchor.rotation)
        }
        read(now, delta, head)
        val roomTracked = tracking.update(now, head.position, head.rotation, pads.anySixDof, pads.anyController)
        if (state.roomTracked != roomTracked) state.roomTracked = roomTracked
        session.tick(now)

        val watching = state.place == Place.THEATRE
        val sight = Sight.of(session, app.parts.prefs())
        // A sphere has no room around it, whatever was chosen for flat films.
        val scene = if (session.isFilm && !session.format.isFlat) SceneKind.VOID else sight.scene
        keepStyle(head, if (watching && scene.hasRoom) AnchorStyle.ROOM else AnchorStyle.EXACT)
        follow(head, delta, watching && session.isFilm && !scene.hasRoom)
        blink(delta)
        mindTheBar(now)

        val seeRoom = seesOwnRoom(watching, scene, roomTracked)
        val framed = framed(sight, scene, seeRoom)
        val hall = scene.takeIf { watching && it.hasRoom && !seeRoom && !state.lens }
        room(hall, sight, framed)
        picture(head, sight, framed, visible = watching && !state.lens)
        want(watching)
        place(head, watching, framed, delta)
        lookAway(now, head, watching, framed)
        ownRoom(seeRoom, watching, delta)
        light(now, delta, hall != null, watching)
        soundFromScreen()
        hands(seeRoom, watching)
        rate?.set(prefs.refreshRate, session.picture?.fps?.takeIf { watching && session.isFilm && it > 0f })

        film.brightness = prefs.brightness
        film.contrast = prefs.contrast
        rig.update(delta, veil)
        film.update(delta, veil)
        for (pane in Pane.entries) {
            val shown = rig.isShown(pane) || wants[pane.ordinal] > 0f
            if (app.onShow[pane] != shown) app.onShow[pane] = shown
        }
    }

    private fun head(now: Long): Head? {
        val pose = activity.scene.getViewerPose()
        val position = pose.t.toVec()
        val rawRotation = pose.q.toQuat()
        // Wait only while the headset has delivered no rotation yet; in 3DoF, position stays (0, 0, 0) for good.
        if (!tracking.acceptViewerPose(now, position, rawRotation)) return null
        return Head(position, rawRotation.normalized())
    }

    // ── Hands ───────────────────────────────────────────────────────────────────────────────

    private fun read(now: Long, delta: Float, head: Head) {
        val pad = pads.read(now, delta, focused, anchor, head.position, head.rotation)
        if (state.hands != pads.hands) state.hands = pads.hands
        if (!focused) return
        if (pads.over == Pane.BAR || pads.over == Pane.MENU || pads.over == Pane.LINE_UP) barTouchedAt = now
        for (gesture in gestures.update(pad)) {
            if (state.lens) {
                // Nothing on show can be pressed, so pressing anything at all is the way back.
                if (gesture == Gesture.Click || gesture == Gesture.DoubleClick || gesture == Gesture.Back || gesture == Gesture.DragEnd) state.lens = false
            } else {
                commands.did(gesture)
            }
        }
    }

    override fun touched() {
        if (prefs.clickSounds) click?.let { runCatching { activity.scene.playSound(it, 0.5f) } }
        if (!pads.hands) tap?.play(rightHand = pads.rightLeads, strength = 0.35f, millis = 18, hertz = 170f)
    }

    // ── Forward ─────────────────────────────────────────────────────────────────────────────

    override fun recentre(onBar: Boolean) {
        // Taken now: by the time the eye is closed the bar may be somewhere else.
        val opened = controls.rotation.takeIf { onBar }
        blinkThen {
            head(SystemClock.uptimeMillis())?.let { head ->
                val way = if (opened == null) head.rotation else Anchor.meantBy(opened, head.rotation)
                anchor = Anchor.from(head.position, way, style)
                controls = Anchor.from(head.position, way, AnchorStyle.EXACT)
                captionAnchor = controls
                barCame = false
                lift = 0f
                pads.recentre(anchor.rotation)
            }
        }
    }

    override fun drag(yaw: Float, pitch: Float) {
        anchor = if (style == AnchorStyle.ROOM) {
            // A room turns around you but never tips; up and down moves the picture on its wall.
            lift = (lift + tan(pitch.toRadians()) * 12f).coerceIn(-0.5f, 2.4f)
            anchor.turned(yaw, 0f)
        } else {
            Anchor.from(anchor.position, anchor.turned(yaw, pitch).rotation, AnchorStyle.EXACT)
        }
    }

    /** Going between a room and no room keeps where you face, and settles how level it is. */
    private fun keepStyle(head: Head, wanted: AnchorStyle) {
        if (wanted == style) return
        style = wanted
        lift = 0f
        anchor = Anchor.from(head.position, anchor.rotation, wanted)
    }

    private fun blinkThen(move: () -> Unit) {
        // A second press while the eye is closed only changes what it opens on.
        afterBlink = move
        if (blinking == 0f) blinking = 0.001f
    }

    private fun blink(delta: Float) {
        if (blinking == 0f) return
        blinking += delta
        val half = Tuning.BLINK_HALF
        if (blinking >= half) {
            afterBlink?.invoke()
            afterBlink = null
        }
        veil = if (blinking < half) 1f - blinking / half else ((blinking - half) / half).coerceAtMost(1f)
        if (blinking >= 2 * half) {
            blinking = 0f
            veil = 1f
        }
    }

    /** "Stay with me": the picture comes along as you turn over, a little behind you. Never a room. */
    private fun follow(head: Head, delta: Float, possible: Boolean) {
        if (!possible || !prefs.stayWithMe || state.barOpen || state.holding || blinking != 0f) {
            following = false
            return
        }
        val target = Anchor.from(head.position, head.rotation, AnchorStyle.EXACT)
        val apart = anchor.rotation.degreesTo(target.rotation)
        if (apart > Tuning.FOLLOW_AFTER) following = true else if (apart < 0.6f) following = false
        if (!following) return
        val share = 1f - exp(-delta / Tuning.FOLLOW_MS)
        anchor = Anchor(
            position = anchor.position + (target.position - anchor.position) * share,
            rotation = anchor.rotation.slerp(target.rotation, share),
        )
    }

    // ── The bar ─────────────────────────────────────────────────────────────────────────────

    /** It comes when you pause, and for a moment after a film carries on; it goes when left alone. */
    private fun mindTheBar(now: Long) {
        val watching = session.watching && state.place == Place.THEATRE
        if (watching && wasWanted && !session.wanted && !state.barOpen) commands.openBar()
        if (watching && session.resumed && !wasResumed) {
            commands.openBar()
            barHeldUntil = now + Tuning.RESUMED_BAR_FOR
        }
        wasWanted = watching && session.wanted
        wasResumed = session.resumed

        if (state.barOpen && !barWasOpen) {
            barTouchedAt = now
            head(now)?.let {
                controls = Anchor.from(it.position, it.rotation, AnchorStyle.EXACT)
                val spot = anchor.place(Pane.BAR.yaw, Pane.BAR.pitch, Pane.BAR.distance).position
                barCame = (it.rotation.forward dot (spot - it.position).normalized()) < AWAY_COSINE
            }
        }
        barWasOpen = state.barOpen

        val stays = prefs.barStays.ms ?: return
        val idle = state.barOpen && state.menu == null && !state.lineUpOpen && !state.holding
        if (idle && session.isFilm && session.watching && session.wanted && now - barTouchedAt > stays && now > barHeldUntil) commands.closeBar()
    }

    // ── What is on show ─────────────────────────────────────────────────────────────────────

    private val wants = FloatArray(Pane.entries.size)

    private fun want(pane: Pane, alpha: Float) {
        wants[pane.ordinal] = alpha
        rig.want(pane, alpha)
    }

    private fun want(pane: Pane, shown: Boolean) {
        want(pane, if (shown) 1f else 0f)
    }

    private fun want(watching: Boolean) {
        val lens = state.lens
        val card = state.card != null
        val home = state.place == Place.HOME && !lens
        val wings = if (!home) 0f else if (card) 0.3f else 1f
        want(Pane.CHANNELS, wings)
        want(Pane.WALL, wings)
        want(Pane.YOURS, wings)
        want(Pane.DOCK, home && !card)
        want(Pane.CARD, card && !lens)
        want(Pane.LENS, lens)

        val theatre = watching && !lens && !card
        want(Pane.BAR, theatre && state.barOpen)
        want(Pane.MENU, theatre && state.menu != null)
        want(Pane.LINE_UP, theatre && state.lineUpOpen)
        val speaks = when (session.phase) {
            Phase.Idle -> false
            Phase.Watching -> !session.isFilm || session.waiting || session.unsure
            else -> true
        }
        want(Pane.MARQUEE, theatre && speaks && !state.lineUpOpen)
        want(Pane.READOUT, theatre && !state.lineUpOpen && (state.readout != null || state.lookingAway))
        want(Pane.CAPTIONS, theatre && !state.lineUpOpen && session.isFilm && !session.captions.isEmpty)
    }

    // ── Where it goes ───────────────────────────────────────────────────────────────────────

    /** Where a flat picture hangs: on the wall of a hall, or by itself in front of you. */
    private fun framed(sight: Sight, scene: SceneKind, seeRoom: Boolean): Framed {
        val share = sight.sizePercent.coerceAtMost(Sight.largest(scene, sight.seat)) / 100f
        val shape = sight.aspect.ratio ?: session.picture
            ?.let { FormatDetector.displayAspect(it.width, it.height, it.pixelRatio, session.format.stereo) }
            ?: Tuning.SCREEN_SHAPE
        val hall = Hall.of(scene)
        if (hall != null) {
            val distance = sight.seat.distanceTo(hall.screen.width)
            val eyes = hall.eyeAt(distance) + prefs.seatHeight * Tuning.SEAT_STEP
            // A bigger screen grows up from its foot, where the seats in front would hide it.
            val up = max(0f, share - 1f) * hall.screen.height / 2f + lift
            val middle = Placement(anchor.at(Vec3(0f, up - eyes, distance)), anchor.rotation)
            return Framed(middle, fitInside(hall.screen * share, shape), middle, if (sight.masked) 0.001f else share, distance)
        }
        val distance = if (seeRoom) VOID_IN_A_ROOM else VOID_IN_THE_DARK
        val wide = Sizes.flatWidth(sight.seat.screenDegrees, distance) * share
        val middle = anchor.place(0f, 0f, distance)
        return Framed(middle, fitInside(Size2(wide, wide / Tuning.SCREEN_SHAPE), shape), middle, 0.001f, distance)
    }

    private fun picture(head: Head, sight: Sight, framed: Framed, visible: Boolean) {
        val flat = session.format.isFlat
        if (flat) {
            film.placeFlat(framed.placement, framed.picture, framed.distance.takeIf { sight.curved })
        } else {
            // Around your head wherever it is now, so leaning does not slide the world.
            film.placeAround(Placement(head.position, anchor.rotation), sight.zoomPercent / 100f)
        }
        edge.show(visible && flat && state.holding && session.isFilm, framed.placement, framed.picture)
    }

    private fun place(head: Head, watching: Boolean, framed: Framed, delta: Float) {
        val flat = !session.isFilm || session.format.isFlat
        for (pane in AT_HOME) rig.put(pane, anchor.place(pane.yaw, pane.pitch, pane.distance))
        rig.put(Pane.CARD, anchor.place(Pane.CARD.yaw, Pane.CARD.pitch, Pane.CARD.distance))
        // The one thing that is fixed to your head: it has to stay put behind the lenses.
        if (wants[Pane.LENS.ordinal] > 0f || rig.isShown(Pane.LENS)) {
            rig.put(Pane.LENS, Placement(head.position + head.rotation.forward * Pane.LENS.distance, head.rotation))
        }
        if (!watching) return

        // Around you, the controls are where you were looking; in front of a picture, below it. Unless
        // you had turned away from it: controls you cannot see cannot bring it back.
        val from = if (flat && !barCame) anchor else controls
        rig.put(Pane.BAR, from.place(Pane.BAR.yaw, Pane.BAR.pitch, Pane.BAR.distance))
        val beside = when (state.menu) {
            BarMenu.SOUND, BarMenu.CAPTIONS -> -13f
            BarMenu.PICTURE, BarMenu.FORMAT -> 13f
            BarMenu.SCENE -> 10f
            null -> null
        }
        // While it fades out it stays beside the button it came from.
        if (beside != null) rig.put(Pane.MENU, from.place(beside, Pane.MENU.pitch, Pane.MENU.distance))
        rig.put(Pane.LINE_UP, from.place(Pane.LINE_UP.yaw, Pane.LINE_UP.pitch, Pane.LINE_UP.distance))

        val towards = anchor.anglesOf(framed.placement.position - anchor.position)
        rig.put(Pane.MARQUEE, anchor.place(towards.yaw, if (flat) towards.pitch else 0f, Pane.MARQUEE.distance))

        val readout = state.readout != null || state.lookingAway
        // Somebody looking away is looking somewhere else: say it where they are looking.
        if (readout && !readoutWasShown) glance = Anchor.from(head.position, head.rotation, AnchorStyle.EXACT)
        readoutWasShown = readout
        if (flat && !state.lookingAway) {
            onPicture(Pane.READOUT, framed, height = 0.14f, factor = 1f)
        } else {
            rig.put(Pane.READOUT, glance.place(0f, Pane.READOUT.pitch, Pane.READOUT.distance))
        }

        if (flat) {
            // As wide as the picture, so its words grow and shrink with it.
            val near = framed.distance * Tuning.NEARER_THAN_FILM
            val across = framed.picture.width * Tuning.NEARER_THAN_FILM
            val factor = (across / (Pane.CAPTIONS.size.width * near / Pane.CAPTIONS.distance)).coerceIn(0.4f, 1.8f)
            val tall = Pane.CAPTIONS.size.height * near / Pane.CAPTIONS.distance * factor / Tuning.NEARER_THAN_FILM
            val foot = 0.03f + 0.09f * prefs.captionHeight
            onPicture(Pane.CAPTIONS, framed, height = foot + tall / 2f / framed.picture.height, factor = factor)
        } else {
            keepCaptionsNear(head, delta)
            rig.put(Pane.CAPTIONS, captionAnchor.place(0f, Pane.CAPTIONS.pitch + 4f * prefs.captionHeight, Pane.CAPTIONS.distance))
        }
    }

    /** On the picture but a little nearer than it, [height] of the way up from its foot. */
    private fun onPicture(pane: Pane, framed: Framed, height: Float, factor: Float) {
        val near = framed.distance * Tuning.NEARER_THAN_FILM
        val spot = framed.placement.position + framed.placement.rotation * Vec3(0f, framed.picture.height * (height - 0.5f), 0f)
        // Along the line of sight, or it would drift against the picture as it comes nearer.
        val position = anchor.position + (spot - anchor.position) * Tuning.NEARER_THAN_FILM
        rig.put(pane, Placement(position, framed.placement.rotation), distance = near, factor = factor)
    }

    /** Inside a sphere captions stay put until you have turned well away from them, then come along softly. */
    private fun keepCaptionsNear(head: Head, delta: Float) {
        val target = Anchor.from(head.position, head.rotation, AnchorStyle.EXACT)
        val apart = captionAnchor.rotation.degreesTo(target.rotation)
        if (apart > Tuning.CAPTIONS_FOLLOW_AFTER) captionsMoving = true else if (apart < 2f) captionsMoving = false
        val share = if (captionsMoving) 1f - exp(-delta / Tuning.FOLLOW_MS) else 0f
        captionAnchor = Anchor(head.position, captionAnchor.rotation.slerp(target.rotation, share))
    }

    private fun lookAway(now: Long, head: Head, watching: Boolean, framed: Framed) {
        val asks = watching && session.isFilm && session.watching && session.wanted && !state.barOpen &&
            session.format.projection != Projection.SPHERE_360 && state.card == null
        val towards = if (session.format.isFlat) (framed.placement.position - head.position).normalized() else anchor.rotation.forward
        val away = asks && (head.rotation.forward dot towards) < AWAY_COSINE
        if (!away) awaySince = 0L else if (awaySince == 0L) awaySince = now
        val says = away && now - awaySince > Tuning.AWAY_FOR
        if (state.lookingAway != says) state.lookingAway = says
    }

    // ── The room ────────────────────────────────────────────────────────────────────────────

    private fun room(scene: SceneKind?, sight: Sight, framed: Framed) {
        if (scene != null && !rooms.has(scene) && building.add(scene)) {
            scope.launch {
                val began = SystemClock.uptimeMillis()
                val patches = withContext(Dispatchers.Default) { Rooms.build(scene) }
                rooms.add(scene, patches)
                Timber.i("%s built in %d ms, %d pieces", scene, SystemClock.uptimeMillis() - began, patches.size)
            }
        }
        rooms.show(scene, framed.distance)
        val hall = scene?.let { Hall.of(it) } ?: return
        val distance = sight.seat.distanceTo(hall.screen.width)
        val eyes = hall.eyeAt(distance) + prefs.seatHeight * Tuning.SEAT_STEP
        rooms.place(Placement(anchor.at(Vec3(0f, -eyes, distance)), anchor.rotation), framed.board, framed.boardScale)
    }

    private fun light(now: Long, delta: Float, inHall: Boolean, watching: Boolean) {
        val playing = session.watching && session.wanted
        val pulse = 0.5f + 0.5f * sin(now / 700f)
        val target = when {
            !watching -> 0f
            session.phase is Phase.Opening -> Tuning.HOUSE_WHILE_OPENING * (0.55f + 0.45f * pulse)
            playing && session.waiting -> Tuning.HOUSE_WHILE_OPENING * pulse
            playing && session.isFilm -> Tuning.HOUSE_WHILE_PLAYING
            // Music is not something to sit in the dark for.
            playing -> 0.55f * prefs.houseLight / 100f
            else -> prefs.houseLight / 100f
        }
        house = towards(house, target, delta / if (target < house) Tuning.LIGHTS_DOWN else Tuning.LIGHTS_UP)

        val surface = film.surface
        if (inHall && session.isFilm && session.playing && surface != null && prefs.screenLight > 0) {
            if (now - lastLookAt > 1_000 / Tuning.LIGHT_SAMPLES_PER_SECOND) {
                lastLookAt = now
                screenLight.look(surface, session.format.stereo)
            }
        } else if (!session.watching) {
            screenLight.dark()
        }
        val share = 1f - exp(-delta / Tuning.LIGHT_FOLLOW)
        stagedZones = stagedZones.mapIndexed { i, zone -> smoothZone(zone, screenLight.zones[i], share) }
        zones = zones.mapIndexed { i, zone -> smoothZone(zone, stagedZones[i], share) }
        if (inHall) rooms.light(zones, prefs.screenLight / 100f, house, veil)
    }

    private fun smoothZone(from: Rgb, to: Rgb, share: Float): Rgb =
        if (from.distance(to) < 1e-5f) to else from.towards(to, share)

    private fun towards(from: Float, to: Float, step: Float): Float =
        if (abs(to - from) <= step) to else if (to > from) from + step else from - step

    /**
     * Your own room: at home, in the void, and whenever you need to see your phone — provided headset
     * tracking is actually running. With tracking off in the dark, passthrough is off too.
     */
    private fun seesOwnRoom(watching: Boolean, scene: SceneKind, roomTracked: Boolean): Boolean {
        if (!roomTracked) return false
        return when {
            state.lens || state.card is CardPage.PhoneCode -> true
            state.place == Place.COMING_IN -> prefs.roomVisible
            !watching -> prefs.roomVisible
            session.phase == Phase.NeedsPhone -> true
            else -> prefs.roomVisible && scene == SceneKind.VOID && (!session.isFilm || session.format.isFlat)
        }
    }

    private fun ownRoom(visible: Boolean, watching: Boolean, delta: Float) {
        if (passthrough != visible) {
            passthrough = visible
            activity.scene.enablePassthrough(visible)
            dimStep = -1
        }
        if (!visible) return
        val chosen = prefs.roomDim / 100f
        val target = when {
            // A camera sets its exposure by whatever is brightest, and that has to be the code.
            state.lens -> 0.85f
            // Clear, because now you have to find your phone.
            state.card is CardPage.PhoneCode || (watching && session.phase == Phase.NeedsPhone) -> 0f
            state.place == Place.COMING_IN -> 0.35f
            // The house lights of a room you did not build: down for the film, up when it stops.
            watching && session.isFilm && session.watching && session.wanted -> 1f - (1f - chosen) * 0.4f
            else -> chosen
        }
        dim = towards(dim, target, delta / if (target > dim) Tuning.LIGHTS_DOWN else Tuning.LIGHTS_UP)
        val step = ((1f - dim) * 16f).toInt().coerceIn(0, 16)
        if (step == dimStep) return
        dimStep = step
        val table = Lut()
        for (r in 0..15) for (g in 0..15) for (b in 0..15) {
            table.setMapping(r, g, b, r * step + r / 4, g * step + g / 4, b * step + b / 4)
        }
        runCatching { activity.scene.setPassthroughLUT(table) }.onFailure { Timber.w(it, "your room cannot be dimmed") }
    }

    /**
     * Controllers are drawn only in the dark, only while there is something to point them at, and only
     * while their 6DoF pose is real; in 3DoF or gaze mode, [aimMark] draws the calibrated pointer instead
     * of leaving a frozen controller mesh floating in space.
     */
    private fun hands(seeRoom: Boolean, watching: Boolean) {
        val uiActive = !watching || state.barOpen || state.menu != null || state.lineUpOpen || state.card != null || !session.watching
        val shown = pads.aimMode == AimMode.SIX_DOF && !seeRoom && uiActive
        if (controllersShown != shown) {
            controllersShown = shown
            activity.systemManager.findSystem<AvatarSystem>().apply {
                setShowControllers(shown)
                setShowHands(shown)
            }
        }
        val interactiveMarquee = watching && !state.lineUpOpen && when (session.phase) {
            Phase.NeedsPhone, is Phase.TooBig, is Phase.Failed, is Phase.Ended -> true
            Phase.Watching -> !session.isFilm || session.unsure
            else -> false
        }
        aimMark.show(
            mode = pads.aimMode,
            uiActive = (uiActive || interactiveMarquee) && !state.lens,
            ray = pads.aimRay,
            hit = pads.panelHit.takeUnless { state.lens },
            pressed = pads.primaryDown,
            veil = veil,
        )
    }

    // ── Sound ───────────────────────────────────────────────────────────────────────────────

    /** A flat film is heard from where it hangs. Inside a sphere, sound is as it was mixed. */
    private fun soundFromScreen() {
        val sound = session.sound ?: return
        val screen = film.entity ?: return
        if (!prefs.soundFromScreen || !session.isFilm || !session.format.isFlat) return
        val id = film.serial
        if (soundPlaced == id to sound) return
        soundPlaced = id to sound
        runCatching {
            spatialAudio.registerAudioSessionId(AUDIO_ID, sound.sessionId)
            screen.setComponent(
                AudioSessionId(
                    AUDIO_ID,
                    when (sound.channels) {
                        1 -> AudioType.MONO
                        2 -> AudioType.STEREO
                        else -> AudioType.SOUNDFIELD
                    },
                ),
            )
        }.onFailure { Timber.w(it, "sound stays in the headphones") }
    }

    // ── The film's screen, for the session ──────────────────────────────────────────────────

    override fun make(spec: ScreenSpec, onSurface: (Surface) -> Unit) = film.make(spec, onSurface)

    override fun reveal() = film.reveal()

    override fun clear() {
        film.clear()
        screenLight.dark()
        soundPlaced = null
    }

    override fun still(onDone: (Bitmap?) -> Unit) {
        val surface = film.surface
        val spec = film.spec
        if (surface == null || spec == null) return onDone(null)
        screenLight.still(surface, spec.format.stereo, spec.width, spec.height, onDone)
    }

    fun close() {
        commands.stage = null
        session.screen = null
        pads.stop()
        aimMark.destroy()
        edge.destroy()
        rooms.destroy()
        film.destroyAll()
        rig.destroy()
        screenLight.close()
    }

    private companion object {
        val AT_HOME = listOf(Pane.CHANNELS, Pane.WALL, Pane.YOURS, Pane.DOCK)
        val AWAY_COSINE = kotlin.math.cos(Tuning.AWAY_DEGREES.toRadians())
        const val AUDIO_ID = 1

        /** With your own room around it a screen belongs inside it; in the dark it can be far away. */
        const val VOID_IN_A_ROOM = 3.2f
        const val VOID_IN_THE_DARK = 9f
    }
}
