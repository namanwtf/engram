package io.github.namanwtf.engram.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.SearchHit
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.common.headline
import io.github.namanwtf.engram.ui.common.icon
import io.github.namanwtf.engram.ui.common.labelRes
import io.github.namanwtf.engram.ui.common.searchReasonRes
import io.github.namanwtf.engram.ui.state.SearchKey
import io.github.namanwtf.engram.ui.state.SearchModel
import io.github.namanwtf.engram.ui.state.SearchPhase
import io.github.namanwtf.engram.ui.state.SearchRange
import io.github.namanwtf.engram.ui.theme.Spacing

@Composable
fun SearchScreen(model: SearchModel, selectedItemId: String?, onOpenItem: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val kinds by model.kinds.collectAsStateWithLifecycle()
    val range by model.range.collectAsStateWithLifecycle()
    val focus = LocalFocusManager.current

    ScreenFrame(title = stringResource(R.string.dest_search)) {
        ReadableBox {
            Column(Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = model.query,
                    onValueChange = { model.query = it },
                    placeholder = { Text(stringResource(R.string.search_hint)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (model.query.isNotEmpty()) IconButton(onClick = { model.query = "" }) {
                            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.action_clear))
                        }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs),
                )
                Filters(kinds, range, model::toggleKind) { model.range.value = it }

                // "nothing found" is said only for the words and filters that are in the box now, never for an older, lagging search
                val settled = state.key == SearchKey(model.query.trim(), kinds, range)
                when {
                    model.query.isBlank() -> EmptyState(Icons.Outlined.Search, stringResource(R.string.search_idle_title), stringResource(R.string.search_idle_body))
                    state.phase == SearchPhase.FAILED && settled -> Column {
                        EmptyState(Icons.Outlined.ErrorOutline, stringResource(R.string.search_failed_title), stringResource(R.string.search_failed_body))
                        TextButton(onClick = model::retry, Modifier.padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
                    }
                    state.phase == SearchPhase.LOCKED -> EmptyState(Icons.Outlined.Lock, stringResource(R.string.search_locked_title), stringResource(R.string.search_locked_body))
                    state.phase == SearchPhase.DONE && settled && state.hits.isEmpty() ->
                        EmptyState(Icons.Outlined.SearchOff, stringResource(R.string.search_none_title), stringResource(R.string.search_none_body))
                    else -> Column(Modifier.fillMaxSize()) {
                        if (!settled || state.phase == SearchPhase.LOADING) LinearProgressIndicator(Modifier.fillMaxWidth())
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                            items(state.hits, key = { it.item.id }) { hit -> HitRow(hit, hit.item.id == selectedItemId) { onOpenItem(hit.item.id) } }
                            if (state.canLoadMore) item(key = "more") {
                                TextButton(
                                    onClick = model::loadMore,
                                    enabled = !state.loadingMore,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m).heightIn(min = Spacing.minTouch),
                                ) { Text(stringResource(if (state.loadingMore) R.string.search_loading_more else R.string.search_more)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Filters(kinds: Set<ItemKind>, range: SearchRange, onKind: (ItemKind) -> Unit, onRange: (SearchRange) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        items(SearchRange.entries.toList()) { r ->
            FilterChip(range == r, onClick = { onRange(r) }, label = { Text(stringResource(rangeLabel(r))) })
        }
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        items(ItemKind.entries.toList()) { k ->
            FilterChip(k in kinds, onClick = { onKind(k) }, label = { Text(stringResource(k.labelRes())) }, leadingIcon = { Icon(k.icon(), contentDescription = null) })
        }
    }
}

private fun rangeLabel(r: SearchRange): Int = when (r) {
    SearchRange.ANY -> R.string.range_any
    SearchRange.WEEK -> R.string.range_week
    SearchRange.MONTH -> R.string.range_month
    SearchRange.YEAR -> R.string.range_year
}

@Composable
private fun HitRow(hit: SearchHit, selected: Boolean, onClick: () -> Unit) {
    val item = hit.item
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Column(
        Modifier.fillMaxWidth()
            .background(bg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Spacing.m, vertical = Spacing.s)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(item.headline().ifEmpty { stringResource(item.kind.labelRes()) }, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (hit.snippet.isNotBlank()) Text(highlight(hit.snippet), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Text(
            stringResource(item.source.labelRes()) + " · " + Format.dateTime(item.createdAt),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hit.reasons.isNotEmpty()) {
            // plain labels, not chips: the whole row is the one thing to tap
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                for (r in hit.reasons) {
                    val (res, arg) = searchReasonRes(r)
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Text(
                            if (arg != null) stringResource(res, arg) else stringResource(res),
                            Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xs),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** The engine marks the words that matched with [square brackets]; show them in bold instead. */
private fun highlight(snippet: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    while (i < snippet.length) {
        val open = snippet.indexOf('[', i)
        val close = if (open >= 0) snippet.indexOf(']', open + 1) else -1
        if (open < 0 || close < 0) { append(snippet.substring(i)); break }
        append(snippet.substring(i, open))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(snippet.substring(open + 1, close)) }
        i = close + 1
    }
}
