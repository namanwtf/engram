package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.theme.LocalDarkTheme
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

// The shared building blocks of the miuix look (D202): Home is drawn with them, and the other screens move to them screen by screen.
// Each one is drawn with miuix (Card, Button, Text, Icon) in the colours of EngramTheme, keeps a 48 dp touch target for anything that
// can be tapped, and says what it is to TalkBack.

/** The sizes the building blocks share, so a screen built from them lines up with Home. */
object BlockDefaults {
    /** The corner of a white card (miuix draws it as a squircle). */
    val CardRadius: Dp = 20.dp

    /** The corner of a capture tile in the grid: a little smaller than a card, so a column of tiles reads as one surface. */
    val TileRadius: Dp = 18.dp

    /** Space between the cards of a page, and the page's own side margin. */
    val Gap: Dp = 12.dp
    val PageMargin: Dp = 16.dp

    /** How far a list must leave room at its end for [FloatingBottomBar] to sit over it without covering the last row. */
    val BarClearance: Dp = 104.dp

    /** The same, for the taller bar of a large font size, where the switch has a row of its own above the round buttons. */
    val BarClearanceTall: Dp = 164.dp

    /** The fade from the content into the bar's solid page colour, above the bar's buttons. */
    val BarFade: Dp = 24.dp

    /** From this font scale on, a pair of buttons is stacked rather than side by side, and Home's bar gives its switch a row of its own. */
    const val LargeFontScale: Float = 1.3f

    /** The picture on the right half of an [EventCard] (D272): this tall, its corners a little rounder than a pill's. */
    val EventPictureHeight: Dp = 168.dp
    val EventPictureRadius: Dp = 14.dp
}

/** Whether the person chose a large font size (at least [BlockDefaults.LargeFontScale]): some rows then stack instead of squeezing. */
@Composable
fun largeFont(): Boolean = LocalDensity.current.fontScale >= BlockDefaults.LargeFontScale

