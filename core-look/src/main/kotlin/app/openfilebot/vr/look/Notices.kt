package app.openfilebot.vr.look

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

enum class Tone { PLAIN, DONE, TROUBLE }

/** A sentence with a mark in front of it. The mark and the words carry the meaning; colour only agrees. */
@Composable
fun Note(text: String, modifier: Modifier = Modifier, tone: Tone = Tone.PLAIN, icon: ImageVector? = null) {
    val color = when (tone) {
        Tone.PLAIN -> Look.Ash
        Tone.DONE -> Look.Moss
        Tone.TROUBLE -> Look.Ember
    }
    val mark = icon ?: when (tone) {
        Tone.PLAIN -> Icons.Info
        Tone.DONE -> Icons.Check
        Tone.TROUBLE -> Icons.Warn
    }
    Row(modifier.semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.Top) {
        Glyph(mark, Modifier.padding(top = 1.dp), size = 21.dp, color = color)
        Spacer(Modifier.width(10.dp))
        Txt(text, style = Type.Label, color = if (tone == Tone.PLAIN) Look.Ash else Look.Paper)
    }
}

/** What a surface says when it has nothing to show, and what to do about it. */
@Composable
fun Quiet(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    Column(
        modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Glyph(icon, size = 40.dp, color = Look.Ash)
        Spacer(Modifier.height(16.dp))
        Txt(text, style = Type.Heading, align = TextAlign.Center)
        if (detail != null) {
            Spacer(Modifier.height(6.dp))
            Txt(detail, Modifier.widthIn(max = 420.dp), color = Look.Ash, align = TextAlign.Center)
        }
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            WordButton(action, onAction)
        }
    }
}

/**
 * A button that has to be meant: it fills while it is held and acts only when it is full. For things
 * that must not happen because a hand twitched.
 */
@Composable
fun HoldButton(
    text: String,
    onHeld: () -> Unit,
    modifier: Modifier = Modifier,
    forMs: Int = 2_000,
    icon: ImageVector? = null,
    grave: Boolean = false,
    enabled: Boolean = true,
) {
    val source = remember { MutableInteractionSource() }
    val over by source.collectIsHoveredAsState()
    val down by source.collectIsPressedAsState()
    val held by rememberUpdatedState(onHeld)
    val fill = remember { Animatable(0f) }
    val touch = LocalTouch.current
    LaunchedEffect(down, enabled) {
        if (down && enabled) {
            touch.onPress()
            fill.animateTo(1f, tween(forMs, easing = LinearEasing))
            touch.onPress()
            held()
            fill.snapTo(0f)
        } else {
            fill.animateTo(0f, tween(180))
        }
    }
    val lit = if (grave) Look.Ember else Look.Amber
    val back = Look.RaisedMore
    val rest = if (grave) Look.Ember else Look.Paper
    Box(
        modifier.heightIn(min = 56.dp).clip(Look.Round).background(back)
            .drawBehind { drawRect(lit.copy(alpha = 0.55f), size = Size(size.width * fill.value, size.height)) }
            .clickable(interactionSource = source, indication = null, enabled = enabled, role = Role.Button) {}
            // A screen reader cannot hold, and has already said what this does.
            .semantics {
                onClick(label = text) {
                    held()
                    true
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.padding(horizontal = 26.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val ink = followHand(over && !down, lit, rest)
            if (icon != null) {
                Glyph(icon, size = 22.dp, color = ink)
                Spacer(Modifier.width(10.dp))
            }
            Txt(text, style = Type.Strong, color = ink, maxLines = 2, align = TextAlign.Center)
        }
    }
}

/** Fills whatever it is in with a ring in the middle, for the first moments of something slow. */
@Composable
fun Waiting(text: String?, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Ring(size = 40.dp)
        if (text != null) {
            Spacer(Modifier.height(18.dp))
            Txt(text, color = Look.Ash, align = TextAlign.Center)
        }
    }
}
