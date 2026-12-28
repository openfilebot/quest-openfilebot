package app.openfilebot.vr.scene

import android.view.MotionEvent
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import app.openfilebot.vr.R
import app.openfilebot.vr.Tuning
import app.openfilebot.vr.viewing.PanelSurfaceSpec
import app.openfilebot.vr.viewing.Placement
import com.meta.spatial.animation.PanelQuadCylinderAnimation
import com.meta.spatial.animation.PanelQuadCylinderAnimationType
import com.meta.spatial.compose.ComposeViewPanelRegistration
import com.meta.spatial.core.DataModel
import com.meta.spatial.core.Entity
import com.meta.spatial.core.SystemManager
import com.meta.spatial.core.Vector3
import com.meta.spatial.core.Vector4
import com.meta.spatial.runtime.PanelSceneObject
import com.meta.spatial.toolkit.DpPerMeterDisplayOptions
import com.meta.spatial.toolkit.Panel
import com.meta.spatial.toolkit.PanelRegistration
import com.meta.spatial.toolkit.PanelStyleOptions
import com.meta.spatial.toolkit.QuadShapeOptions
import com.meta.spatial.toolkit.Scale
import com.meta.spatial.toolkit.SceneObjectSystem
import com.meta.spatial.toolkit.Transform
import com.meta.spatial.toolkit.UIPanelSettings
import com.meta.spatial.toolkit.Visible
import timber.log.Timber
import kotlin.math.roundToInt

/**
 * Owns the surfaces: makes them once, puts them where they belong, and fades them in and out.
 *
 * Whether a surface *should* be on show is decided elsewhere, every frame. This only makes it so,
 * which means a surface can never be left behind by some path that forgot to hide it.
 */
class PaneRig(private val systems: () -> SystemManager) {

    private class Slot(val entity: Entity) {
        var alpha = 0f
        var wanted = 0f
        var visible = false
        var bent = false
        var bendTried = false
        var applied = -1f
        var placement: Placement? = null
        var scale = 1f
    }

    private val slots = LinkedHashMap<Pane, Slot>()
    private val views = HashMap<Pane, ComposeView>()

    fun registrations(content: @Composable (Pane) -> Unit): List<PanelRegistration> = Pane.entries.map { pane ->
        ComposeViewPanelRegistration(
            pane.panelId,
            composeViewCreator = { _, context ->
                ComposeView(context).apply { setContent { content(pane) } }.also { views[pane] = it }
            },
            settingsCreator = {
                UIPanelSettings(
                    shape = QuadShapeOptions(width = pane.size.width, height = pane.size.height),
                    style = PanelStyleOptions(themeResourceId = R.style.Theme_Vr_Pane),
                    display = DpPerMeterDisplayOptions(dpPerMeter = pane.dpPerMeter),
                )
            },
        )
    }

    /** Once the scene exists. Everything is made hidden, so the first time one is shown costs nothing. */
    fun create() {
        for (pane in Pane.entries) {
            if (pane in slots) continue
            slots[pane] = Slot(
                Entity.create(Panel(pane.panelId), Transform(), Scale(Vector3(1f)), Visible(false)),
            )
        }
    }

    fun paneOf(entity: Entity): Pane? = slots.entries.firstOrNull { it.value.entity == entity }?.key

    /** On show enough to be aimed at. One that is on its way out no longer takes presses. */
    fun takesPresses(pane: Pane): Boolean {
        val slot = slots[pane] ?: return false
        return pane.pressable && slot.visible && slot.wanted > 0.5f
    }

    fun isShown(pane: Pane): Boolean = slots[pane]?.visible == true

    /** Every surface currently on show that accepts presses, for dark-room / 3DoF ray testing. */
    fun pressableSurfaces(): List<PanelSurfaceSpec<Pane>> =
        slots.keys.filter(::takesPresses).mapNotNull(::surfaceOf)

    fun surfaceOf(pane: Pane): PanelSurfaceSpec<Pane>? {
        val slot = slots[pane] ?: return null
        val placement = slot.placement ?: return null
        return PanelSurfaceSpec(
            id = pane,
            placement = placement,
            size = pane.size * slot.scale,
            bent = slot.bent,
            radius = if (slot.bent) pane.distance * slot.scale else 0f,
        )
    }

