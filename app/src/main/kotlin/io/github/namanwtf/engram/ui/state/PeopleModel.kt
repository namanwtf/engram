package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.store.HomePerson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * Everyone the person's notes mention (D445), most recently noted first. Read only while the People screen is on; null until the first
 * read returns (or while Engram is locked), then the list, which may be empty.
 */
class PeopleModel(private val c: AppController, scope: CoroutineScope) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<List<HomePerson>?> = c.version
        .mapLatest { c.store { dashboard.people(LIMIT) } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private companion object { const val LIMIT = 500 }
}