/**
 * A small UPPERCASE, letter-spaced, grey label over a group of things ("NEEDS YOU", "TODAY"). With [onOpen] it shows a chevron on the
 * right and the whole line opens the full list ([openLabel] is what TalkBack says the tap does). TalkBack hears [text] as written, not
 * spelled out in capitals, and knows it as a heading. At a large font size a long label wraps (up to three lines) rather than being
 * cut; the chevron stays centred beside it.
 */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, onOpen: (() -> Unit)? = null, openLabel: String? = null) {
    val tap = if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = openLabel, onClick = onOpen) else Modifier
    Row(
        modifier.fillMaxWidth().heightIn(min = if (onOpen != null) Spacing.minTouch else 40.dp).then(tap)
            .semantics(mergeDescendants = true) { heading(); contentDescription = text }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text.uppercase(LocalConfiguration.current.locales[0]), modifier = Modifier.weight(1f), fontSize = 12.sp, fontWeight = FontWeight.Medium,
            letterSpacing = 0.1.em, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        if (onOpen != null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * A white card with big round corners, no outline and no shadow: the one surface of the miuix look. Rows inside it ([TaskRow], settings
 * rows) share it, so a group reads as one thing. [selected] draws a thin accent ring (what is open beside the list on a wide screen).
 */
@Composable
fun GroupCard(modifier: Modifier = Modifier, selected: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val ring = if (selected) Modifier.border(2.dp, MiuixTheme.colorScheme.primary, RoundedCornerShape(BlockDefaults.CardRadius)) else Modifier
    Card(modifier = modifier.fillMaxWidth().then(ring), cornerRadius = BlockDefaults.CardRadius, insideMargin = PaddingValues(0.dp), content = content)
}

/**
 * A small grey pill with an optional icon: a fact on a card ("Tomorrow, 10:00", a place, a site), or, with [onClick], a filter. A
 * filter that is on ([selected]) turns the accent colour; a pill that can be tapped keeps a 48 dp target around its 32 dp look.
 * [onPage]: the pill sits on the grey page rather than on a white card, so it is drawn white. [action]: a tap does something at once
 * ("Home" names a place) rather than turning a filter on, so TalkBack hears a button, not a tab. [trailingIcon]: a small icon after the
 * words, saying what a tap does (a pill that opens a choice); [onClickLabel]: what TalkBack says a tap does.
 */
@Composable
fun PillChip(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    onPage: Boolean = false,
    onClick: (() -> Unit)? = null,
    action: Boolean = false,
    trailingIcon: ImageVector? = null,
    onClickLabel: String? = null,
) {
    val colors = MiuixTheme.colorScheme
    val container = when {
        selected -> colors.tertiaryContainer
        onPage -> colors.surfaceContainer
        else -> colors.secondaryVariant
    }
    val content = if (selected) colors.onTertiaryContainer else colors.onSecondaryVariant
    val tap = if (onClick != null) {
        Modifier.minimumInteractiveComponentSize().clip(CircleShape)
            .then(if (action) Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick))
    } else Modifier
    Row(
        modifier.then(tap).clip(CircleShape).background(container).heightIn(min = 32.dp).padding(start = if (icon != null) 10.dp else 12.dp, end = if (trailingIcon != null) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
        Text(text, color = content, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (trailingIcon != null) Icon(trailingIcon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
    }
}

/**
 * A gentle prompt (save your backup words, finish setting up, say what matters): a title, a line of why, and two buttons side by side,
 * a grey one that puts it away ([dismissLabel]; [dismissDescription] names what is put away for TalkBack) and the accent one that does
 * it. Never a warning colour or an alarm icon: these are suggestions. With [emphasis] the [title] is one sentence with that part of it
 * in bold; [pictures] (overlapping previews, when the suggestion is about pictures) take the place of the [icon], except at a large
 * font size, where the words need the room.
 */
@Composable
fun SuggestionCard(
    title: String,
    body: String?,
    actionLabel: String,
    onAction: () -> Unit,
    dismissLabel: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    dismissDescription: String? = null,
    emphasis: String? = null,
    pictures: (@Composable () -> Unit)? = null,
) {
    GroupCard(modifier) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = if (pictures != null) Alignment.CenterVertically else Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // a sentence with its number in bold ("23 old screenshots you may not need", D273), or a title
                if (emphasis != null) Text(emphasized(title, emphasis), fontSize = 17.sp, modifier = Modifier.semantics { heading() })
                else Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
                if (!body.isNullOrBlank()) Text(body, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            if (pictures != null && !largeFont()) pictures()
            else if (icon != null) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(MiuixTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MiuixTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(22.dp))
                }
            }
        }
        CardButtons(
            listOf(CardButtonSpec(dismissLabel, onDismiss, description = dismissDescription), CardButtonSpec(actionLabel, onAction, primary = true)),
            Modifier.padding(12.dp),
        )
    }
}

/** [text] with [part] in semibold where it first appears. */
private fun emphasized(text: String, part: String): AnnotatedString = buildAnnotatedString {
    append(text)
    val at = text.indexOf(part)
    if (at >= 0) addStyle(SpanStyle(fontWeight = FontWeight.SemiBold), at, at + part.length)
}

/**
 * One thing to do, as a row inside a [GroupCard]: a circle on the left (a tap on it is [onCheck], said as [checkDescription], e.g. "I
 * replied: Riya asked about Friday"), the [title] and a small grey [line] (when, or why), and [trailing] (a "more" button). A tap on the
 * words is [onClick] (open what it is about). Without [onCheck] the circle is left out and [leading] (an icon) takes its place. The circle and the
 * words are each at least 48 dp high. [checked]: it is done, drawn as a filled circle with a tick and the words in grey, struck through
 * (a tap on the circle is then [onCheck] again: open it again).
 */
@Composable
fun TaskRow(
    title: String,
    modifier: Modifier = Modifier,
    line: String? = null,
    lineDescription: String? = null,
    onCheck: (() -> Unit)? = null,
    checkDescription: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    selected: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    checked: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(if (selected) colors.tertiaryContainer else Color.Transparent).heightIn(min = 60.dp)
            .padding(start = 4.dp, end = if (trailing != null) 0.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            onCheck != null -> CheckCircle(onCheck, checkDescription, checked)
            leading != null -> Box(Modifier.size(Spacing.minTouch), contentAlignment = Alignment.Center) { leading() }
            else -> Box(Modifier.size(width = 12.dp, height = 1.dp))
        }
        val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else Modifier
        Column(
            Modifier.weight(1f).heightIn(min = Spacing.minTouch).then(tap).semantics(mergeDescendants = true) {}.padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Text(
                title, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (checked) colors.onSurfaceVariantSummary else Color.Unspecified,
                textDecoration = if (checked) TextDecoration.LineThrough else null,
            )
            if (!line.isNullOrBlank()) Text(
                line, fontSize = 13.sp, color = colors.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = if (lineDescription != null) Modifier.semantics { contentDescription = lineDescription } else Modifier,
            )
        }
        trailing?.invoke()
    }
}

