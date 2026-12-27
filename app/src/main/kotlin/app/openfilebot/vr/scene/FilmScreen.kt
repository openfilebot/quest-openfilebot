package app.openfilebot.vr.scene

import android.graphics.Color
import android.view.Surface
import app.openfilebot.vr.R
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.viewing.FilmFormat
import app.openfilebot.vr.viewing.Fisheye
import app.openfilebot.vr.viewing.Placement
import app.openfilebot.vr.viewing.Projection
import app.openfilebot.vr.viewing.Size2
import app.openfilebot.vr.viewing.Stereo
import com.meta.spatial.animation.PanelQuadCylinderAnimation
import com.meta.spatial.animation.PanelQuadCylinderAnimationType
import com.meta.spatial.core.DataModel
import com.meta.spatial.core.Entity
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.AlphaMode
import com.meta.spatial.runtime.MaterialSidedness
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.runtime.SceneMaterial
import com.meta.spatial.runtime.SceneObject
import com.meta.spatial.runtime.SceneTexture
import com.meta.spatial.runtime.StereoMode
import com.meta.spatial.toolkit.AppSystemActivity
import com.meta.spatial.toolkit.Equirect180ShapeOptions
import com.meta.spatial.toolkit.Equirect360ShapeOptions
import com.meta.spatial.toolkit.Hittable
import com.meta.spatial.toolkit.MediaPanelRenderOptions
import com.meta.spatial.toolkit.MediaPanelSettings
import com.meta.spatial.toolkit.MeshCollision
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.PanelCreationSystem
import com.meta.spatial.toolkit.PanelStyleOptions
import com.meta.spatial.toolkit.PixelDisplayOptions
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.ReadableMediaPanelRenderOptions
import com.meta.spatial.toolkit.ReadableMediaPanelSettings
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.VideoSurfacePanelRegistration
import com.meta.spatial.toolkit.Visible
import timber.log.Timber
import java.util.concurrent.CompletableFuture
import kotlin.math.abs

/** What a picture needs of its screen, known before the screen exists. */
data class ScreenSpec(
    val format: FilmFormat,
    /** The film's own pixels: matching them is what keeps it sharp (requirements §6). */
    val width: Int,
    val height: Int,
    /** The left (or upper) half for both eyes. */
    val oneEye: Boolean = false,
)

/**
 * The picture itself. Frames go from the decoder straight to the headset's compositor, which samples
 * them once; nothing in between ever touches them. Fisheye is the exception, because the compositor has
 * no shape for it ([wrap]).
 *
 * A screen is made *for* a format and never changed into another: a new format means a new screen,
 * shown once the film has a frame on it, and the old one fades away. So the viewer never sees a
 * picture being re-shaped, and never sees one eye's half on both eyes for a moment.
 */
class FilmScreen(private val activity: AppSystemActivity) {

    private class Sheet(val id: Int, val spec: ScreenSpec, val base: Size2) {
        lateinit var entity: Entity
        var surface: Surface? = null

        /** What a fisheye film's dome is painted with. Null for every other screen: those are layers. */
        var paint: SceneMaterial? = null
        var alpha = 0f
        var wanted = 0f
        var leaving = false
        var visible = false
        var applied: List<Float> = emptyList()
        var placement: Placement? = null
        var scale: Vector3? = null

        /** Null while flat, else the radius it was last bent to, in its own units. */
        var bentTo: Float? = null
        var bendWanted: Float? = null
        var bendWantedSince = 0L
        var bendBusyUntil = 0L
    }

    private var current: Sheet? = null
    private val leaving = mutableListOf<Sheet>()

    /** The surface the film is being drawn to, for looking at its colours. */
    val surface: Surface? get() = current?.surface?.takeIf { it.isValid }
    val spec: ScreenSpec? get() = current?.spec
    val entity: Entity? get() = current?.entity

    /** Changes whenever the screen is a new one. */
    val serial: Int get() = current?.id ?: 0

    /** Percent, 100 = as it comes. */
    var brightness = 100
    var contrast = 100

