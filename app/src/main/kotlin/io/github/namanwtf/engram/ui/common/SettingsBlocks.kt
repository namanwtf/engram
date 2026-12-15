package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.basic.Check
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

// The building blocks of the HyperOS settings look (D221, D222): Settings, its pages, setup, what matters, open loops and a person are
// drawn with them. A page has a large title that collapses into its bar as it scrolls; under it, white grouped cards with a small grey
// title over each group; inside a card, miuix rows (an arrow, a switch, a choice, a dropdown) with a 48 dp target and one TalkBack node
// each; under a group, a short grey footnote. Long explanations sit behind a "Learn more" row and open in a calm dialog.

/** The sizes of the settings blocks. */
object PageDefaults {
    /** How far the list scrolls before the small title shows in the bar (the large one has gone under it by then). */
    val CollapseAt: Dp = 40.dp

    /** The room a page leaves at its end, so its last card is not under the gesture bar or a floating message. */
    val EndRoom: Dp = 96.dp
}

/**
 * A secondary page in the HyperOS look (D221): a bar with the back arrow, [actions] on the right and a small title that appears once
 * the page has scrolled, and under it a list that starts with the large [title] (32 sp, a heading to TalkBack). The rows of the page
 * are [content]; [bottomBar] stays at the foot (the buttons of a review), above the content. On a wide window the list stays at a
 * readable width in the middle.
 *
 * The small title is hidden from TalkBack while the large one is on screen, so the page's name is read once.
 */
@Composable
fun LargeTitlePage(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    state: LazyListState = rememberLazyListState(),
    bottomBar: (@Composable () -> Unit)? = null,
    content: LazyListScope.() -> Unit,
) {
    val threshold = with(LocalDensity.current) { PageDefaults.CollapseAt.roundToPx() }
    val collapsed by remember(state, threshold) {
        derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > threshold }
    }
    Column(modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).heightIn(min = 56.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(Spacing.minTouch)) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.action_back), tint = MiuixTheme.colorScheme.onSurface)
                }
            } else Box(Modifier.size(width = 12.dp, height = Spacing.minTouch))
            Text(
                title, fontSize = 18.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp).alpha(if (collapsed) 1f else 0f)
                    .then(if (collapsed) Modifier.semantics { heading() } else Modifier.clearAndSetSemantics { }),
            )
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = Spacing.readableWidth).fillMaxSize(),
                state = state,
                contentPadding = PaddingValues(start = BlockDefaults.PageMargin, end = BlockDefaults.PageMargin, bottom = if (bottomBar != null) Spacing.m else PageDefaults.EndRoom),
            ) {
                item(key = "large-title") {
                    Text(
                        title, fontSize = 32.sp, modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp).semantics { heading() },
                    )
                }
                content()
            }
        }
        if (bottomBar != null) Box(Modifier.fillMaxWidth().background(MiuixTheme.colorScheme.surface)) { bottomBar() }
    }
}

/**
 * The small grey title over a group of rows (miuix's SmallTitle, in a grey that passes 4.5:1 on the page), a heading to TalkBack.
 * [first]: the first group under the large title, with less space above it.
 */
@Composable
fun GroupTitle(text: String, modifier: Modifier = Modifier, first: Boolean = false) {
    Text(
        text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (first) 4.dp else 20.dp, bottom = 8.dp).semantics { heading() },
    )
}

/**
 * A group of settings: an optional [title] ([GroupTitle]) over a white [GroupCard] of rows, and an optional [footer] ([Footnote]) under
 * it. Use it inside a [LargeTitlePage] item.
 */
@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    title: String? = null,
    footer: String? = null,
    first: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth()) {
        if (title != null) GroupTitle(title, first = first) else Box(Modifier.heightIn(min = if (first) 0.dp else 12.dp))
        GroupCard(content = content)
        if (footer != null) Footnote(footer)
    }
}

/** A short grey line under a group or at the foot of a page (12 dp in from the card's edge). [center] for the last line of a page. */
@Composable
fun Footnote(text: String, modifier: Modifier = Modifier, center: Boolean = false, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary) {
    Text(
        text, fontSize = 13.sp, color = color, textAlign = if (center) TextAlign.Center else TextAlign.Start,
        modifier = modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
    )
}