/** The circle of a [TaskRow]: a 48 dp target, a checkbox to TalkBack, done on one tap; [checked], filled with a tick. */
@Composable
private fun CheckCircle(onCheck: () -> Unit, description: String?, checked: Boolean) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier.size(Spacing.minTouch).clip(CircleShape)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onCheck() })
            .semantics { if (description != null) contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(colors.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(16.dp))
            }
        } else Box(Modifier.size(22.dp).border(1.5.dp, colors.onSurfaceVariantSummary, CircleShape))
    }
}

/**
 * A wide white card for something with a time and a place (a booking, an event): the [title] over its [PillChip]s ([pills], wrapped
 * in rows) on the left, the [picture] it was found in on the right half when there is one (D272; above the words, full width, at a
 * large font size), and [buttons] (two side by side, stacked at a large font size) at the bottom. Meant for a horizontal row; the
 * caller sets its width, and with [fillHeight] the card takes the row's height, so the cards of a row are all as tall. A tap is
 * [onClick], said to TalkBack as [onClickLabel]; a long press is [onLongClick] ([onLongClickLabel]), which opens the card's menu.
 * [note] is one small grey line under the pills; [menu] is drawn at the top right: a "more" button, or the menu a long press opens.
 * [selected]: an accent ring (open beside the list).
 */
@Composable
fun EventCard(
    title: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    pills: @Composable FlowRowScope.() -> Unit = {},
    picture: (@Composable () -> Unit)? = null,
    note: String? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    menu: (@Composable () -> Unit)? = null,
    buttons: List<CardButtonSpec> = emptyList(),
    fillHeight: Boolean = false,
) {
    val tap = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(
            role = Role.Button, onClickLabel = onClickLabel, onLongClick = onLongClick, onLongClickLabel = onLongClickLabel, onClick = onClick ?: {},
        )
    } else Modifier
    val words = @Composable { m: Modifier ->
        Column(m, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontSize = if (picture != null) 20.sp else 18.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = pills)
            if (!note.isNullOrBlank()) Text(note, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    GroupCard(if (fillHeight) modifier.fillMaxHeight() else modifier, selected = selected) {
        val shape = RoundedCornerShape(BlockDefaults.EventPictureRadius)
        when {
            picture == null -> Row(Modifier.then(tap).semantics(mergeDescendants = true) {}.padding(start = 16.dp, top = 12.dp, end = if (menu != null) 0.dp else 12.dp)) {
                words(Modifier.weight(1f).padding(top = 4.dp, end = 12.dp))
                menu?.invoke()
            }
            // at a large font size half a card is too narrow for the words: the picture goes above them
            largeFont() -> Column(Modifier.then(tap).semantics(mergeDescendants = true) {}.padding(start = 12.dp, top = 12.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().height(BlockDefaults.EventPictureHeight).clip(shape)) { picture() }
                Row { words(Modifier.weight(1f).padding(start = 4.dp)); menu?.invoke() }
            }
            else -> Row(Modifier.then(tap).semantics(mergeDescendants = true) {}.padding(start = 16.dp, top = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                words(Modifier.weight(1f).padding(top = 4.dp))
                Box(Modifier.weight(1f).height(BlockDefaults.EventPictureHeight).clip(shape)) { picture() }
                menu?.invoke()
            }
        }
        if (fillHeight) Spacer(Modifier.weight(1f))
        if (buttons.isNotEmpty()) CardButtons(buttons, Modifier.padding(12.dp)) else Box(Modifier.height(12.dp))
    }
}

/**
 * One button of a [SuggestionCard] or an [EventCard]: grey, or the accent when [primary]; [description] replaces [label] for TalkBack.
 * [enabled] false: shown but not tappable ("Saved").
 */
class CardButtonSpec(val label: String, val onClick: () -> Unit, val primary: Boolean = false, val description: String? = null, val enabled: Boolean = true)

/**
 * The buttons of a card: side by side, each as wide as its share, at least 48 dp high, the label on up to two lines. At a large font
 * size ([largeFont]) they are stacked, full width, the accent one first, so no label is cut.
 */
@Composable
fun CardButtons(buttons: List<CardButtonSpec>, modifier: Modifier = Modifier) {
    if (largeFont()) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in buttons.sortedByDescending { it.primary }) CardButton(b, Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in buttons) CardButton(b, Modifier.weight(1f))
        }
    }
}

