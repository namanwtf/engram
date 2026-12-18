package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.ShotFollowUp
import io.github.namanwtf.engram.setup.SystemScreens
import io.github.namanwtf.engram.ui.common.SwitchRow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.namanwtf.engram.core.shots.ExpiryAfter
import io.github.namanwtf.engram.core.shots.ExpiryCandidate
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.ChoiceRow
import io.github.namanwtf.engram.ui.common.Footnote
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.PlainRow
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.ReviewState
import io.github.namanwtf.engram.ui.state.ShotsModel
import io.github.namanwtf.engram.ui.state.ShotsState
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** What the Screenshots page can ask for; nothing by default. */
interface ShotsActions {
    fun setSetting(a: ExpiryAfter) {}
    fun readNow() {}
    fun readAgain() {}
    fun leaveFailed() {}
    fun setFollowUp(on: Boolean) {}
    fun allowNotifications() {}
}

/** Screenshots, from the model. */
@Composable
fun ScreenshotsScreen(model: ShotsModel, onBack: (() -> Unit)?, onOpenReview: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val reading by model.reading.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // whether Android lets the offer show is looked at again on each return (from its settings, say)
    var canNotify by rememberSaveable { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { canNotify = ShotFollowUp.canNotify(context) }
    val actions = remember(model) {
        object : ShotsActions {
            override fun setFollowUp(on: Boolean) = model.setFollowUp(on)
            override fun allowNotifications() { SystemScreens.openNotificationSettings(context) }
            override fun setSetting(a: ExpiryAfter) = model.setSetting(a)
            override fun readNow() = model.readNow()
            override fun readAgain() = model.readAgain()
            override fun leaveFailed() = model.leaveFailed()
        }
    }
    ScreenshotsContent(state, reading, actions, onBack, onOpenReview, canNotify)
}

/**
 * Settings, Screenshots (D190, D191, D321): the offer of a note after each screenshot, the screenshots that wait for their text (with
 * "Read now"), how long full images are kept before they may be offered for removal, and the way to the review of old images. Nothing
 * is removed from here. [canNotify]: Android lets Engram post the offer.
 */
@Composable
fun ScreenshotsContent(state: ShotsState, reading: Boolean, actions: ShotsActions, onBack: (() -> Unit)?, onOpenReview: () -> Unit, canNotify: Boolean = true) {
    val colors = MiuixTheme.colorScheme
    LazyTitlePage(title = stringResource(R.string.settings_screenshots), onBack = onBack) {
        item(key = "follow_up") {
            SettingsGroup(title = stringResource(R.string.shot_note_group), first = true) {
                SwitchRow(
                    title = stringResource(R.string.shot_note_switch),
                    checked = state.followUp,
                    onCheckedChange = actions::setFollowUp,
                    summary = stringResource(R.string.shot_note_switch_summary),
                    warning = when {
                        !state.sourceOn -> stringResource(R.string.shot_note_source_off)
                        state.followUp && !canNotify -> stringResource(R.string.shot_note_blocked)
                        else -> null
                    },
                )
                if (state.sourceOn && state.followUp && !canNotify) ArrowRow(title = stringResource(R.string.shot_note_allow), onClick = actions::allowNotifications)
            }
        }
        item(key = "reading") {
            val b = state.backlog
            SettingsGroup(title = stringResource(R.string.shots_reading_title)) {
                TextRow(
                    when {
                        b.waiting == 0 && b.failed == 0 -> stringResource(R.string.shots_all_read)
                        b.waiting == 0 -> stringResource(R.string.shots_none_waiting)
                        !state.ocrReady -> pluralStringResource(R.plurals.shots_waiting_models, b.waiting, b.waiting)
                        else -> pluralStringResource(R.plurals.shots_waiting, b.waiting, b.waiting)
                    },
                    live = true,
                )
                if (b.waiting > 0 && state.ocrReady) {
                    if (reading) {
                        PlainRow(onClick = null, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
                            InfiniteProgressIndicator(size = 20.dp)
                            Text(stringResource(R.string.ocr_reading), Modifier.padding(start = 12.dp), fontSize = 16.sp, color = colors.onSurface)
                        }
                    } else ArrowRow(title = stringResource(R.string.shots_read_now), onClick = actions::readNow)
                }
                if (b.failed > 0) {
                    TextRow(pluralStringResource(R.plurals.shots_failed, b.failed, b.failed), small = true, color = colors.onSurfaceVariantSummary)
                    if (state.ocrReady && !reading) ArrowRow(title = stringResource(R.string.shots_read_again), onClick = actions::readAgain)
                    ArrowRow(title = stringResource(R.string.shots_leave_it), onClick = actions::leaveFailed)
                }
            }
        }
        item(key = "expiry") {
            SettingsGroup(title = stringResource(R.string.shots_images_title), footer = stringResource(R.string.shots_images_body), modifier = Modifier.selectableGroup()) {
                for (a in ExpiryAfter.entries) ChoiceRow(title = expiryLabel(a), selected = state.setting == a, onClick = { actions.setSetting(a) })
            }
        }
        item(key = "review") {
            SettingsGroup {
                if (state.candidates == 0) TextRow(stringResource(R.string.shots_review_none))
                else ArrowRow(
                    title = stringResource(R.string.shots_review_title),
                    summary = pluralStringResource(R.plurals.shots_review_count, state.candidates, state.candidates),
                    onClick = onOpenReview,
                )
            }
        }
    }
}

@Composable
private fun expiryLabel(a: ExpiryAfter): String = when (a) {
    ExpiryAfter.NEVER -> stringResource(R.string.shots_after_never)
    else -> pluralStringResource(R.plurals.shots_after_days, a.days ?: 0, a.days ?: 0)
}

/** "Old screenshots you may not need", from the model: the previews of those that have none are made first, so nothing is offered unseen. */
@Composable
fun OldScreenshotsScreen(model: ShotsModel, onBack: (() -> Unit)?) {
    val review by model.review.collectAsStateWithLifecycle()
    val removing by model.removing.collectAsStateWithLifecycle()
    val preparing by model.preparing.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.preparePreviews() }
    OldScreenshotsContent(review, removing, preparing, onConfirm = model::confirm, onBack = onBack)
}

