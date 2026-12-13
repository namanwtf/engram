package io.github.namanwtf.engram.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HideImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.shots.ExpiryAfter
import io.github.namanwtf.engram.core.shots.ExpiryCandidate
import io.github.namanwtf.engram.ui.common.LocalPictureLoader
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.sizeText
import io.github.namanwtf.engram.ui.state.ShotsModel
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * Settings, Screenshots (D190, D191): how long full images are kept before they may be offered for removal, the screenshots that wait
 * for their text (with "Read now"), and the way to the review of old images. Nothing is removed from here.
 */
@Composable
fun ScreenshotsSection(model: ShotsModel, onOpenReview: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val reading by model.reading.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        SectionHeader(stringResource(R.string.shots_reading_title))
        val b = state.backlog
        Text(
            when {
                b.waiting == 0 && b.failed == 0 -> stringResource(R.string.shots_all_read)
                b.waiting == 0 -> stringResource(R.string.shots_none_waiting)
                !state.ocrReady -> pluralStringResource(R.plurals.shots_waiting_models, b.waiting, b.waiting)
                else -> pluralStringResource(R.plurals.shots_waiting, b.waiting, b.waiting)
            },
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Spacing.m),
        )
        if (b.waiting > 0 && state.ocrReady) {
            if (reading) {
                Row(
                    Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch).semantics { liveRegion = LiveRegionMode.Polite },
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.ocr_reading), style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                OutlinedButton(onClick = model::readNow, modifier = Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) {
                    Text(stringResource(R.string.shots_read_now))
                }
            }
        }

        if (b.failed > 0) {
            Text(
                pluralStringResource(R.plurals.shots_failed, b.failed, b.failed),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = Spacing.m),
            )
            Row(Modifier.padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                if (state.ocrReady && !reading) {
                    OutlinedButton(onClick = model::readAgain, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                        Text(stringResource(R.string.shots_read_again))
                    }
                }
                TextButton(onClick = model::leaveFailed, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.shots_leave_it)) }
            }
        }

        SectionHeader(stringResource(R.string.shots_images_title))
        Text(
            stringResource(R.string.shots_images_body), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = Spacing.m),
        )
        Column(Modifier.selectableGroup()) {
            for (a in ExpiryAfter.entries) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Spacing.minTouch)
                        .selectable(selected = state.setting == a, role = Role.RadioButton, onClick = { model.setSetting(a) })
                        .padding(horizontal = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    RadioButton(selected = state.setting == a, onClick = null)
                    Text(expiryLabel(a), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.padding(horizontal = Spacing.m).fillMaxWidth()) {
            Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(
                    if (state.candidates == 0) stringResource(R.string.shots_review_none)
                    else pluralStringResource(R.plurals.shots_review_count, state.candidates, state.candidates),
                    style = MaterialTheme.typography.bodyLarge,
                )
                if (state.candidates > 0) {
                    Button(onClick = onOpenReview, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.shots_review_open)) }
                }
            }
        }
    }
}

@Composable
private fun expiryLabel(a: ExpiryAfter): String = when (a) {
    ExpiryAfter.NEVER -> stringResource(R.string.shots_after_never)
    else -> pluralStringResource(R.plurals.shots_after_days, a.days ?: 0, a.days ?: 0)
}

/**
 * "Old screenshots you may not need" (D190): small previews of the candidates, all selected. The person unselects what they want to
 * keep, then one tap removes the full images of the selected ones (their text, facts and previews stay) and keeps the others; "Keep
 * all" keeps every one. The grid follows the width it is given, folded or unfolded. Part of the night review links here.
 */
@Composable
fun OldScreenshotsScreen(model: ShotsModel, onBack: (() -> Unit)?) {
    val review by model.review.collectAsStateWithLifecycle()
    val removing by model.removing.collectAsStateWithLifecycle()
    val preparing by model.preparing.collectAsStateWithLifecycle()
    // the previews of old screenshots that have none are made first, here, so nothing is offered unseen
    LaunchedEffect(Unit) { model.preparePreviews() }
    // only ids are saved (no memory content): the ones the person unselected
    var unselected by rememberSaveable { mutableStateOf(listOf<String>()) }
    // tiles whose preview cannot be shown: unselected once, so nothing unseen goes by default (the person may select them again)
    var noPreview by rememberSaveable { mutableStateOf(listOf<String>()) }
    val items = review.items
    val chosen = items.filter { it.itemId !in unselected }
    ScreenFrame(title = stringResource(R.string.shots_review_title), onBack = onBack) {
        ReadableBox {
            Column(Modifier.fillMaxSize()) {
                if (preparing) {
                    Row(
                        Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.shots_making_previews), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                when {
                    !review.loaded -> Unit
                    items.isEmpty() && preparing -> Unit
                    items.isEmpty() -> EmptyState(Icons.Outlined.Image, stringResource(R.string.shots_review_empty_title), stringResource(R.string.shots_review_empty_body))
                    else -> {
                        Text(
                            stringResource(R.string.shots_review_body, sizeText(chosen.sumOf { it.imageBytes })),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.s).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 96.dp), modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.s),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            items(items, key = { it.itemId }) { c ->
                                val selected = c.itemId !in unselected
                                Tile(
                                    c, selected,
                                    onMissing = {
                                        if (c.itemId !in noPreview) { noPreview = noPreview + c.itemId; unselected = (unselected + c.itemId).distinct() }
                                    },
                                ) { on -> unselected = if (on) unselected - c.itemId else unselected + c.itemId }
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End), verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (removing) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            TextButton(
                                onClick = { model.confirm(emptyList(), items.map { it.itemId }); unselected = emptyList() },
                                enabled = !removing, modifier = Modifier.heightIn(min = Spacing.minTouch),
                            ) { Text(stringResource(R.string.shots_keep_all)) }
                            Button(
                                onClick = {
                                    model.confirm(chosen.map { it.itemId }, items.filter { it.itemId in unselected }.map { it.itemId })
                                    unselected = emptyList()
                                },
                                enabled = !removing && chosen.isNotEmpty(), modifier = Modifier.heightIn(min = Spacing.minTouch),
                            ) { Text(pluralStringResource(R.plurals.shots_remove, chosen.size, chosen.size)) }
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
            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = onChange)
            .semantics { contentDescription = description },
    ) {
        when (val v = shown) {
            is Shown.Picture -> Image(v.image, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Shown.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest))
            Shown.Missing -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.HideImage, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(
            if (selected) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked, contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.align(Alignment.TopEnd).padding(Spacing.xs).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(50)).size(24.dp),
        )
    }
}

private sealed interface Shown {
    data object Loading : Shown
    data object Missing : Shown
    class Picture(val image: ImageBitmap) : Shown
}