@Composable
private fun CardButton(b: CardButtonSpec, modifier: Modifier) {
    val colors = MiuixTheme.colorScheme
    Button(
        onClick = b.onClick,
        enabled = b.enabled,
        modifier = modifier.heightIn(min = Spacing.minTouch).let { m -> if (b.description != null) m.semantics { contentDescription = b.description } else m },
        cornerRadius = 24.dp,
        // a button that cannot be tapped ("Saved") is grey with grey words that can still be read (D230): 5.45:1 in light, 4.71:1 in dark
        colors = when {
            !b.enabled -> ButtonDefaults.buttonColors(color = colors.secondaryVariant, disabledColor = colors.secondaryVariant)
            b.primary -> ButtonDefaults.buttonColorsPrimary()
            else -> ButtonDefaults.buttonColors()
        },
    ) {
        Text(
            b.label, fontSize = 15.sp, fontWeight = if (b.primary) FontWeight.Medium else null, maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = when {
                !b.enabled -> colors.onSurfaceVariantSummary
                b.primary -> colors.onPrimary
                else -> colors.onSecondaryVariant
            },
        )
    }
}

/**
 * The bar that floats at the bottom of Home over the content (D202): round buttons and a pill switch on the solid page colour, with a
 * short fade ([BlockDefaults.BarFade]) above it, so nothing that scrolls under it shows through around the buttons. [top], when given,
 * is a row of its own above the buttons (the switch, at a large font size). The list under it leaves [BlockDefaults.BarClearance]
 * ([BlockDefaults.BarClearanceTall] with [top]) free at its end.
 */