    fun pixelSizeOf(pane: Pane): Pair<Int, Int> {
        val view = views[pane]
        if (view != null && view.width > 0 && view.height > 0) return view.width to view.height
        val w = (pane.size.width * pane.dpPerMeter).roundToInt().coerceAtLeast(1)
        val h = (pane.size.height * pane.dpPerMeter).roundToInt().coerceAtLeast(1)
        return w to h
    }

    /** Delivers a synthetic hover, touch or scroll event to [pane]. */
    fun dispatch(pane: Pane, event: MotionEvent, isGeneric: Boolean): Boolean {
        val slot = slots[pane] ?: return false
        if (SdkByName.dispatchToPanelDisplay(sceneObject(slot.entity), event, isGeneric)) return true
        val root = views[pane]?.rootView ?: return false
        return runCatching {
            if (isGeneric) root.dispatchGenericMotionEvent(event) else root.dispatchTouchEvent(event)
        }.getOrDefault(false)
    }

    /** Says how visible [pane] should be, from now on: 0 gone, 1 there, in between held back. */
    fun want(pane: Pane, alpha: Float) {
        slots[pane]?.wanted = alpha
    }

    /**
     * Puts [pane] somewhere. [distance] is how far that is from the viewer: a surface further away
     * than it was made for grows to match, so it keeps its angle and its text stays readable.
     */
    fun put(pane: Pane, placement: Placement, distance: Float = pane.distance, factor: Float = 1f) {
        val slot = slots[pane] ?: return
        val scale = distance / pane.distance * factor
        if (slot.placement != placement) {
            slot.placement = placement
            slot.entity.setComponent(Transform(placement.toPose()))
        }
        if (slot.scale != scale) {
            slot.scale = scale
            slot.entity.setComponent(Scale(Vector3(scale)))
        }
    }

    /** @param veil 1 normally; falls to 0 and back while everything is being moved. */
    fun update(deltaMs: Float, veil: Float) {
        for ((pane, slot) in slots) {
            val step = deltaMs / if (slot.wanted > slot.alpha) Tuning.PANE_IN else Tuning.PANE_OUT
            slot.alpha = if (slot.wanted > slot.alpha) {
                minOf(slot.wanted, slot.alpha + step)
            } else {
                maxOf(slot.wanted, slot.alpha - step)
            }
            val shown = slot.alpha > 0.001f
            if (shown != slot.visible) {
                slot.visible = shown
                slot.entity.setComponent(Visible(shown))
                slot.applied = -1f
            }
            if (!shown) continue
            if (pane.bent && !slot.bendTried) bend(pane, slot)
            val alpha = slot.alpha * veil
            if (alpha != slot.applied && tint(slot.entity, 1f, alpha)) slot.applied = alpha
        }
    }

    /**
     * Wraps a wing around the viewer. The SDK only offers this as an animation, so it runs in a
     * single millisecond while the surface is still fading in. If it cannot, the wing stays flat and
     * faces the viewer, which is nearly as good.
     */
    private fun bend(pane: Pane, slot: Slot) {
        if (sceneObject(slot.entity) == null) return
        slot.bendTried = true
        runCatching {
            slot.entity.setComponent(
                PanelQuadCylinderAnimation(
                    startTime = DataModel.getLocalDataModelTime(),
                    animationType = PanelQuadCylinderAnimationType.QUAD_TO_CYLINDER,
                    targetRadius = pane.distance,
                    durationInMs = 1L,
                ),
            )
            slot.bent = true
        }.onFailure { Timber.w(it, "%s stays flat", pane) }
    }

    private fun sceneObject(entity: Entity): PanelSceneObject? = runCatching {
        systems().findSystem<SceneObjectSystem>().getSceneObject(entity)?.getNow(null) as? PanelSceneObject
    }.getOrNull()

    /** False while the surface is still being made; the caller tries again next frame. */
    private fun tint(entity: Entity, brightness: Float, alpha: Float): Boolean {
        val layer = sceneObject(entity)?.layer ?: return false
        layer.setColorScaleBias(Vector4(brightness, brightness, brightness, alpha), Vector4(0f))
        return true
    }

    fun destroy() {
        slots.values.forEach { runCatching { it.entity.destroy() } }
        slots.clear()
        views.clear()
    }
}
