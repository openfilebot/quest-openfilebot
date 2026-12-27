package app.openfilebot.vr.look

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * A round button. Under the hand it turns amber and its name appears above it (requirement C-08),
 * so the row stays quiet until you reach for it.
 *
 * @param on the thing it switches is on: shown by a filled icon or a lighter disc, never by amber.
 * @param named leaves room above for the name. Without it the name is only spoken.
 */
@Composable
fun RoundButton(
    icon: ImageVector,
    name: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = Look.Control,
    on: Boolean = false,
    enabled: Boolean = true,
    named: Boolean = true,
    rest: Color = Look.Raised,
    onHold: (() -> Unit)? = null,
) {
    Pressable(
        onPress = onPress,
        modifier = modifier,
        name = name,
        enabled = enabled,
        shape = null,
        onHold = onHold,
    ) { hand ->
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (named) {
                val shown by animateFloatAsState(if (hand.on) 1f else 0f, tween(if (hand.on) 60 else 160), label = "name")
                // Wider than the button without pushing its neighbours apart.
                Box(Modifier.width(size).height(NAME_HEIGHT), contentAlignment = Alignment.Center) {
                    Txt(
                        name,
                        modifier = Modifier.wrapContentWidth(unbounded = true).alpha(shown).clearAndSetSemantics { },
                        style = Type.Label,
                        maxLines = 1,
                    )
                }
            }
            val disc = followHand(hand.on, Look.Amber, if (on) Look.Paper else rest)
            val mark = followHand(hand.on, Look.Ink, if (on) Look.Ink else Look.Paper)
            Box(
                Modifier.size(size).background(disc, Look.Round).border(1.dp, Look.Edge, Look.Round),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(icon, size = size * 0.44f, color = mark)
            }
        }
    }
}

private val NAME_HEIGHT = 28.dp

/** A bare icon inside a surface, for controls that sit in a row of their own kind. */
@Composable
fun IconButton(
    icon: ImageVector,
    name: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = Look.Target,
    glyph: Dp = 26.dp,
    enabled: Boolean = true,
    on: Boolean = false,
) {
    Pressable(onPress = onPress, modifier = modifier.size(size), name = name, enabled = enabled) { hand ->
        val disc = followHand(hand.on, Look.Amber, if (on) Look.RaisedMore else Color.Transparent)
        Box(Modifier.fillMaxSize().background(disc, Look.Round), contentAlignment = Alignment.Center) {
            Glyph(icon, size = glyph, color = followHand(hand.on, Look.Ink, Look.Paper))
        }
    }
}

enum class Weight {
    /** The one thing this surface is for. At most one is on show. */
    MAIN,
    QUIET,

    /** Cannot be undone. */
    GRAVE,
}

