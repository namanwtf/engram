package io.github.namanwtf.engram.ui.home

import io.github.namanwtf.engram.core.model.Card
import io.github.namanwtf.engram.core.model.CardAction
import io.github.namanwtf.engram.ui.state.FeedFilter
import io.github.namanwtf.engram.ui.state.HomeTab
import io.github.namanwtf.engram.ui.state.PromiseEntry
import kotlin.test.Test
import kotlin.test.assertEquals

/** "See all" under CAPTURES opens every capture, whatever kind tile the Captures tab was left on (D330). */
class SeeAllCapturesTest {
    private class Recording : HomeActions {
        val calls = mutableListOf<String>()
        override fun query(q: String) = Unit
        override fun tab(t: HomeTab) { calls += "tab:$t" }
        override fun filter(f: FeedFilter) { calls += "filter:$f" }
        override fun openItem(id: String) = Unit
        override fun openPerson(id: String) = Unit
        override fun cardAction(card: Card, action: CardAction) = Unit
        override fun promiseDone(p: PromiseEntry) = Unit
        override fun loadMore() = Unit
        override fun searchMore() = Unit
        override fun retry() = Unit
        override fun openBackup() = Unit
        override fun dismissBackupCard() = Unit
        override fun settings() = Unit
    }

    @Test fun putsTheTileBackToAllBeforeOpeningTheTab() {
        val a = Recording()
        seeAllCaptures(a)
        assertEquals(listOf("filter:ALL", "tab:CAPTURES"), a.calls)
    }

    @Test fun aTileShowsItsKindAndASecondTapShowsEverything() {
        assertEquals(FeedFilter.SCREENSHOTS, tileTapped(FeedFilter.ALL, FeedFilter.SCREENSHOTS))
        assertEquals(FeedFilter.ALL, tileTapped(FeedFilter.SCREENSHOTS, FeedFilter.SCREENSHOTS))
        assertEquals(FeedFilter.SHARED, tileTapped(FeedFilter.SCREENSHOTS, FeedFilter.SHARED))
    }
}
