package io.github.namanwtf.engram.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

// The building blocks of the content pages (D210): a page with the HyperOS large title, the small bar of a single capture, a row of
// a white card, a quiet row that folds something away, and a calm dialog. Drawn with miuix, 48 dp targets, named for TalkBack.

/**
 * A secondary page in the HyperOS look (a brief, a Settings page): miuix's large title on the grey page, which folds into the bar as
 * the content scrolls (the content's scrolling reaches the bar through nested scrolling, so [content] only has to scroll), a back
 * arrow when [onBack] is given, and round [actions] on the right ([PageIconButton]).
 */
@Composable
fun LargeTitlePage(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String = "",
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    val behavior = MiuixScrollBehavior()
    Column(modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).nestedScroll(behavior.nestedScrollConnection)) {
        TopAppBar(
            title = title,
            subtitle = subtitle,
            navigationIcon = { if (onBack != null) BackButton(onBack) },
            actions = actions,
            scrollBehavior = behavior,
            // the back arrow sits where HyperOS puts it; the title lines up with the cards below
            navigationIconPadding = 4.dp,
            actionIconPadding = 4.dp,
            titlePadding = BlockDefaults.PageMargin + 4.dp,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

/**
 * The small bar of a page that opens one thing (an item): a back arrow, the [title] in one line, round [actions]. Its body scrolls
 * under it on the same grey page.
 */
@Composable
fun SmallTitlePage(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) {
    Column(modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        SmallTopAppBar(
            title = title,
            navigationIcon = { if (onBack != null) BackButton(onBack) },
            actions = actions,
            navigationIconPadding = 4.dp,
            actionIconPadding = 4.dp,
            titlePadding = BlockDefaults.PageMargin + 4.dp,
        )
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    PageIconButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), onBack)
}

/** A round 48 dp icon button of a page's bar (or of a card), named [description] for TalkBack. [tint]: the icon's colour. */
@Composable
fun PageIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = MiuixTheme.colorScheme.onSurface) {
    Box(
        modifier.size(Spacing.minTouch).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
    }
}

/**
 * One row of a white card ([GroupCard]): an [icon] in a soft round badge, the [label] and an optional grey [line], and on the right a
 * chevron (when [chevron]) or [trailing]. The whole row is one 56 dp target. [destructive]: the words and the icon in red (Forget).
 * [accent]: the words in the accent colour (a link to another page).
 */
@Composable
fun CardRow(
    label: String,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    line: String? = null,
    destructive: Boolean = false,
    accent: Boolean = false,
    chevron: Boolean = false,
    onClickLabel: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = MiuixTheme.colorScheme
    val textColor = when {
        destructive -> colors.error
        accent -> colors.primary
        else -> colors.onSurface
    }
    val tap = if (onClick != null) Modifier.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else Modifier
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).then(tap).semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (icon != null) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(if (destructive) colors.errorContainer else colors.secondaryVariant),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = if (destructive) colors.error else colors.onSurfaceSecondary, modifier = Modifier.size(20.dp)) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, fontSize = 16.sp, color = textColor, fontWeight = if (accent) FontWeight.Medium else null)
            if (!line.isNullOrBlank()) Text(line, fontSize = 13.sp, color = colors.onSurfaceVariantSummary)
        }
        if (trailing != null) trailing()
        else if (chevron) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
    }
}

/**
 * A quiet row that folds [content] away ("Why Engram noticed this"): the [label], a small grey chevron, and TalkBack hears whether it
 * is open. Meant as the last row of a white card; [content] shows under it inside the same card.
 */
@Composable
fun FoldRow(label: String, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier, line: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val state = stringResource(if (open) R.string.state_open else R.string.state_closed)
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onToggle)
                .semantics(mergeDescendants = true) { stateDescription = state }.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontSize = 16.sp)
                if (!line.isNullOrBlank()) Text(line, fontSize = 13.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        AnimatedVisibility(open) { Column(Modifier.fillMaxWidth(), content = content) }
    }
}

/** A thin line between the rows of a card, from where the words start. */
@Composable
fun RowDivider(modifier: Modifier = Modifier, start: androidx.compose.ui.unit.Dp = 16.dp) {
    Box(modifier.padding(start = start).fillMaxWidth().heightIn(min = 0.5.dp, max = 0.5.dp).background(MiuixTheme.colorScheme.dividerLine))
}

