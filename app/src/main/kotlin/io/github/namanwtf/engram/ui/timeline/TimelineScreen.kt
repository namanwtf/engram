package io.github.namanwtf.engram.ui.timeline

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ItemRow
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.state.TimelineModel
import io.github.namanwtf.engram.ui.theme.Spacing

private val TimelineSources = listOf(
    CaptureSource.MANUAL, CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.SCREENSHOT, CaptureSource.CAMERA, CaptureSource.VOICE,
    CaptureSource.NOTIFICATION, CaptureSource.CALENDAR, CaptureSource.CLIPBOARD, CaptureSource.LINK, CaptureSource.IMPORT,
)

/** Everything kept, newest first, grouped by day. Filter by where it came from. */
@Composable
fun TimelineScreen(model: TimelineModel, selectedItemId: String?, onOpenItem: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val filter by model.sourceFilter.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val resources = LocalResources.current
    val grouped = remember(state.items) { state.items.groupBy { Format.day(it.createdAt) }.toList() }

    // ask for the next page a few rows before the end
    val nearEnd by remember { derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= listState.layoutInfo.totalItemsCount - 6 } }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd && state.items.isNotEmpty()) model.loadMore() }

    ScreenFrame(title = stringResource(R.string.dest_timeline)) {
        ReadableBox {
            Column(Modifier.fillMaxSize()) {
                SourceFilterRow(filter, model::setSource)
                if (state.failed) {
                    LoadError(model::retry)
                } else if (state.loaded && state.items.isEmpty()) {
                    EmptyState(
                        Icons.Outlined.History,
                        stringResource(if (filter == null) R.string.timeline_empty_title else R.string.timeline_empty_filtered_title),
                        stringResource(if (filter == null) R.string.timeline_empty_body else R.string.timeline_empty_filtered_body),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxSize(), state = listState) {
                        for ((day, items) in grouped) {
                            item(key = "day-$day") { SectionHeader(Format.dayHeading(resources, day)) }
                            items(items, key = { it.id }) { item -> ItemRow(item, onClick = { onOpenItem(item.id) }, selected = item.id == selectedItemId) }
                        }
                        item(key = "end") { Spacer(Modifier.height(88.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceFilterRow(selected: CaptureSource?, onSelect: (CaptureSource?) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        item { FilterChip(selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(R.string.filter_all)) }) }
        items(TimelineSources) { s ->
            FilterChip(
                selected == s,
                onClick = { onSelect(if (selected == s) null else s) },
                label = { Text(stringResource(s.labelRes())) },
                leadingIcon = { Icon(s.icon(), contentDescription = null) },
            )
        }
    }
}