    /** Makes a screen for [spec], hidden, and hands over its surface. Whatever was there starts to leave. */
    fun make(spec: ScreenSpec, onSurface: (Surface) -> Unit) {
        val width = spec.width.coerceIn(16, 8192)
        val height = spec.height.coerceIn(16, 8192)
        val sheet = Sheet(nextId++, spec, Size2(1f, height.toFloat() / width))
        val dome = if (spec.format.projection == Projection.FISHEYE) wrap(sheet, width, height) else null
        if (dome == null) hang(sheet, width, height, onSurface)
        val previous = current
        current = sheet
        if (previous != null) leaving += previous
        // A dome has its surface at once. The others get theirs when the SDK has made them.
        if (dome != null) onSurface(dome)
    }

    /** A screen the compositor has a shape for. */
    private fun hang(sheet: Sheet, width: Int, height: Int, onSurface: (Surface) -> Unit) {
        val spec = sheet.spec
        activity.registerPanel(
            VideoSurfacePanelRegistration(
                sheet.id,
                surfaceConsumer = { _, surface ->
                    sheet.surface = surface
                    // A screen that was replaced before it was ready has nobody waiting for it.
                    if (sheet === current) onSurface(surface)
                },
                settingsCreator = {
                    MediaPanelSettings(
                        shape = when (spec.format.projection) {
                            Projection.FLAT -> QuadShapeOptions(width = sheet.base.width, height = sheet.base.height)
                            // Fisheye only comes here when it could not have its dome.
                            Projection.DOME_180, Projection.FISHEYE -> Equirect180ShapeOptions(radius = Tuning.SPHERE_RADIUS)
                            Projection.SPHERE_360 -> Equirect360ShapeOptions(radius = Tuning.SPHERE_RADIUS)
                        },
                        display = PixelDisplayOptions(width = width, height = height),
                        // Behind every surface: captions and controls are never inside the picture.
                        rendering = MediaPanelRenderOptions(stereoMode = stereoOf(spec), zIndex = -1),
                        style = PanelStyleOptions(themeResourceId = R.style.Theme_Vr_Pane),
                    )
                },
            ),
        )
        sheet.entity = Entity.create(
            Panel(sheet.id),
            Transform(),
            Scale(Vector3(1f)),
            // The ray passes through the film: pressing it is pressing "anywhere".
            Hittable(MeshCollision.NoCollision),
            Visible(false),
        )
    }

    /**
     * A screen for a fisheye film, and its surface. It is a dome of our own that shows in every direction what
     * the lens saw there ([Fisheye]). The picture is sampled once more on its way than on the other screens,
     * and loses a little sharpness by it.
     *
     * Null when it cannot be made. The film is then shown as 180°: bent, but playing.
     */
    private fun wrap(sheet: Sheet, width: Int, height: Int): Surface? {
        val spec = sheet.spec
        // One eye for both is a matter of which half the dome looks at, so it needs nothing from the SDK.
        val eyes = if (spec.oneEye) StereoMode.None else stereoOf(spec)
        val dome = Fisheye.dome(spec.format.lensDegrees, Tuning.SPHERE_RADIUS, if (spec.oneEye) spec.format.stereo else Stereo.MONO)
        val entity = Entity.create(Transform(), Scale(Vector3(1f)), Hittable(MeshCollision.NoCollision), Visible(false))
        return runCatching {
            val shape = QuadShapeOptions(width = sheet.base.width, height = sheet.base.height)
            val display = PixelDisplayOptions(width = width, height = height)
            val options = SdkByName.optionsOf(
                readable = ReadableMediaPanelSettings(
                    shape = shape,
                    display = display,
                    // No smaller copies. Spread this wide a film has few pixels to spare, and they would soften it.
                    rendering = ReadableMediaPanelRenderOptions(mips = 1, stereoMode = eyes),
                    style = PanelStyleOptions(themeResourceId = R.style.Theme_Vr_Pane),
                ),
                direct = MediaPanelSettings(
                    shape = shape,
                    display = display,
                    rendering = MediaPanelRenderOptions(stereoMode = eyes, zIndex = -1),
                    style = PanelStyleOptions(themeResourceId = R.style.Theme_Vr_Pane),
                ).toPanelConfigOptions(),
            )
            options.sceneMeshCreator = { picture: SceneTexture ->
                val paint = SceneMaterial(picture, AlphaMode.OPAQUE, SceneMaterial.UNLIT_SHADER).apply {
                    setUnlit(true)
                    setStereoMode(eyes)
                    setSidedness(MaterialSidedness.DOUBLE_SIDED)
                    setAlbedoColor(Color.valueOf(0f, 0f, 0f, 1f))
                }
                sheet.paint = paint
                // It starts black. Whenever the SDK asks for the mesh, the next frame has to light it.
                sheet.applied = emptyList()
                dome.toSdk(paint)
            }
            val panel = PanelSceneObject(activity.scene, entity, options)
            activity.systemManager.findSystem<SceneObjectSystem>()
                .addSceneObject(entity, CompletableFuture<SceneObject>().apply { complete(panel) })
            sheet.entity = entity
            sheet.surface = panel.surface
            checkNotNull(sheet.surface) { "it has nothing to draw on" }
        }.onFailure {
            Timber.e(it, "no dome for a fisheye film; it is shown as 180°")
            sheet.paint = null
            runCatching { entity.destroy() }
        }.getOrNull()
    }