/** One button of a [CalmDialog]: grey; the accent for the way forward ([primary]); red words for what deletes ([destructive]). */
class DialogButton(val label: String, val onClick: () -> Unit, val primary: Boolean = false, val destructive: Boolean = false, val enabled: Boolean = true)

/**
 * A miuix dialog in the calm look: the [title], an optional [text] under it, [content] (a field, choices), and its [buttons] side by
 * side (stacked at a large font size), each at least 48 dp high. A tap outside or back is [onDismiss]. The window inherits the
 * activity's "hide in screenshots" flag, as Material's dialogs did.
 */
@Composable
fun CalmDialog(
    title: String,
    onDismiss: () -> Unit,
    buttons: List<DialogButton>,
    text: String? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    WindowDialog(show = true, title = title, summary = text, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            if (content != null) {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s), content = content)
            }
            DialogButtons(buttons)
        }
    }
}

@Composable
private fun DialogButtons(buttons: List<DialogButton>) {
    val stacked = largeFont() || buttons.size > 2
    val content: @Composable (DialogButton, Modifier) -> Unit = { b, m ->
        Button(
            onClick = b.onClick, enabled = b.enabled, modifier = m.heightIn(min = Spacing.minTouch), cornerRadius = 24.dp,
            colors = if (b.primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
        ) {
            val colors = MiuixTheme.colorScheme
            Text(
                b.label, fontSize = 16.sp, textAlign = TextAlign.Center, fontWeight = if (b.primary || b.destructive) FontWeight.Medium else null,
                color = when {
                    !b.enabled -> if (b.primary) colors.disabledOnPrimaryButton else colors.disabledOnSecondaryVariant
                    b.primary -> colors.onPrimary
                    b.destructive -> colors.error
                    else -> colors.onSecondaryVariant
                },
            )
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (b in buttons.sortedByDescending { it.primary || it.destructive }) content(b, Modifier.fillMaxWidth())
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (b in buttons) content(b, Modifier.weight(1f))
        }
    }
}

/** "Cancel" and a confirm button: the calm confirmation of an action, red words when it deletes ([destructive]). */
@Composable
fun CalmConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    CalmDialog(
        title = title, text = text, onDismiss = onDismiss,
        buttons = listOf(
            DialogButton(stringResource(R.string.action_cancel), onDismiss),
            DialogButton(confirmLabel, onConfirm, primary = !destructive, destructive = destructive),
        ),
    )
}

/**
 * A miuix text field in the calm look: a soft grey box with round corners and the [label] inside it until something is typed
 * ([floatingLabel]: the label stays, small, above the words, for a field that starts filled in). [large]: the 20 sp words of a note
 * being written (the capture sheet). [error]: a line in red under the field, read out by TalkBack, and a red edge. [words]: backup
 * words are typed here, so the keyboard is a password one (no suggestions, no learning, no capitals).
 */
@Composable
fun CalmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = false,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 12,
    large: Boolean = false,
    floatingLabel: Boolean = false,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    error: String? = null,
    enabled: Boolean = true,
    words: Boolean = false,
) {
    val colors = MiuixTheme.colorScheme
    val field = @Composable { m: Modifier ->
        TextField(
            value = value, onValueChange = onValueChange, label = label, useLabelAsPlaceholder = !floatingLabel, enabled = enabled,
            singleLine = singleLine, minLines = minLines, maxLines = maxLines, cornerRadius = 16.dp,
            // the label is the field's name until something is typed: in the readable grey (4.5:1, D201), not miuix's lighter one
            colors = TextFieldDefaults.textFieldColors(labelColor = colors.onSurfaceVariantSummary),
            keyboardOptions = if (words) {
                androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None, autoCorrectEnabled = false,
                    keyboardType = androidx.compose.ui.text.input.KeyboardType.Password,
                )
            } else keyboardOptions,
            textStyle = if (large) MiuixTheme.textStyles.title4.copy(fontSize = 20.sp, color = colors.onSurface) else MiuixTheme.textStyles.main.copy(color = colors.onSurface),
            modifier = m.fillMaxWidth().heightIn(min = Spacing.minTouch)
                .then(if (error != null) Modifier.border(1.dp, colors.error, RoundedCornerShape(16.dp)).semantics { error(error) } else Modifier),
        )
    }
    if (error == null) field(modifier)
    else Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        field(Modifier)
        Text(error, fontSize = 14.sp, color = colors.error, modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
    }
}