/** The round soft-blue icon at the start of a row (D222): the accent on a pale blue, never an alarm colour. */
@Composable
fun RowIcon(icon: ImageVector, destructive: Boolean = false) {
    val colors = MiuixTheme.colorScheme
    Box(
        Modifier.size(36.dp).clip(CircleShape).background(if (destructive) colors.errorContainer else colors.tertiaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (destructive) colors.error else colors.onTertiaryContainer, modifier = Modifier.size(20.dp))
    }
}

/**
 * A row that opens something (miuix's ArrowPreference): [title], an optional grey [summary], an optional [value] on the right before the
 * arrow, and an optional [icon]. [destructive] writes the title in red (forgetting). [selected] marks the row whose page is open beside
 * the list on a wide screen. The whole row is one 56 dp target and one TalkBack node.
 */
@Composable
fun ArrowRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    value: String? = null,
    icon: ImageVector? = null,
    destructive: Boolean = false,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MiuixTheme.colorScheme
    ArrowPreference(
        title = title,
        modifier = modifier.background(if (selected) colors.tertiaryContainer else Color.Transparent),
        titleColor = BasicComponentDefaults.titleColor(color = if (destructive) colors.error else colors.onSurface),
        summary = summary,
        summaryColor = BasicComponentDefaults.summaryColor(),
        startAction = icon?.let { i -> { RowIcon(i, destructive) } },
        endActions = {
            if (value != null) Text(value, fontSize = 14.sp, color = colors.onSurfaceVariantSummary, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
        },
        onClick = onClick,
        enabled = enabled,
    )
}

/**
 * A row that is a switch as a whole (miuix's switch, drawn in a BasicComponent): the row is the one TalkBack node, a switch with its
 * on or off state, so the switch is never a second, smaller target. [info] adds a 48 dp "About" button before the switch (named
 * [infoDescription]) that opens the longer explanation; [warning] is a line in red under the summary (access that was lost).
 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    summary: String? = null,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    warning: String? = null,
    info: (() -> Unit)? = null,
    infoDescription: String? = null,
) {
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        modifier = modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        startAction = icon?.let { i -> { RowIcon(i) } },
        endActions = {
            if (info != null) {
                IconButton(onClick = info, modifier = Modifier.size(Spacing.minTouch).semantics { if (infoDescription != null) contentDescription = infoDescription }) {
                    Icon(Icons.Outlined.Info, contentDescription = null, tint = colors.onSurfaceVariantSummary, modifier = Modifier.size(20.dp))
                }
            }
            Switch(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.align(Alignment.CenterVertically))
        },
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = if (enabled) colors.onSurface else colors.disabledOnSecondaryVariant)
        if (summary != null) Text(summary, fontSize = 14.sp, color = if (enabled) colors.onSurfaceVariantSummary else colors.disabledOnSecondaryVariant)
        if (warning != null) Text(warning, fontSize = 14.sp, color = colors.error)
    }
}

/**
 * One choice of a few, as a row (D222): [title], an optional [summary], and the accent check on the right when [selected]. A radio
 * button to TalkBack; put the rows of one choice in one [SettingsGroup].
 */
@Composable
fun ChoiceRow(title: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true) {
    val colors = MiuixTheme.colorScheme
    BasicComponent(
        modifier = modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
        endActions = {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (selected) Icon(MiuixIcons.Basic.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(20.dp))
            }
        },
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = if (selected) colors.primary else colors.onSurface)
        if (summary != null) Text(summary, fontSize = 14.sp, color = colors.onSurfaceVariantSummary)
    }
}

/**
 * A choice of a few short options in one row (miuix's dropdown preference): the chosen one is written on the right and a tap opens the
 * list in a popup. The value is drawn in the readable grey of a summary rather than miuix's lighter one, so it passes 4.5:1 (D201).
 */
@Composable
fun DropdownRow(title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, summary: String? = null, enabled: Boolean = true) {
    val colors = MiuixTheme.colorScheme
    MiuixTheme(colors = colors.copy(onSurfaceVariantActions = colors.onSurfaceVariantSummary)) {
        WindowDropdownPreference(
            items = options, selectedIndex = selected, title = title, modifier = modifier, summary = summary, enabled = enabled,
            onSelectedIndexChange = onSelect,
        )
    }
}

