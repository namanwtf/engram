package io.github.namanwtf.engram.ui.theme

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The look of the Today screen (D432), in one place, as [NoteTokens] is the Note screen's: a restyle is a change of this file. Its cards
 * are the Note screen's blocks (corner, padding) so the two read as one design; colours come from the theme's roles.
 */
object TodayTokens {
    /** A group's card: the Note screen's block corner. */
    val CardRadius: Dp get() = NoteTokens.BlockRadius
    /** Between the groups of the day. */
    val GroupGap: Dp = 12.dp
    /** Room at the end of the list for the Add button. */
    val EndRoom: Dp = 96.dp
    /** The start of a row's divider: past the row's picture or icon. */
    val RowDividerStart: Dp = 74.dp
    /** A group shows at most this many notes at first; "Show N more" shows the rest in place. */
    const val GroupFirst: Int = 5
}