    /** The film has a frame on it: fade it in, and let the previous screen go. */
    fun reveal() {
        val arriving = current
        arriving?.wanted = 1f
        for (sheet in leaving) {
            sheet.wanted = 0f
            sheet.leaving = true
            // A dome is as far away as a 180° layer and would fight it for every pixel, so those two never
            // share the dark: the old one goes at once.
            if (sheet.paint != null || arriving?.paint != null) sheet.alpha = 0f
        }
    }

    /** Lets everything go. The player must already have let go of the surface. */
    fun clear() {
        current?.let { leaving += it }
        current = null
        for (sheet in leaving) {
            sheet.wanted = 0f
            sheet.leaving = true
        }
    }

    /** A flat film: where its middle is and how big it is, in metres. */
    fun placeFlat(placement: Placement, size: Size2, bendRadius: Float?) {
        val sheet = current ?: return
        if (!sheet.spec.format.isFlat) return
        val across = size.width / sheet.base.width
        val up = size.height / sheet.base.height
        move(sheet, placement)
        // Depth is scaled like width, or a curved screen would come out as an ellipse.
        resize(sheet, Vector3(across, up, across))
        val wanted = bendRadius?.let { it / across }
        if (wanted != sheet.bendWanted) {
            sheet.bendWanted = wanted
            sheet.bendWantedSince = now()
        }
    }

    /** A 180°, 360° or fisheye film: which way its middle is. [zoom] brings it nearer, 1 = as filmed. */
    fun placeAround(placement: Placement, zoom: Float) {
        val sheet = current ?: return
        if (sheet.spec.format.isFlat) return
        // Stepping towards the picture enlarges it. Stepping is done by moving the picture.
        val step = Tuning.SPHERE_RADIUS * (1f - 1f / zoom.coerceIn(0.5f, 2f))
        move(sheet, placement.copy(position = placement.position - placement.rotation.forward * step))
    }

    private fun move(sheet: Sheet, placement: Placement) {
        if (sheet.placement == placement) return
        sheet.placement = placement
        sheet.entity.setComponent(Transform(placement.toPose()))
    }

    private fun resize(sheet: Sheet, scale: Vector3) {
        val before = sheet.scale
        if (before != null && before.x == scale.x && before.y == scale.y && before.z == scale.z) return
        sheet.scale = scale
        sheet.entity.setComponent(Scale(scale))
    }

    fun update(deltaMs: Float, veil: Float) {
        current?.let { fade(it, deltaMs, veil) }
        current?.let(::bend)
        val gone = leaving.filter { sheet ->
            fade(sheet, deltaMs, veil)
            sheet.leaving && sheet.alpha <= 0f
        }
        for (sheet in gone) {
            leaving -= sheet
            destroy(sheet)
        }
    }

