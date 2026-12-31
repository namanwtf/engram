package io.github.namanwtf.engram.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.link.AiTrust
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.ui.home.HomeScreen
import io.github.namanwtf.engram.ui.item.ItemDetailScreen
import io.github.namanwtf.engram.ui.lock.rememberOwnerGate
import io.github.namanwtf.engram.ui.memory.GraphScreen
import io.github.namanwtf.engram.ui.memory.MemoryScreen
import io.github.namanwtf.engram.ui.people.PeopleScreen
import io.github.namanwtf.engram.ui.memory.NoteScreen
import io.github.namanwtf.engram.ui.nudge.NudgeScreen
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.SettingsPageScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.UiEvent
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * The list side: Home (D445, the start screen), the Memory screen (the "Notes" list), People, or the list of Settings pages. The
 * highlighted row is the one that was picked. "Add" lives in the bottom navigation now (D445), not on any of these screens.
 */
@Composable
fun ListContent(models: SessionModels, nav: NavState) = CompositionLocalProvider(
    LocalCallsPlaces provides models.local,
) {
    val first = nav.stack.firstOrNull()
    // a tapped person searches Memory for their name, as a name tapped on a note does (D340)
    val searchPerson = { name: String -> models.searchFor(name); nav.openMemory() }
    when (nav.dest) {
        Dest.HOME -> HomeScreen(
            models = models,
            selectedNoteId = (first as? Detail.Note)?.id,
            onSettings = { nav.go(Dest.SETTINGS) },
            onFind = { nav.openMemory() },
            onOpenPeople = { nav.openPeople() },
            onOpenNote = { nav.select(Detail.Note(it)) },
            onOpenPerson = searchPerson,
        )
        Dest.PEOPLE -> PeopleScreen(models = models, onBack = null, onOpenPerson = searchPerson)
        Dest.MEMORY -> MemoryScreen(
            models = models,
            selectedNoteId = (first as? Detail.Note)?.id,
            onOpenNote = { nav.select(Detail.Note(it)) },
            onSettings = { nav.go(Dest.SETTINGS) },
            onOpenPage = { nav.openSettings(it) },
            onOpenGraph = { nav.push(Detail.Graph) },
        )
        Dest.SETTINGS -> {
            // an app's request that waits for an answer brings Apps and AIs to the top of the list (D434)
            val privacy by models.privacy.state.collectAsStateWithLifecycle()
            SettingsList(
                selected = (first as? Detail.Settings)?.page,
                onOpen = { nav.select(Detail.Settings(it)) },
                onBack = { nav.openHome() },
                waiting = privacy.pending.size,
            )
        }
    }
}

/** The opened note, capture page or Settings page ([top]). Opening one from inside another (a Settings page from another) stacks; back returns. */
@Composable
fun DetailContent(models: SessionModels, nav: NavState, top: Detail, showBack: Boolean) {
    CompositionLocalProvider(LocalCallsPlaces provides models.local) { key(top) {
        val back: (() -> Unit) = { nav.back() }
        // a name on a note or a capture searches the Memory screen for it, with the page closed (D340)
        val searchFor = { name: String -> models.searchFor(name); nav.openMemory() }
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
            // a reminder opened from its notification (D469): Atom gets a brief ready on tap; back (or gone) closes it. If Atom asks for
            // a one-time OK first, the screen opens Atom's own screen for it, in Atom's package only (the shell starts the action).
            is Detail.Nudge -> {
                // turning on online AI from a reminder meets the same bar as the Settings toggle (D418, D475): the owner gate, which
                // asks for the owner only when the memory was not already opened through a check, then flips it the audited way
                val cloudGate = rememberOwnerGate(stringResource(R.string.grant_prompt_title))
                NudgeScreen(
                    nudgeId = top.id, onBack = back, onGone = { nav.back() },
                    onApprove = { providerPackage, action -> models.controller.emit(UiEvent.OpenInApp(providerPackage ?: AiTrust.ATOM_PACKAGE, action)) },
                    // flip it through the gate, and re-ask only once the grant has actually passed (the owner check may be an async prompt)
                    onAllowCloud = { reAsk -> cloudGate.grant(true) { on -> models.ai.setAllowCloud(on); if (on) reAsk() } },
                )
            }
            // the note web (#28): opened from Memory, over the list; a tapped dot opens that note over the web, so back returns here
            is Detail.Graph -> GraphScreen(
                models = models, onBack = back,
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
                    Dest.SETTINGS -> R.string.pane_empty_settings
                    else -> R.string.memory_pane_empty
                },
            ),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}
