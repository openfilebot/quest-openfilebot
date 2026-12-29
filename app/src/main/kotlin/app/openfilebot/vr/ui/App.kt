package app.openfilebot.vr.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import app.openfilebot.vr.Parts
import app.openfilebot.vr.look.LocalTouch
import app.openfilebot.vr.look.Touch
import app.openfilebot.vr.model.Account
import app.openfilebot.vr.model.Commands
import app.openfilebot.vr.model.Theatres
import app.openfilebot.vr.model.VrState
import app.openfilebot.vr.scene.Pane
import app.openfilebot.vr.watch.Reach
import app.openfilebot.vr.watch.WatchSession

/** Everything a surface can read, and the one thing it can ask to have done. */
@Stable
class App(
    val parts: Parts,
    val state: VrState,
    val session: WatchSession,
    val account: Account,
    val commands: Commands,
    val reach: Reach,
    val theatres: Theatres,
) {
    /**
     * Which surfaces are on show, including those fading out. A surface that is not draws nothing at
     * all, so ten hidden ones cost nothing while a film plays.
     */
    val onShow = mutableStateMapOf<Pane, Boolean>()

    // Kept here, not in the surfaces: the wall is where you left it when you come back from a film.
    val wall = LazyGridState()
    val channels = LazyListState()

    val touch = Touch(onPress = { commands.touched() })
}

val LocalApp = staticCompositionLocalOf<App> { error("no App above this") }

/** What each surface shows. */
@Composable
fun PaneContent(app: App, pane: Pane) {
    if (app.onShow[pane] != true) return
    CompositionLocalProvider(LocalApp provides app, LocalTouch provides app.touch) {
        Box(Modifier.fillMaxSize()) {
            when (pane) {
                Pane.CHANNELS -> ChannelsPane()
                Pane.WALL -> WallPane()
                Pane.YOURS -> YoursPane()
                Pane.DOCK -> DockPane()
                Pane.CARD -> CardPane()
                Pane.MARQUEE -> MarqueePane()
                Pane.BAR -> BarPane()
                Pane.MENU -> MenuPane()
                Pane.LINE_UP -> LineUpPane()
                Pane.READOUT -> ReadoutPane()
                Pane.CAPTIONS -> CaptionsPane()
                Pane.LENS -> LensPane()
            }
            if (pane in WINGS && app.state.card != null) StepBack(app)
        }
    }
}

/** A wing held back behind a card does nothing by itself: pressing it anywhere puts the card away. */
@Composable
private fun StepBack(app: App) {
    val source = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize().clickable(interactionSource = source, indication = null) { app.commands.closeCard() })
}

private val WINGS = setOf(Pane.CHANNELS, Pane.WALL, Pane.YOURS)