    private fun fade(sheet: Sheet, deltaMs: Float, veil: Float) {
        val step = deltaMs / Tuning.FILM_FADE
        sheet.alpha = if (sheet.wanted > sheet.alpha) minOf(sheet.wanted, sheet.alpha + step) else maxOf(sheet.wanted, sheet.alpha - step)
        val shown = sheet.alpha > 0.001f
        if (shown != sheet.visible) {
            sheet.visible = shown
            sheet.entity.setComponent(Visible(shown))
            sheet.applied = emptyList()
        }
        if (!shown) return
        val gain = brightness / 100f * (contrast / 100f)
        val bias = 0.5f * (1f - contrast / 100f)
        val wanted = listOf(gain, bias, sheet.alpha * veil)
        if (wanted == sheet.applied) return
        val layer = sceneObject(sheet.entity)?.layer
        val paint = sheet.paint
        if (paint != null) {
            // A mesh can be darkened and no more, so brighter than filmed and contrast are not for fisheye.
            val light = (brightness / 100f).coerceAtMost(1f) * sheet.alpha * veil
            paint.setAlbedoColor(Color.valueOf(light, light, light, 1f))
            // Its panel may have a layer too, with the lens's bare circles on it. Nobody is to see that.
            layer?.setColorScaleBias(Vector4(0f), Vector4(0f))
        } else {
            if (layer == null) return
            layer.setColorScaleBias(Vector4(gain, gain, gain, sheet.alpha * veil), Vector4(bias, bias, bias, 0f))
        }
        sheet.applied = wanted
    }

    /** One bend at a time, and not while the size is still changing under the thumb. */
    private fun bend(sheet: Sheet) {
        val now = now()
        if (!sheet.spec.format.isFlat || !sheet.visible || now < sheet.bendBusyUntil) return
        val wanted = sheet.bendWanted
        val bent = sheet.bentTo
        val settled = now - sheet.bendWantedSince > SETTLE_MS
        when {
            bent == null && wanted != null && settled -> {
                if (animate(sheet, PanelQuadCylinderAnimationType.QUAD_TO_CYLINDER, wanted)) sheet.bentTo = wanted
            }
            bent != null && (wanted == null || (settled && abs(wanted - bent) > bent * 0.03f)) -> {
                if (animate(sheet, PanelQuadCylinderAnimationType.CYLINDER_TO_QUAD, null)) sheet.bentTo = null
            }
        }
    }

    private fun animate(sheet: Sheet, type: PanelQuadCylinderAnimationType, radius: Float?): Boolean {
        if (sceneObject(sheet.entity) == null) return false
        sheet.bendBusyUntil = now() + BEND_MS + 80L
        return runCatching {
            val start = DataModel.getLocalDataModelTime()
            sheet.entity.setComponent(
                if (radius != null) {
                    PanelQuadCylinderAnimation(startTime = start, animationType = type, targetRadius = radius, durationInMs = BEND_MS)
                } else {
                    PanelQuadCylinderAnimation(startTime = start, animationType = type, durationInMs = BEND_MS)
                },
            )
        }.onFailure { Timber.w(it, "the screen stays flat") }.isSuccess
    }

    private fun destroy(sheet: Sheet) {
        runCatching { sheet.entity.destroy() }
        // Registrations hold on to what they were made with; drop them or every film leaks one.
        runCatching {
            activity.panelRegistrations.remove(sheet.id)
            activity.systemManager.findSystem<PanelCreationSystem>().panelCreator.remove(sheet.id)
        }.onFailure { Timber.w(it, "a used screen could not be unregistered") }
        sheet.surface = null
    }

    fun destroyAll() {
        clear()
        leaving.forEach(::destroy)
        leaving.clear()
    }

    private fun sceneObject(entity: Entity): PanelSceneObject? = runCatching {
        activity.systemManager.findSystem<SceneObjectSystem>().getSceneObject(entity)?.getNow(null) as? PanelSceneObject
    }.getOrNull()

    private fun stereoOf(spec: ScreenSpec): StereoMode = when (spec.format.stereo) {
        Stereo.MONO -> StereoMode.None
        Stereo.SIDE_BY_SIDE -> SdkByName.leftHalfOnly.takeIf { spec.oneEye } ?: StereoMode.LeftRight
        Stereo.TOP_BOTTOM -> SdkByName.upperHalfOnly.takeIf { spec.oneEye } ?: StereoMode.UpDown
    }

    private fun now() = android.os.SystemClock.uptimeMillis()

    private companion object {
        /** Clear of every `R.id`; the PremiumMedia sample numbers its short-lived panels the same way. */
        var nextId = 1_500_000
        const val BEND_MS = 240L
        const val SETTLE_MS = 350L
    }
}
