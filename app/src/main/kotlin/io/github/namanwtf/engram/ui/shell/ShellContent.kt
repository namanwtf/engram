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
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.LocalCallsPlaces
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.Pages
import io.github.namanwtf.engram.ui.brief.BriefNav
import io.github.namanwtf.engram.ui.brief.BriefScreen
import io.github.namanwtf.engram.ui.day.DayScreen
import io.github.namanwtf.engram.ui.home.HomeScreen
import io.github.namanwtf.engram.ui.item.ItemDetailScreen
import io.github.namanwtf.engram.ui.people.LocalLoopsEntry
import io.github.namanwtf.engram.ui.people.LoopsEntry
import io.github.namanwtf.engram.ui.people.OpenLoopsScreen
import io.github.namanwtf.engram.ui.people.PersonDetailScreen
import io.github.namanwtf.engram.ui.settings.SettingsList
import io.github.namanwtf.engram.ui.settings.SettingsPage
import io.github.namanwtf.engram.ui.settings.SettingsPageScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * The list side: Home, or the list of Settings pages. The highlighted row is the one that was picked. [onAdd]: Home's "Add";
 * [onHoldAdd]: "Add" held and let go (D291).
 */
@Composable
fun ListContent(models: SessionModels, nav: NavState, onAdd: () -> Unit = {}, onHoldAdd: (Boolean) -> Unit = {}) = CompositionLocalProvider(
    LocalCallsPlaces provides models.local,
    LocalLoopsEntry provides LoopsEntry(models.loops) { nav.select(Detail.Loops) },
) {
    val first = nav.stack.firstOrNull()
    val day = nav.day
    if (day != null) {
        // on a wide screen the open day is the list (D153); back closes it
        DayPane(models, nav, day, showBack = true)
        return@CompositionLocalProvider
    }
    when (nav.dest) {
        Dest.HOME -> HomeScreen(
            models = models,
            selectedItemId = (first as? Detail.Item)?.id,
            onOpenItem = { nav.select(Detail.Item(it)) },
            onOpenPerson = { nav.select(Detail.Person(it)) },
            onSettings = { nav.go(Dest.SETTINGS) },
            onOpenBackup = { nav.openSettings(SettingsPage.BACKUP) },
            onOpenSetup = { nav.openSettings(SettingsPage.SETUP) },
            onOpenMatters = { nav.openSettings(SettingsPage.MATTERS) },
            onOpenDay = { nav.openDay(it) },
            onOpenPage = { nav.openSettings(it) },
            onAdd = onAdd,
            onHoldAdd = onHoldAdd,
        )
        Dest.SETTINGS -> SettingsList(
            selected = (first as? Detail.Settings)?.page,
            onOpen = { nav.select(Detail.Settings(it)) },
            onBack = { nav.go(Dest.HOME) },
            onLock = { models.privacy.lockNow() },
        )
    }
}

/**
 * The opened memory, person, open loops, Settings page or day ([top]). Opening one from inside another (a person from a memory)
 * stacks; back returns.
 */
@Composable
fun DetailContent(models: SessionModels, nav: NavState, top: Detail, showBack: Boolean) {
    // a day keeps its place while its filter changes
    CompositionLocalProvider(LocalCallsPlaces provides models.local) { key(if (top is Detail.Day) top.date else top) {
        val back: (() -> Unit) = { nav.back() }
        when (top) {
            is Detail.Item -> ItemDetailScreen(
                itemId = top.id, model = models.item, onBack = if (showBack) back else null,
                onOpenPerson = { nav.push(Detail.Person(it)) },
                onGone = { nav.back() },
                onOpenDay = { nav.openDay(it) },
            )
            is Detail.Day -> DayPane(models, nav, top, showBack = true)
            is Detail.Person -> PersonDetailScreen(
                personId = top.id, model = models.people, onBack = if (showBack) back else null,
                onOpenItem = { nav.push(Detail.Item(it)) },
                onGone = { nav.back() },
            )
            Detail.Loops -> OpenLoopsScreen(
                model = models.loops, onBack = if (showBack) back else null,
                onOpenItem = { nav.push(Detail.Item(it)) },
                onOpenPerson = { nav.push(Detail.Person(it)) },
            )
            is Detail.Brief -> BriefPane(models, nav, top, showBack)
            // a Settings page always has a way back to the list (on a wide screen the list is beside it, and back still closes it)
            is Detail.Settings -> SettingsPageScreen(top.page, models, onBack = if (showBack) back else null, onOpenPage = { nav.push(Detail.Settings(it)) })
        }
    } }
}

/**
 * The saved state of the open days (scroll, an open group, a dialog), kept by date: the Day page moves between the list's place and the
 * detail's when the phone is folded or unfolded, and leaves the screen when something opened from it covers it; both keep its state.
 */
val LocalDayStates = staticCompositionLocalOf<SaveableStateHolder?> { null }

/** The Day page (D153): what is picked in it opens beside it on a wide screen, over it on a phone held upright. */
@Composable
private fun DayPane(models: SessionModels, nav: NavState, day: Detail.Day, showBack: Boolean) {
    val selected = (nav.besideDay as? Detail.Item)?.id
    val content = @Composable {
        DayScreen(
            date = day.date, person = day.person, personId = day.personId, model = models.day, selectedItemId = selected,
            onBack = if (showBack) ({ nav.back() }) else null,
            onMove = { nav.moveDay(it) },
            onPerson = { key, id -> nav.filterDay(key, id) },
            onOpenItem = { nav.openFromDay(Detail.Item(it)) },
            onOpenPerson = { nav.openFromDay(Detail.Person(it)) },
        )
    }
    val states = LocalDayStates.current
    key(day.date) { if (states != null) states.SaveableStateProvider(dayStateKey(day.date)) { content() } else content() }
}

/** The morning brief or the night review (D164): the one of now unless a notification or the switch named one. */
@Composable
private fun BriefPane(models: SessionModels, nav: NavState, top: Detail.Brief, showBack: Boolean) {
    val (kind, date) = BriefKind.parse(top.kind)?.let { k -> top.date?.let { k to it } } ?: models.brief.current()
    BriefScreen(
        kind, date, models.brief,
        object : BriefNav {
            override fun openItem(id: String) = nav.push(Detail.Item(id))
            override fun openDay(date: java.time.LocalDate) = nav.openDay(date)
            override fun openPage(page: String) = nav.push(Detail.Settings(pageOf(page)))
            override fun openSettings() = nav.push(Detail.Settings(SettingsPage.BRIEFS))
            override fun openLoops() = nav.push(Detail.Loops)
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
    Pages.OLD_SCREENSHOTS -> io.github.namanwtf.engram.shots.OldScreenshots.PAGE
    Pages.SCREENSHOTS -> SettingsPage.SCREENSHOTS
    else -> SettingsPage.SETUP
}

/** The key of a day's saved state in [LocalDayStates]. */
fun dayStateKey(date: java.time.LocalDate): String = "day:$date"

/** The empty right-hand pane on a wide screen: one plain line. */
@Composable
fun DetailPlaceholder(dest: Dest, day: Boolean = false) {
    Box(Modifier.fillMaxSize().padding(Spacing.l), contentAlignment = Alignment.Center) {
        Text(
            stringResource(if (day) R.string.pane_empty_day else if (dest == Dest.HOME) R.string.pane_empty_home else R.string.pane_empty_settings),
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}
