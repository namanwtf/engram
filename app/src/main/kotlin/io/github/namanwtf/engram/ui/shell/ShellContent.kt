package io.github.namanwtf.engram.ui.shell

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.EmptyState
import io.github.namanwtf.engram.ui.home.HomeScreen
import io.github.namanwtf.engram.ui.item.ItemDetailScreen
import io.github.namanwtf.engram.ui.people.PeopleScreen
import io.github.namanwtf.engram.ui.people.PersonDetailScreen
import io.github.namanwtf.engram.ui.privacy.PrivacyScreen
import io.github.namanwtf.engram.ui.search.SearchScreen
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.timeline.TimelineScreen

/** The list-side of the current destination. The thing highlighted is the one that was picked from the list. */
@Composable
fun DestinationContent(models: SessionModels, nav: NavState) {
    val first = nav.stack.firstOrNull()
    val selectedItem = (first as? Detail.Item)?.id
    val open = { id: String -> nav.select(Detail.Item(id)) }
    when (nav.dest) {
        Dest.HOME -> HomeScreen(models.home, models.capture, selectedItem, open, onLock = models.privacy::lockNow)
        Dest.TIMELINE -> TimelineScreen(models.timeline, selectedItem, open)
        Dest.SEARCH -> SearchScreen(models.search, selectedItem, open)
        Dest.PEOPLE -> PeopleScreen(models.people, (first as? Detail.Person)?.id) { nav.select(Detail.Person(it)) }
        Dest.PRIVACY -> PrivacyScreen(models.privacy, models.controller.models, models.export)
    }
}

/** The opened memory or person. Opening one from inside another (a person from a memory) stacks; back returns. */
@Composable
fun DetailContent(models: SessionModels, nav: NavState, showBack: Boolean) {
    val top = nav.top ?: return
    key(top) {
        val back: (() -> Unit)? = if (showBack) ({ nav.back() }) else null
        when (top) {
            is Detail.Item -> ItemDetailScreen(
                itemId = top.id, model = models.item, onBack = back,
                onOpenPerson = { nav.push(Detail.Person(it)) },
                onGone = { nav.back() },
            )
            is Detail.Person -> PersonDetailScreen(
                personId = top.id, model = models.people, onBack = back,
                onOpenItem = { nav.push(Detail.Item(it)) },
                onGone = { nav.back() },
            )
        }
    }
}

@Composable
fun DetailPlaceholder() {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        EmptyState(Icons.Outlined.TouchApp, stringResource(R.string.pane_empty_title), stringResource(R.string.pane_empty_body))
    }
}
