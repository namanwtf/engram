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
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.Pages
import io.github.namanwtf.engram.ui.brief.BriefNav
import io.github.namanwtf.engram.ui.brief.BriefScreen
import io.github.namanwtf.engram.ui.home.HomeScreen
import io.github.namanwtf.engram.ui.item.ItemDetailScreen
import io.github.namanwtf.engram.ui.memory.MemoryScreen
import io.github.namanwtf.engram.ui.memory.NoteScreen
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.SettingsPageScreen
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * The list side: Home, the list of Settings pages, or the new Memory screen (D419). The highlighted row is the one that was picked. [onAdd]: Home's "Add";
 * [onHoldAdd]: "Add" held and let go (D291).
 */
@Composable
fun ListContent(models: SessionModels, nav: NavState, onAdd: () -> Unit = {}, onHoldAdd: (Boolean) -> Unit = {}) = CompositionLocalProvider(
    LocalCallsPlaces provides models.local,
) {
    val first = nav.stack.firstOrNull()
    when (nav.dest) {
        Dest.HOME -> HomeScreen(
            models = models,
            selectedItemId = (first as? Detail.Item)?.id,
            onOpenItem = { nav.select(Detail.Item(it)) },
            onSettings = { nav.go(Dest.SETTINGS) },
            onOpenBackup = { nav.openSettings(SettingsPage.BACKUP) },
            onOpenSetup = { nav.openSettings(SettingsPage.RUNNING) },
            onOpenMatters = { nav.openSettings(SettingsPage.MATTERS) },
            onOpenPage = { nav.openSettings(it) },
            onAdd = onAdd,
            onHoldAdd = onHoldAdd,
        )
        Dest.SETTINGS -> SettingsList(
            selected = (first as? Detail.Settings)?.page,
            onOpen = { nav.select(Detail.Settings(it)) },
            onBack = { nav.go(Dest.HOME) },
        )
        // the new Memory screen (D419), beside Home until a later change makes it the start screen
        Dest.MEMORY -> MemoryScreen(
            models = models,
            selectedNoteId = (first as? Detail.Note)?.id,
            onOpenNote = { nav.select(Detail.Note(it)) },
            onBack = { nav.go(Dest.HOME) },
            onAdd = onAdd,
            onHoldAdd = onHoldAdd,
        )
    }
}

/** The opened memory, Settings page or brief ([top]). Opening one from inside another (a memory from a brief) stacks; back returns. */
@Composable
fun DetailContent(models: SessionModels, nav: NavState, top: Detail, showBack: Boolean) {
    CompositionLocalProvider(LocalCallsPlaces provides models.local) { key(top) {
        val back: (() -> Unit) = { nav.back() }
        when (top) {
            // a name on a capture is a search for it (D340): Home's search, with the capture closed
            is Detail.Item -> ItemDetailScreen(
                itemId = top.id, model = models.item, digests = models.digests.state, onBack = if (showBack) back else null,
                onSearch = { models.searchFor(it); nav.home() },
                onGone = { nav.back() },
            )
            is Detail.Brief -> BriefPane(models, nav, top, showBack)
            // a name on a note searches the Memory screen for it, with the note closed
            is Detail.Note -> NoteScreen(
                noteId = top.id, model = models.item, onBack = if (showBack) back else null,
                onSearch = { name -> models.memory.search.query = name.trim(); models.ai.queryChanged(name.trim()); nav.openMemory() },
                onGone = { nav.back() },
            )
            // a Settings page always has a way back to the list (on a wide screen the list is beside it, and back still closes it)
            is Detail.Settings -> SettingsPageScreen(
                top.page, models, onBack = if (showBack) back else null, onOpenPage = { nav.push(Detail.Settings(it)) }, onOpenMemory = nav::openMemory,
            )
        }
    } }
}

/** The morning brief or the night review (D164): the one of now unless a notification or the switch named one. */
@Composable
private fun BriefPane(models: SessionModels, nav: NavState, top: Detail.Brief, showBack: Boolean) {
    val (kind, date) = BriefKind.parse(top.kind)?.let { k -> top.date?.let { k to it } } ?: models.brief.current()
    BriefScreen(
        kind, date, models.brief,
        object : BriefNav {
            override fun openItem(id: String) = nav.push(Detail.Item(id))
            // the Day page and the open loops page are gone (D340): the day's line opens Captures, the loops past ten For you's TASKS
            override fun openCaptures() { models.home.setFilter(FeedFilter.ALL); models.home.tab.value = HomeTab.CAPTURES; nav.home() }
            override fun openPage(page: String) = nav.push(Detail.Settings(pageOf(page)))
            override fun openSettings() = nav.push(Detail.Settings(SettingsPage.BRIEFS))
            override fun openTasks() { models.home.tab.value = HomeTab.FOR_YOU; nav.home() }
            override fun switchTo(kind: BriefKind) {
                val now = models.brief.current()
                // the other brief of the same day: the night of the morning's date, or the morning of the night's
                nav.openBrief(Detail.Brief(kind.wire, if (now.first == kind) now.second else date))
            }
        },
        onBack = if (showBack) ({ nav.back() }) else null,
    )
}

/** A page a brief's line names ([io.github.namanwtf.engram.core.brief.Pages]). */
private fun pageOf(page: String): SettingsPage = when (page) {
    Pages.BACKUP -> SettingsPage.BACKUP
    Pages.SCREENSHOTS -> SettingsPage.SCREENSHOTS
    else -> SettingsPage.RUNNING
}

/** The empty right-hand pane on a wide screen: one plain line. */
@Composable
fun DetailPlaceholder(dest: Dest) {
    Box(Modifier.fillMaxSize().padding(Spacing.l), contentAlignment = Alignment.Center) {
        Text(
            stringResource(
                when (dest) {
                    Dest.HOME -> R.string.pane_empty_home
                    Dest.SETTINGS -> R.string.pane_empty_settings
                    Dest.MEMORY -> R.string.memory_pane_empty
                },
            ),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}