/** A line of text inside a card (a status, a count, a note), 16 dp in; [color] for an error, [live] read out by TalkBack when it changes. */
@Composable
fun TextRow(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = MiuixTheme.colorScheme.onSurface,
    small: Boolean = false,
    live: Boolean = false,
) {
    Text(
        text, fontSize = if (small) 14.sp else 16.sp, color = color,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).let { m -> if (live) m.semantics { liveRegion = LiveRegionMode.Polite } else m },
    )
}

/** The grey line of a [TextRow]-like note inside a card. */
@Composable
fun NoteRow(text: String, modifier: Modifier = Modifier, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary) =
    TextRow(text, modifier, color = color, small = true)

/** A fact inside a card that cannot be tapped: [title] on the left, [value] on the right in grey; one TalkBack node. */
@Composable
fun ValueRow(title: String, value: String, modifier: Modifier = Modifier) {
    BasicComponent(
        modifier = modifier.semantics(mergeDescendants = true) {},
        endActions = { Text(value, fontSize = 15.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, textAlign = TextAlign.End) },
    ) {
        Text(title, fontSize = 16.sp, color = MiuixTheme.colorScheme.onSurface)
    }
}

/** A row of small miuix buttons inside a card (16 dp in), wrapping onto more lines when they do not fit, each at least 48 dp high. */
@Composable
fun RowButtons(modifier: Modifier = Modifier, content: @Composable FlowRowScope.() -> Unit) {
    FlowRow(
        modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content,
    )
}

/**
 * A small miuix button for a card: grey, or the accent ([primary]), or grey with red words ([destructive]: forgetting, removing).
 * [description] replaces [label] for TalkBack where the label alone would be unclear ("Import" of which file).
 */
@Composable
fun SmallButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    description: String? = null,
) {
    val colors = MiuixTheme.colorScheme
    Button(
        onClick = onClick, enabled = enabled, cornerRadius = 20.dp, minHeight = Spacing.minTouch,
        insideMargin = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
        colors = if (primary) ButtonDefaults.buttonColorsPrimary() else ButtonDefaults.buttonColors(),
        modifier = modifier.minimumInteractiveComponentSize().let { m -> if (description != null) m.semantics { contentDescription = description } else m },
    ) {
        Text(
            label, fontSize = 15.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center,
            color = when {
                !enabled -> if (primary) colors.disabledOnPrimaryButton else colors.disabledOnSecondaryVariant
                primary -> colors.onPrimary
                destructive -> colors.error
                else -> colors.onSecondaryVariant
            },
        )
    }
}

/**
 * "Learn more": a quiet row that opens [body] (a longer explanation that used to sit on the page) in a [CalmDialog] titled [title].
 * [label] names the row; the default is "Learn more".
 */
@Composable
fun LearnMoreRow(title: String, body: String, modifier: Modifier = Modifier, label: String? = null) {
    var open by remember { mutableStateOf(false) }
    ArrowRow(label ?: stringResource(R.string.ui_learn_more), onClick = { open = true }, modifier = modifier)
    if (open) InfoDialog(title, body) { open = false }
}

/**
 * A miuix dialog (WindowDialog: at the bottom of a phone, in the middle of a wide screen), shown while it is in the composition.
 * [onDismiss] is a tap outside or back. The content is the buttons and anything else; use [DialogButtons] for the usual pair.
 */