/**
 * "Old screenshots you may not need" (D190): small previews of the candidates, all selected. The person unselects what they want to
 * keep, then one tap removes the full images of the selected ones (their text, facts and previews stay) and keeps the others; "Keep
 * all" keeps every one. The grid follows the width it is given, folded or unfolded. Part of the night review links here.
 * [onConfirm]: the ids to remove, and the ids to keep.
 */
@Composable
fun OldScreenshotsContent(review: ReviewState, removing: Boolean, preparing: Boolean, onConfirm: (List<String>, List<String>) -> Unit, onBack: (() -> Unit)?) {
    // only ids are saved (no memory content): the ones the person unselected
    var unselected by rememberSaveable { mutableStateOf(listOf<String>()) }
    // tiles whose preview cannot be shown: unselected once, so nothing unseen goes by default (the person may select them again)
    var noPreview by rememberSaveable { mutableStateOf(listOf<String>()) }
    val items = review.items
    val chosen = items.filter { it.itemId !in unselected }
    val colors = MiuixTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // as many 96 dp tiles as fit the readable width, 8 dp apart
        val width = minOf(maxWidth, Spacing.readableWidth) - BlockDefaults.PageMargin * 2
        val columns = ((width + 8.dp) / (96.dp + 8.dp)).toInt().coerceAtLeast(2)
        LazyTitlePage(
            title = stringResource(R.string.shots_review_title), onBack = onBack,
            bottomBar = if (items.isEmpty()) null else ({
                Row(
                    Modifier.fillMaxWidth().widthIn(max = Spacing.readableWidth).padding(horizontal = BlockDefaults.PageMargin, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (removing) InfiniteProgressIndicator(size = 24.dp)
                    MainButton(
                        stringResource(R.string.shots_keep_all), primary = false, enabled = !removing, modifier = Modifier.weight(1f),
                        onClick = { onConfirm(emptyList(), items.map { it.itemId }); unselected = emptyList() },
                    )
                    MainButton(
                        pluralStringResource(R.plurals.shots_remove, chosen.size, chosen.size), enabled = !removing && chosen.isNotEmpty(), modifier = Modifier.weight(1f),
                        onClick = {
                            onConfirm(chosen.map { it.itemId }, items.filter { it.itemId in unselected }.map { it.itemId })
                            unselected = emptyList()
                        },
                    )
                }
            }),
        ) {
            if (preparing) {
                item(key = "preparing") {
                    Row(
                        Modifier.padding(horizontal = 12.dp).heightIn(min = Spacing.minTouch).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        InfiniteProgressIndicator(size = 20.dp)
                        Text(stringResource(R.string.shots_making_previews), fontSize = 15.sp, color = colors.onSurfaceVariantSummary)
                    }
                }
            }
            when {
                !review.loaded -> Unit
                items.isEmpty() && preparing -> Unit
                items.isEmpty() -> item(key = "empty") {
                    SettingsGroup(first = true) {
                        TextRow(stringResource(R.string.shots_review_empty_title))
                        NoteRow(stringResource(R.string.shots_review_empty_body))
                    }
                }
                else -> {
                    item(key = "body") {
                        Footnote(
                            stringResource(R.string.shots_review_body, sizeText(chosen.sumOf { it.imageBytes })),
                            Modifier.padding(bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                    items(items.chunked(columns), key = { row -> row.first().itemId }) { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (c in row) {
                                val selected = c.itemId !in unselected
                                Box(Modifier.weight(1f)) {
                                    Tile(
                                        c, selected,
                                        onMissing = {
                                            if (c.itemId !in noPreview) { noPreview = noPreview + c.itemId; unselected = (unselected + c.itemId).distinct() }
                                        },
                                    ) { on -> unselected = if (on) unselected - c.itemId else unselected + c.itemId }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** One old screenshot: its preview, selected or not; a tap changes it. TalkBack hears its day, what it says, and if its preview fails. */
@Composable
private fun Tile(c: ExpiryCandidate, selected: Boolean, onMissing: () -> Unit, onChange: (Boolean) -> Unit) {
    val day = Format.dayHeading(LocalResources.current, Format.day(c.createdAt))
    val loader = LocalPictureLoader.current
    // null while loading; a failed load says so (to the eye with an icon, to TalkBack in words)
    val shown by produceState<Shown>(Shown.Loading, c.thumbId) { value = loader.load(c.thumbId, 256)?.let { Shown.Picture(it) } ?: Shown.Missing }
    LaunchedEffect(shown) { if (shown == Shown.Missing) onMissing() }
    val what = if (c.words.isBlank()) stringResource(R.string.shots_tile_no_words, day) else stringResource(R.string.shots_tile, day, c.words)
    val description = if (shown == Shown.Missing) stringResource(R.string.shots_tile_no_preview, what) else what
    Box(
        Modifier.aspectRatio(0.75f).clip(RoundedCornerShape(12.dp))
            .border(if (selected) 3.dp else 1.dp, if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.dividerLine, RoundedCornerShape(12.dp))
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = onChange)
            .semantics { contentDescription = description },
    ) {
        when (val v = shown) {
            is Shown.Picture -> Image(v.image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Shown.Loading -> Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.secondaryVariant))
            Shown.Missing -> Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.secondaryVariant), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.HideImage, contentDescription = null, tint = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
        }
        Icon(
            if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, contentDescription = null,
            tint = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).background(MiuixTheme.colorScheme.surfaceContainer, RoundedCornerShape(50)).size(24.dp),
        )
    }
}

private sealed interface Shown {
    data object Loading : Shown
    data object Missing : Shown
    class Picture(val image: ImageBitmap) : Shown
}
