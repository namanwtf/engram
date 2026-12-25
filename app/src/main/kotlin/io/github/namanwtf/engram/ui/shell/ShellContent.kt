package io.github.namanwtf.engram.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.item.ItemDetailScreen
import io.github.namanwtf.engram.ui.memory.MemoryMode
import io.github.namanwtf.engram.ui.memory.MemoryScreen
import io.github.namanwtf.engram.ui.memory.NoteScreen
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.SettingsPageScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.today.TodayScreen
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * The list side: Today (D432, the start screen), the Memory screen (D419) as Memory, Search or Ask, or the list of Settings pages. The
 * highlighted row is the one that was picked. [onAdd]: "Add"; [onHoldAdd]: "Add" held and let go (D291).
 */
@Composable
fun ListContent(models: SessionModels, nav: NavState, onAdd: () -> Unit = {}, onHoldAdd: (Boolean) -> Unit = {}) = CompositionLocalProvider(
    LocalCallsPlaces provides models.local,
) {
    val first = nav.stack.firstOrNull()
    when (val d = nav.dest) {
        Dest.TODAY -> TodayScreen(
            models = models,
            selectedNoteId = (first as? Detail.Note)?.id,
            onOpenNote = { nav.select(Detail.Note(it)) },
            onSettings = { nav.go(Dest.SETTINGS) },
            onOpenPage = { nav.openSettings(it) },
            onAdd = onAdd,
            onHoldAdd = onHoldAdd,
        )
        // one Memory screen for three tabs; each its own, so Search and Ask put the field in front when they open
        Dest.MEMORY, Dest.SEARCH, Dest.ASK -> key(d) {
            MemoryScreen(
                models = models,
                selectedNoteId = (first as? Detail.Note)?.id,
                onOpenNote = { nav.select(Detail.Note(it)) },
                onSettings = { nav.go(Dest.SETTINGS) },
                onAdd = onAdd,
                onHoldAdd = onHoldAdd,
                mode = when (d) { Dest.SEARCH -> MemoryMode.SEARCH; Dest.ASK -> MemoryMode.ASK; else -> MemoryMode.LIST },
            )
        }
        Dest.SETTINGS -> SettingsList(
            selected = (first as? Detail.Settings)?.page,
            onOpen = { nav.select(Detail.Settings(it)) },
            onBack = { nav.leaveSettings() },
        )
    }
}

/** The opened note, capture page or Settings page ([top]). Opening one from inside another (a Settings page from another) stacks; back returns. */
@Composable
fun DetailContent(models: SessionModels, nav: NavState, top: Detail, showBack: Boolean) {
    CompositionLocalProvider(LocalCallsPlaces provides models.local) { key(top) {
        val back: (() -> Unit) = { nav.back() }
        // a name on a note or a capture searches the Memory screen for it, with the page closed (D340)
        val searchFor = { name: String -> models.searchFor(name); nav.openSearch() }
        when (top) {
            is Detail.Item -> ItemDetailScreen(
                itemId = top.id, model = models.item, digests = models.digests.state, onBack = if (showBack) back else null,
                onSearch = searchFor,
                onGone = { nav.forgotten(top.id) },
            )
            // "All details" opens the note's capture page over it (D420); back returns to the note
            is Detail.Note -> NoteScreen(
                noteId = top.id, model = models.item, onBack = if (showBack) back else null,
                onSearch = searchFor,
                onGone = { nav.forgotten(top.id) },
                onDetails = { nav.openDetails(top.id) },
                // a related note opens over this one (D430); back returns here
                onOpenNote = { nav.push(Detail.Note(it)) },
            )
            // a Settings page always has a way back to the list (on a wide screen the list is beside it, and back still closes it)
            is Detail.Settings -> SettingsPageScreen(
                top.page, models, onBack = if (showBack) back else null, onOpenPage = { nav.push(Detail.Settings(it)) },
            )
        }
    } }
}

/** The empty right-hand pane on a wide screen: one plain line. */
@Composable
fun DetailPlaceholder(dest: Dest) {
    Box(Modifier.fillMaxSize().padding(Spacing.l), contentAlignment = Alignment.Center) {
        Text(
            stringResource(
                when (dest) {
                    Dest.TODAY -> R.string.today_pane_empty
                    Dest.MEMORY, Dest.SEARCH, Dest.ASK -> R.string.memory_pane_empty
                    Dest.SETTINGS -> R.string.pane_empty_settings
                },
            ),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}
