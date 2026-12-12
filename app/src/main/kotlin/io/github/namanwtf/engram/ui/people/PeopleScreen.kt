package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.initialOf
import io.github.namanwtf.engram.ui.common.LoadError
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.state.PeopleModel
import io.github.namanwtf.engram.ui.theme.Spacing

/** The people Engram has noticed, most mentioned first. */
@Composable
fun PeopleScreen(model: PeopleModel, selectedId: String?, onOpenPerson: (String) -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    ScreenFrame(title = stringResource(R.string.dest_people)) {
        ReadableBox {
            if (state.failed) {
                LoadError(model::retry)
            } else if (state.loaded && state.people.isEmpty()) {
                EmptyState(Icons.Outlined.Groups, stringResource(R.string.people_empty_title), stringResource(R.string.people_empty_body))
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(state.people, key = { it.id }) { p -> PersonRow(p, p.id == selectedId) { onOpenPerson(p.id) } }
                    item { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
    }
}

@Composable
private fun PersonRow(p: Entity, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = Spacing.m, vertical = Spacing.s).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Initial(p.name)
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.bodyLarge)
            Text(pluralStringResource(R.plurals.people_memories, p.itemCount, p.itemCount), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A round letter, not a photo: nothing to fetch, nothing to leak. */
@Composable
fun Initial(name: String, size: Int = 40) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(
            initialOf(name),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }
}
