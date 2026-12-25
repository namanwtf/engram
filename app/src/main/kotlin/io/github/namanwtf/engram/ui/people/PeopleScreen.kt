package io.github.namanwtf.engram.ui.people

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Group
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.store.HomePerson
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.BlockDefaults
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.common.RowDivider
import io.github.namanwtf.engram.ui.common.cardSlice
import io.github.namanwtf.engram.ui.common.LargeTitlePage
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The People screen (D445): everyone the notes mention, newest first; a tap searches Memory for that person. */
@Composable
fun PeopleScreen(models: SessionModels, onBack: (() -> Unit)?, onOpenPerson: (String) -> Unit) {
    val people by models.people.state.collectAsStateWithLifecycle()
    PeopleContent(people, onBack, onOpenPerson)
}

/** The People screen without its model: a plain list, so a test can draw it with a made-up list. Null [people] is "not read yet". */
@Composable
fun PeopleContent(people: List<HomePerson>?, onBack: (() -> Unit)?, onOpenPerson: (String) -> Unit) {
    LargeTitlePage(title = stringResource(R.string.people_title), onBack = onBack) {
        when {
            people == null -> Unit
            people.isEmpty() -> EmptyState(Icons.Outlined.Group, stringResource(R.string.people_empty_title), stringResource(R.string.people_empty_body))
            // one lazy item per person (keyed by entity id), drawn as slices of a single card, so a long list still virtualizes
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = BlockDefaults.PageMargin, end = BlockDefaults.PageMargin, top = Spacing.s, bottom = BlockDefaults.BarClearance),
            ) {
                itemsIndexed(people, key = { _, p -> p.entityId }) { i, p ->
                    val notes = pluralStringResource(R.plurals.people_notes, p.mentions, p.mentions)
                    Column(Modifier.cardSlice(i, people.size, MiuixTheme.colorScheme.surfaceContainer)) {
                        if (i > 0) RowDivider()
                        ArrowRow(
                            title = p.name,
                            summary = "$notes · " + stringResource(R.string.people_last_noted, Format.ago(p.lastNotedAt)),
                            onClick = { onOpenPerson(p.name) },
                        )
                    }
                }
            }
        }
    }
}