@Composable
fun CalmDialog(title: String, onDismiss: () -> Unit, summary: String? = null, content: @Composable ColumnScope.() -> Unit) {
    WindowDialog(show = true, title = title, summary = summary, onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

/**
 * The two buttons of a dialog, side by side (stacked at a large font size): grey [cancelLabel] and [confirmLabel], the accent one, or
 * grey with red words when [destructive]. [confirmEnabled] false greys it out (a phrase not typed yet).
 */
@Composable
fun DialogButtons(
    confirmLabel: String,
    onConfirm: () -> Unit,
    onCancel: (() -> Unit)?,
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    cancelLabel: String = stringResource(R.string.action_cancel),
) {
    val buttons = @Composable { m: Modifier, cancelFirst: Boolean ->
        val cancel = @Composable { if (onCancel != null) SmallButton(cancelLabel, onCancel, modifier = m) }
        val confirm = @Composable { SmallButton(confirmLabel, onConfirm, modifier = m, primary = !destructive, destructive = destructive, enabled = confirmEnabled) }
        if (cancelFirst) { cancel(); confirm() } else { confirm(); cancel() }
    }
    if (largeFont() || onCancel == null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons(Modifier.fillMaxWidth(), false) }
    else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons(Modifier.weight(1f), true) }
}

/** A plain explanation in a [CalmDialog], with one "Close" button. */
@Composable
fun InfoDialog(title: String, body: String, onDismiss: () -> Unit) {
    CalmDialog(title, onDismiss) {
        DialogText(body)
        SmallButton(stringResource(R.string.action_close), onDismiss, modifier = Modifier.fillMaxWidth())
    }
}

/** The text of a [CalmDialog]: 16 sp, in the grey of a summary, scrolled by the dialog when it is long. */
@Composable
fun DialogText(text: String, color: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary) {
    Text(text, fontSize = 16.sp, color = color, modifier = Modifier.fillMaxWidth())
}

/**
 * "Are you sure?" in the calm look (D224): [title], [text] and the two buttons. [destructive] writes the confirm button's words in red
 * (forgetting); the question and its words are the same as before, only calmer.
 */
@Composable
fun CalmConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    CalmDialog(title, onDismiss) {
        DialogText(text)
        DialogButtons(confirmLabel, onConfirm, onDismiss, destructive = destructive)
    }
}

/**
 * For what cannot be undone (forget everything, delete the memory), as safe as before (D224): the button works only once the exact
 * [phrase] is typed, case aside.
 */
@Composable
fun CalmTypedConfirmDialog(
    title: String,
    text: String,
    phrase: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    var typed by remember { mutableStateOf("") }
    val matches = typed.trim().equals(phrase, ignoreCase = true)
    CalmDialog(title, onDismiss) {
        DialogText(text)
        DialogText(stringResource(R.string.typed_confirm_prompt, phrase), color = MiuixTheme.colorScheme.onSurface)
        CalmTextField(typed, { typed = it }, label = stringResource(R.string.ui_typed_confirm_field), singleLine = true, onCard = false)
        DialogButtons(confirmLabel, onConfirm, onDismiss, destructive = true, confirmEnabled = matches)
    }
}

/**
 * A miuix text field with a label that passes 4.5:1 and is said by TalkBack, and an [error] line in red under it (read out when it
 * appears). [onCard] false: the field sits on a white surface (a card, a dialog), so it is drawn grey; true: on the grey page, drawn
 * white. [words] sets the keyboard for backup words: no capitals, no suggestions, nothing learnt (a password keyboard).
 */
@Composable
fun CalmTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = false,
    minLines: Int = 1,
    onCard: Boolean = true,
    words: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val colors = MiuixTheme.colorScheme
    val background = if (onCard) colors.surfaceContainer else colors.secondaryVariant
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextField(
            value = value, onValueChange = onValueChange, label = label, useLabelAsPlaceholder = true, enabled = enabled,
            singleLine = singleLine, minLines = minLines,
            colors = TextFieldDefaults.textFieldColors(backgroundColor = background, labelColor = colors.onSurfaceVariantSummary, borderColor = if (error != null) colors.error else colors.primary),
            keyboardOptions = if (words) KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password) else keyboardOptions,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label; if (error != null) error(error) },
        )
        if (error != null) {
            Text(error, fontSize = 14.sp, color = colors.error, modifier = Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}

/** A person's first letter in a soft-blue circle (never a photo): open loops' groups, a person's header, Home's people. */
@Composable
fun Monogram(name: String, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(MiuixTheme.colorScheme.tertiaryContainer), contentAlignment = Alignment.Center) {
        Text(
            initialOf(name), fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Medium, color = MiuixTheme.colorScheme.onTertiaryContainer,
            modifier = Modifier.clearAndSetSemantics { },
        )
    }
}

/** A tappable row inside a card with no arrow: [content] laid out by the caller, at least 56 dp high, one TalkBack node. */
@Composable
fun PlainRow(onClick: (() -> Unit)?, modifier: Modifier = Modifier, onClickLabel: String? = null, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .let { m -> if (onClick != null) m.clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick) else m }
            .semantics(mergeDescendants = true) { }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
    )
}