@Composable
fun FloatingBottomBar(modifier: Modifier = Modifier, top: (@Composable () -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    val page = MiuixTheme.colorScheme.surface
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(BlockDefaults.BarFade).background(Brush.verticalGradient(listOf(page.copy(alpha = 0f), page))))
        Column(Modifier.fillMaxWidth().background(page).padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            top?.invoke()
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * A round button of [FloatingBottomBar] (52 dp; 48 on a narrow pane): white (dark: the card colour), or the accent colour for the one
 * main action ("Add"). With [onHold], pressing and holding it is [onHold] (true) until the finger comes off (false), as "+" records a
 * voice note while held (D291); a tap is still [onClick], and is what TalkBack's double tap does.
 */
@Composable
fun BarButton(
    icon: ImageVector, contentDescription: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = false, size: Dp = 52.dp,
    onHold: ((pressed: Boolean) -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    val press = if (onHold == null) Modifier.clickable(role = Role.Button, onClick = onClick)
    else Modifier.tapOrHold(contentDescription, onTap = onClick, onHoldStart = { onHold(true) }, onHoldEnd = { onHold(false) })
    Box(
        modifier.size(size).clip(CircleShape).background(if (primary) colors.primary else colors.surfaceContainer)
            .then(press).semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (primary) colors.onPrimary else colors.onSurfaceContainer, modifier = Modifier.size(24.dp))
    }
}

/**
 * The pill switch of [FloatingBottomBar] ("For you" | "Captures"): the chosen part is a white pill (dark: a lighter grey) with its
 * name in black, and its icon in the accent colour where there is room for both; the others are grey on the grey track. When the track
 * is too narrow for every name (a narrow pane, a large font size), the parts not chosen show only their icon, and TalkBack still hears
 * their names. Each part is a tab to TalkBack, and its touch area is the whole height of the bar ([height]: 52 dp, or 48 on a narrow
 * pane), never less than 48 dp; only the white pill drawn in it is inset.
 */
@Composable
fun SegmentedPill(options: List<Pair<String, ImageVector?>>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, height: Dp = 52.dp) {
    val dark = LocalDarkTheme.current
    val colors = MiuixTheme.colorScheme
    // the track reads as a control on the page: #E3E3E3 on #F2F2F2, #2C2C2E on black
    val track = if (dark) Color(0xFF2C2C2E) else Color(0xFFE3E3E3)
    val chosen = if (dark) Color(0xFF4A4A4D) else Color.White
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val target = height.coerceAtLeast(Spacing.minTouch)
    BoxWithConstraints(modifier.height(target).clip(CircleShape).background(track)) {
        val roomy = maxWidth / options.size >= 88.dp * scale
        val iconOnly = target + 4.dp
        val iconWithName = if (roomy) maxWidth / options.size >= 116.dp * scale else maxWidth - (iconOnly * (options.size - 1)) >= 120.dp * scale
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, (label, icon) ->
                val on = i == selected
                val named = on || roomy
                val tint = if (on) colors.primary else colors.onSurfaceVariantSummary
                Box(
                    (if (named) Modifier.weight(1f) else Modifier.width(iconOnly)).fillMaxHeight().clip(CircleShape)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(i) })
                        .semantics(mergeDescendants = true) { if (!named) contentDescription = label }
                        .padding(4.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        Modifier.fillMaxSize().clip(CircleShape).background(if (on) chosen else Color.Transparent).padding(horizontal = if (named) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (icon != null && (iconWithName || !named)) {
                            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                            if (named) Box(Modifier.size(6.dp))
                        }
                        if (named) {
                            Text(
                                label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (on) colors.onSurface else colors.onSurfaceVariantSummary,
                                fontWeight = if (on) FontWeight.Medium else null,
                                autoSize = TextAutoSize.StepBased(minFontSize = 11.sp, maxFontSize = 15.sp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * A calm full page with nothing else on it (the lock screen, the first run): [top] sits about a fifth of the way down (a round
 * [badge] icon, a big title, a short line), [bottom] at the foot of the screen (one primary button, a text button for the other
 * choice); [badgeWarning] draws the badge in red on pale red, for a page that turns something away. On a wide screen the column stays [Spacing.readableWidth] wide at most, in the middle; when it does not fit, it scrolls.
 */
@Composable
fun CalmPage(
    modifier: Modifier = Modifier,
    badge: ImageVector? = null,
    badgeWarning: Boolean = false,
    top: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val height = maxHeight
        Column(
            Modifier.widthIn(max = 480.dp).fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = height)
                .padding(horizontal = Spacing.l, vertical = Spacing.l),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.fillMaxWidth().padding(top = height * 0.14f), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                if (badge != null) {
                    val colors = MiuixTheme.colorScheme
                    Box(Modifier.size(64.dp).clip(CircleShape).background(if (badgeWarning) colors.errorContainer else colors.tertiaryContainer), contentAlignment = Alignment.Center) {
                        Icon(badge, contentDescription = null, tint = if (badgeWarning) colors.error else colors.onTertiaryContainer, modifier = Modifier.size(32.dp))
                    }
                }
                top()
            }
            Column(Modifier.fillMaxWidth().padding(top = Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.s), content = bottom)
        }
    }
}

/** The big title of a [CalmPage] (32 sp), a heading to TalkBack. */
@Composable
fun CalmTitle(text: String) {
    Text(text, fontSize = 32.sp, fontWeight = FontWeight.Medium, modifier = Modifier.semantics { heading() })
}

/** The short line under a [CalmTitle]: grey, 17 sp. */
@Composable
fun CalmText(text: String, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary, live: Boolean = false) {
    Text(text, fontSize = 17.sp, color = color, modifier = if (live) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier)
}

/**
 * The one main button of a page: miuix, accent blue, full width, 52 dp. [busy] shows a small spinner in its place and keeps it from
 * being pressed twice. [primary] false draws the grey miuix button instead, for a choice that should not look like the way forward.
 */
@Composable
fun MainButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, busy: Boolean = false, primary: Boolean = true) {
    val working = stringResource(R.string.common_working)
    Button(
        onClick = onClick, enabled = enabled && !busy, cornerRadius = 26.dp,
        // while busy the spinner stands in for the words: TalkBack still hears what the button is, and that it is working
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).semantics { if (busy) { contentDescription = label; stateDescription = working } },
        // not yet tappable (Restore, "Open my memory" before the words are in): grey with grey words that can still be read (D230),
        // 5.45:1 in light, 4.71:1 in dark; busy keeps its colour, with the spinner in place of the words
        colors = when {
            !enabled -> ButtonDefaults.buttonColors(color = MiuixTheme.colorScheme.secondaryVariant, disabledColor = MiuixTheme.colorScheme.secondaryVariant)
            primary -> ButtonDefaults.buttonColorsPrimary()
            else -> ButtonDefaults.buttonColors()
        },
    ) {
        if (busy) InfiniteProgressIndicator(color = if (primary) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryVariant, size = 20.dp)
        else Text(
            label, fontSize = 17.sp, fontWeight = FontWeight.Medium,
            color = if (!enabled) MiuixTheme.colorScheme.onSurfaceVariantSummary else if (primary) MiuixTheme.colorScheme.onPrimary else MiuixTheme.colorScheme.onSecondaryVariant,
        )
    }
}

/** The other choice of a page, as plain accent text in a 48 dp target (a miuix text button with no fill). */
@Composable
fun QuietTextButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        text = label, onClick = onClick, enabled = enabled, modifier = modifier.heightIn(min = Spacing.minTouch),
        colors = ButtonDefaults.textButtonColors(
            color = Color.Transparent, disabledColor = Color.Transparent, textColor = MiuixTheme.colorScheme.primary,
            disabledTextColor = MiuixTheme.colorScheme.disabledOnSecondaryVariant,
        ),
    )
}
