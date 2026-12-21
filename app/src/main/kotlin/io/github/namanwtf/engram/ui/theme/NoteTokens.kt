package io.github.namanwtf.engram.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The look of a note as a typed object (D428), in one place: every colour, corner, space and text size the Note screen's blocks use
 * is named here, and the blocks read only these. A restyle is a change of this file. Colours come from the theme's roles (miuix, D201),
 * so light and dark follow on their own.
 */
object NoteTokens {
    // ---- corners ----------------------------------------------------------------------------------------------------------------
    /** A block of the note: the facts, the text, the way back. */
    val BlockRadius: Dp = 20.dp
    /** Atom's summary, a soft callout inside the page. */
    val CalloutRadius: Dp = 16.dp
    /** The note's picture. */
    val PictureRadius: Dp = 24.dp

    // ---- spaces -----------------------------------------------------------------------------------------------------------------
    /** Inside a block, around its content. */
    val BlockPadding: Dp = 16.dp
    /** Between a block's label and its first line. */
    val LabelGap: Dp = 6.dp
    /** Between the rows of the facts. */
    val FactRowGap: Dp = 10.dp
    /** The width of the facts' key column; a longer key wraps inside it. */
    val FactKeyWidth: Dp = 92.dp
    /** Between an icon and its words. */
    val IconGap: Dp = 10.dp
    /** The size of a block's small leading icon (who wrote it). */
    val LabelIcon: Dp = 16.dp
    /** The size of the mark of Atom's callout. */
    val CalloutIcon: Dp = 20.dp
    /** The round mark before a person, place, organisation or project, and before a related note (D430). */
    val AvatarSize: Dp = 36.dp
    /** The icon inside that mark. */
    val AvatarIcon: Dp = 20.dp
    /** The note's picture is at most this high until it is tapped (D431), so the title, the facts and the summary stay in sight. */
    val PictureMaxHeight: Dp = 240.dp
    /** The note's picture is at least this high. */
    val PictureMinHeight: Dp = 160.dp
    /** Between the rows of "Appears in" and of "Related notes" (each row is at least a touch target high). */
    val ListRowGap: Dp = 2.dp

    // ---- text -------------------------------------------------------------------------------------------------------------------
    val TitleSize: TextUnit = 24.sp
    val TitleLine: TextUnit = 30.sp
    val SubSize: TextUnit = 16.sp
    val SubLine: TextUnit = 22.sp
    val BodySize: TextUnit = 16.sp
    val BodyLine: TextUnit = 23.sp
    val FactSize: TextUnit = 15.sp
    val FactLine: TextUnit = 20.sp
    val LabelSize: TextUnit = 13.sp

    /** At most this many rows of facts, so the note's own words are never pushed far down. */
    const val MaxFactRows: Int = 6
    /** At most this many lines for one fact's value. */
    const val MaxFactLines: Int = 2
    /** At most this many people, places, organisations and projects under "Appears in"; the rest is a count (D430). */
    const val MaxAppearsIn: Int = 8

    // ---- colours (from the theme's roles) ------------------------------------------------------------------------------------------
    /** A block's surface: the card colour. */
    val block: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.surfaceContainer
    /** The words of a block. */
    val ink: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.onSurface
    /** A key, a label, a caption. */
    val muted: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.onSurfaceVariantSummary
    /** The accent: what can be tapped, and the mark of Atom's words. */
    val accent: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.primary
    /** Atom's callout: the accent, faint, over the card. */
    val calloutBackground: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.primary.copy(alpha = 0.10f)
    /** The person's own summary: a quiet tint, so theirs reads apart from Atom's and from what was captured. */
    val ownBackground: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.secondaryVariant
    /** A fact that asks for a look: a missed call (D431). */
    val alert: Color @Composable @ReadOnlyComposable get() = MiuixTheme.colorScheme.error
}
