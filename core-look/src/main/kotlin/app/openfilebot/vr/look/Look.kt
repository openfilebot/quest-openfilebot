package app.openfilebot.vr.look

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The look: *halation*. The film is the only bright thing, so nothing here is.
 *
 * One rule matters more than the rest: [Amber] is only ever where your hand is, or where you are in
 * a film. It is never decoration and never means "selected".
 */
object Look {
    val Ink = Color(0xFF1D1C1B)
    val Raised = Color(0xFF2A2826)
    val RaisedMore = Color(0xFF383532)

    /** Text. Never pure white: on a black field that burns. */
    val Paper = Color(0xFFEDE8E0)

    /** Second lines. 7:1 on [Ink]. */
    val Ash = Color(0xFFB7AFA4)

    val Amber = Color(0xFFDBBE73)

    /** Trouble. Always with a mark and a word. */
    val Ember = Color(0xFFE38B6F)

    /** Done. Always with a mark and a word. */
    val Moss = Color(0xFF9CC9A4)

    /** Marks out a surface against whatever is behind it, including a bright room. */
    val Edge = Color(0x14EDE8E0)

    val Surface = RoundedCornerShape(28.dp)
    val Block = RoundedCornerShape(20.dp)
    val Picture = RoundedCornerShape(14.dp)
    val Round = CircleShape

    /** Smallest thing that can be pointed at: 2.8°. */
    val Target = 48.dp

    /** Main controls: 3.5°. */
    val Control = 60.dp
}

/** One scale for every surface, because a dp is the same angle everywhere. 17 dp is about one degree. */
object Type {
    val Inter = FontFamily(
        Font(R.font.inter_regular, FontWeight.Normal),
        Font(R.font.inter_medium, FontWeight.Medium),
        Font(R.font.inter_semibold, FontWeight.SemiBold),
        Font(R.font.inter_bold, FontWeight.Bold),
    )

    private fun style(size: Int, line: Int, weight: FontWeight, features: String? = null) = TextStyle(
        fontFamily = Inter,
        fontSize = size.sp,
        lineHeight = line.sp,
        fontWeight = weight,
        fontFeatureSettings = features,
    )

    val Title = style(28, 34, FontWeight.SemiBold)
    val Heading = style(22, 28, FontWeight.SemiBold)
    val Body = style(18, 25, FontWeight.Normal)
    val Strong = style(18, 25, FontWeight.Medium)
    val Label = style(16, 21, FontWeight.Medium)

    /** The floor. Nothing is smaller. */
    val Small = style(15, 20, FontWeight.Normal)

    /** Times and amounts: digits that do not dance as they change. */
    val Digits = style(16, 21, FontWeight.Medium, "tnum")
    val BigDigits = style(28, 34, FontWeight.SemiBold, "tnum")

    /** Addresses, codes and recovery words, read character by character. */
    val Exact = style(17, 25, FontWeight.Medium, "tnum, ss01, zero")
}

/** What a press feels and sounds like. The theatre provides it; previews and tests get silence. */
@Immutable
class Touch(val onPress: () -> Unit = {}, val onPoint: () -> Unit = {})

val LocalTouch = staticCompositionLocalOf { Touch() }