/** A big friendly sentence at the top of a page (like Home's headline): 26 sp, a heading to TalkBack. */
@Composable
fun PageHeadline(text: androidx.compose.ui.text.AnnotatedString, modifier: Modifier = Modifier) {
    Text(text, fontSize = 26.sp, modifier = modifier.semantics { heading() })
}

/** A soft round badge with an icon in it, as on the suggestion cards: the accent on pale blue. */
@Composable
fun SoftBadge(icon: ImageVector, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 40.dp) {
    Box(modifier.size(size).clip(RoundedCornerShape(50)).background(MiuixTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = MiuixTheme.colorScheme.onTertiaryContainer, modifier = Modifier.size(size * 0.55f))
    }
}

/**
 * A pill that leads somewhere (the date of a capture opens its day): drawn like [PillChip] with its words in the accent colour, a
 * button to TalkBack ([onClickLabel] says where it goes), with a 48 dp target around its 32 dp look.
 */
@Composable
fun LinkPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, onClickLabel: String? = null) {
    val colors = MiuixTheme.colorScheme
    Row(
        modifier.minimumInteractiveComponentSize().clip(CircleShape).clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
            .background(colors.tertiaryContainer).heightIn(min = 32.dp).padding(start = if (icon != null) 10.dp else 12.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = colors.onTertiaryContainer, modifier = Modifier.size(16.dp))
        Text(text, color = colors.onTertiaryContainer, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The icon of a kind of fact Engram finds ("date", "person", "place", ...), for its pill; null for a kind with none. */
fun extractionIcon(kind: String): ImageVector? = when (kind) {
    "date" -> Icons.Outlined.Schedule
    "person" -> Icons.Outlined.Person
    "org" -> Icons.Outlined.Business
    "place" -> Icons.Outlined.Place
    "booking" -> Icons.Outlined.ConfirmationNumber
    "amount" -> Icons.Outlined.Payments
    else -> null
}

/**
 * One row of a white card that is drawn row by row in a lazy list (search results on Home, a brief): the [index]th of [count] rows gets
 * the card's white and, when it is the first or the last, the card's round corners, so the rows read as one [GroupCard] while the list
 * still only draws what is on screen.
 */
fun Modifier.cardSlice(index: Int, count: Int, color: Color): Modifier {
    val r = BlockDefaults.CardRadius
    val shape = RoundedCornerShape(
        topStart = if (index == 0) r else 0.dp, topEnd = if (index == 0) r else 0.dp,
        bottomStart = if (index == count - 1) r else 0.dp, bottomEnd = if (index == count - 1) r else 0.dp,
    )
    return this.fillMaxWidth().clip(shape).background(color)
}

/**
 * A round white field on the grey page with a search icon and a close button (named for TalkBack): the search of Memory. [focusNow]:
 * the keyboard comes up at once.
 */
@Composable
fun CalmSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    closeLabel: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    focusNow: Boolean = false,
    /** The keyboard's search key: this, when given (Ask, D432); else it only puts the keyboard away. */
    onSubmit: (() -> Unit)? = null,
    icon: androidx.compose.ui.graphics.vector.ImageVector = androidx.compose.material.icons.Icons.Outlined.Search,
) {
    val colors = MiuixTheme.colorScheme
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    val requester = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (focusNow) runCatching { requester.requestFocus() } }
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(CircleShape).background(colors.surfaceContainer).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f).padding(horizontal = 10.dp), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, fontSize = 16.sp, color = colors.onSurfaceVariantSummary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            androidx.compose.foundation.text.BasicTextField(
                value = value, onValueChange = onValueChange, singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 16.sp, color = colors.onSurface),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onSubmit?.invoke(); focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester).semantics { contentDescription = placeholder },
            )
        }
        PageIconButton(androidx.compose.material.icons.Icons.Outlined.Close, closeLabel, onClose, tint = colors.onSurfaceSecondary)
    }
}
