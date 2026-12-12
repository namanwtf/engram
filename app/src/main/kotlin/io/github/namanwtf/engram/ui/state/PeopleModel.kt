package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class PeopleState(val loaded: Boolean = false, val people: List<Entity> = emptyList())

data class PersonDetail(
    val person: Entity,
    val items: List<Item>,
    /** Things I said I would do for them. */
    val iOwe: List<Commitment>,
    /** Things they said they would do for me. */
    val theyOwe: List<Commitment>,
)

sealed interface PersonLoad {
    data object Loading : PersonLoad
    data object Gone : PersonLoad
    data class Ready(val detail: PersonDetail) : PersonLoad
}

class PeopleModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PeopleState> = c.version.mapLatest {
        c.store { PeopleState(true, graph.entities(EntityType.PERSON, 1000)) } ?: PeopleState()
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), PeopleState())

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<PersonLoad> = c.version.mapLatest {
        c.store {
            val person = graph.entity(id) ?: return@store PersonLoad.Gone
            val all = graph.commitments(openOnly = true).filter { it.entityId == id }
            PersonLoad.Ready(
                PersonDetail(
                    person = person,
                    items = itemsByIds(graph.itemsOf(id, 200)),
                    iOwe = all.filter { it.direction == "mine" },
                    theyOwe = all.filter { it.direction != "mine" },
                ),
            )
        } ?: PersonLoad.Loading
    }

    fun rename(id: String, name: String) {
        if (name.isBlank()) return
        scope.launch { c.mutate { db.transaction { graph.renameEntity(id, name.trim()) } } }
    }

    /** "Asha" and "Asha S." are the same person: everything of [drop] moves onto [keep]. */
    fun merge(keep: String, drop: String, then: () -> Unit) {
        scope.launch {
            if (c.mutate { db.transaction { graph.mergeEntities(keep, drop) } } != null) { c.message(R.string.msg_merged); then() }
        }
    }

    fun confirm(id: String) { scope.launch { c.mutate { graph.confirmEntity(id) } } }

    /** "This is not a person": hidden, and never made again. */
    fun reject(id: String, then: () -> Unit) {
        scope.launch { if (c.mutate { graph.rejectEntity(id) } != null) { c.message(R.string.msg_person_removed); then() } }
    }

    fun forget(id: String, withItems: Boolean, then: () -> Unit) {
        scope.launch { if (c.mutate { forgetter.forgetEntity(id, withItems) } != null) { c.message(R.string.msg_forgotten); then() } }
    }

    fun setCommitmentState(id: String, state: String) { scope.launch { c.mutate { graph.setCommitmentState(id, state) } } }
}