/** A button that says what it does. */
@Composable
fun WordButton(
    text: String,
    onPress: () -> Unit,
    modifier: Modifier = Modifier,
    weight: Weight = Weight.QUIET,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    Pressable(
        onPress = { if (!busy) onPress() },
        modifier = modifier.heightIn(min = 56.dp),
        enabled = enabled,
    ) { hand ->
        val rest = if (weight == Weight.MAIN) Look.Paper else Look.RaisedMore
        val ink = when (weight) {
            Weight.MAIN -> Look.Ink
            Weight.QUIET -> Look.Paper
            Weight.GRAVE -> Look.Ember
        }
        val lit = if (weight == Weight.GRAVE) Look.Ember else Look.Amber
        val back = followHand(hand.on, lit, rest)
        val mark = followHand(hand.on, Look.Ink, ink)
        Row(
            Modifier.background(back, Look.Round).heightIn(min = 56.dp).padding(horizontal = 26.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (busy) {
                Ring(size = 20.dp, color = mark)
                Spacer(Modifier.width(10.dp))
            } else if (icon != null) {
                Glyph(icon, size = 22.dp, color = mark)
                Spacer(Modifier.width(10.dp))
            }
            Txt(text, style = Type.Strong, color = mark, maxLines = 2, align = TextAlign.Center)
        }
    }
}

/** One line of a list or a menu: an icon, a name, a second line, and whatever sits at the end. */
@Composable
fun Line(
    text: String,
    onPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
    detail: String? = null,
    icon: ImageVector? = null,
    chosen: Boolean = false,
    enabled: Boolean = true,
    weight: Weight = Weight.QUIET,
    onHold: (() -> Unit)? = null,
    holdName: String? = null,
    start: (@Composable (Hand) -> Unit)? = null,
    end: (@Composable RowScope.(Hand) -> Unit)? = null,
) {
    val body: @Composable (Hand) -> Unit = { hand ->
        val back = followHand(hand.on, Look.Amber, if (chosen) Look.RaisedMore else Color.Transparent)
        val first = followHand(hand.on, Look.Ink, if (weight == Weight.GRAVE) Look.Ember else Look.Paper)
        val second = followHand(hand.on, Look.Ink, Look.Ash)
        Row(
            Modifier.fillMaxWidth().background(back, Look.Picture).heightIn(min = 52.dp)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (start != null) {
                start(hand)
                Spacer(Modifier.width(14.dp))
            } else if (icon != null) {
                Glyph(icon, size = 22.dp, color = first)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Txt(text, style = Type.Strong, color = first, maxLines = 2)
                if (detail != null) Txt(detail, style = Type.Small, color = second, maxLines = 3)
            }
            if (end != null) {
                Spacer(Modifier.width(12.dp))
                end(hand)
            } else if (chosen) {
                Spacer(Modifier.width(12.dp))
                Glyph(Icons.Check, size = 22.dp, color = first)
            }
        }
    }
    if (onPress == null) {
        Box(modifier.fillMaxWidth()) { body(NoHand) }
    } else {
        Pressable(
            onPress = onPress,
            modifier = modifier.fillMaxWidth().semantics { selected = chosen },
            enabled = enabled,
            shape = Look.Picture,
            onHold = onHold,
            holdName = holdName,
        ) { hand -> body(hand) }
    }
}

private val NoHand = Hand(over = false, down = false)

/** A setting that is on or off. The whole line is the target, not just the switch. */
@Composable
fun SwitchLine(
    text: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    enabled: Boolean = true,
) {
    Pressable(
        onPress = { onChange(!on) },
        modifier = modifier.fillMaxWidth().semantics { stateDescription = if (on) "On" else "Off" },
        enabled = enabled,
        role = Role.Switch,
        shape = Look.Picture,
    ) { hand ->
        val back = followHand(hand.on, Look.Amber, Color.Transparent)
        val first = followHand(hand.on, Look.Ink, Look.Paper)
        val second = followHand(hand.on, Look.Ink, Look.Ash)
        Row(
            Modifier.fillMaxWidth().background(back, Look.Picture).heightIn(min = 52.dp)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Txt(text, style = Type.Strong, color = first, maxLines = 2)
                if (detail != null) Txt(detail, style = Type.Small, color = second, maxLines = 3)
            }
            Spacer(Modifier.width(16.dp))
            // Position and fill both say it, so it reads without colour.
            val slide by animateDpAsState(if (on) 24.dp else 0.dp, tween(120), label = "switch")
            val track = followHand(hand.on, if (on) Look.Ink else Color.Transparent, if (on) Look.Paper else Color.Transparent)
            val rim = followHand(hand.on, Look.Ink, if (on) Look.Paper else Look.Ash)
            val knob = followHand(hand.on, if (on) Look.Amber else Look.Ink, if (on) Look.Ink else Look.Ash)
            Box(
                Modifier.size(56.dp, 32.dp).background(track, Look.Round).border(2.dp, rim, Look.Round).padding(6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.offset { IntOffset(slide.roundToPx(), 0) }.size(20.dp).background(knob, Look.Round))
            }
        }
    }
}

/** A few choices, one of them made: `All | Groups`. */
@Composable
fun <T> Segments(
    options: List<Pair<T, String>>,
    chosen: T,
    onChoose: (T) -> Unit,
    modifier: Modifier = Modifier,
    stretch: Boolean = false,
) {
    Row(
        modifier.background(Look.Raised, Look.Round).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((value, text) in options) {
            val on = value == chosen
            Pressable(
                onPress = { if (!on) onChoose(value) },
                modifier = (if (stretch) Modifier.weight(1f) else Modifier).semantics { selected = on },
                role = Role.Tab,
            ) { hand ->
                val back = followHand(hand.on, Look.Amber, if (on) Look.Paper else Color.Transparent)
                val ink = followHand(hand.on, Look.Ink, if (on) Look.Ink else Look.Paper)
                Box(
                    // Stretched, the width is already given, and the padding only keeps a long word off the edge.
                    (if (stretch) Modifier.fillMaxWidth() else Modifier)
                        .background(back, Look.Round).heightIn(min = 44.dp).padding(horizontal = if (stretch) 8.dp else 16.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Txt(text, style = Type.Label, color = ink, maxLines = 1, align = TextAlign.Center)
                }
            }
        }
    }
}

/** A value with a step each way. Easier to hit from a distance than a slider, and exact. */
@Composable
fun Stepper(
    text: String,
    value: String,
    onLess: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    detail: String? = null,
    canLess: Boolean = true,
    canMore: Boolean = true,
) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Txt(text, style = Type.Strong, maxLines = 2)
            if (detail != null) Txt(detail, style = Type.Small, color = Look.Ash, maxLines = 2)
        }
        IconButton(Icons.Minus, "$text, less", onLess, enabled = canLess)
        Txt(value, Modifier.width(92.dp), style = Type.Digits, maxLines = 1, align = TextAlign.Center)
        IconButton(Icons.Plus, "$text, more", onMore, enabled = canMore)
    }
}
