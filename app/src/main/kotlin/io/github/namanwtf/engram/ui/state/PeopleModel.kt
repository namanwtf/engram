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

data class PeopleState(val loaded: Boolean = false, val failed: Boolean = false, val people: List<Entity> = emptyList())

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
    data object Failed : PersonLoad
    data class Ready(val detail: PersonDetail) : PersonLoad
}

class PeopleModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PeopleState> = c.version.mapLatest {
        when (val r = c.attempt { PeopleState(loaded = true, people = graph.entities(EntityType.PERSON, 1000)) }) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> PeopleState(failed = true)
            Outcome.Locked -> PeopleState()
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), PeopleState())

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<PersonLoad> = c.version.mapLatest {
        val r = c.attempt {
            val person = graph.entity(id) ?: return@attempt PersonLoad.Gone
            val all = graph.commitments(openOnly = true).filter { it.entityId == id }
            PersonLoad.Ready(
                PersonDetail(
                    person = person,
                    items = itemsByIds(graph.itemsOf(id, 200)),
                    iOwe = all.filter { it.direction == "mine" },
                    theyOwe = all.filter { it.direction != "mine" },
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> PersonLoad.Failed
            Outcome.Locked -> PersonLoad.Loading
        }
    }

    fun retry() { c.changed() }

    private fun change(block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Unit) {
        scope.launch { c.changeAndSay(null, R.string.msg_action_failed, block) }
    }

    fun rename(id: String, name: String) {
        if (name.isBlank()) return
        change { db.transaction { graph.renameEntity(id, name.trim()) } }
    }

    /** "Asha" and "Asha S." are the same person: everything of [drop] moves onto [keep]. */
    fun merge(keep: String, drop: String, then: () -> Unit) {
        scope.launch {
            if (c.changeAndSay(R.string.msg_merged, R.string.msg_action_failed) { db.transaction { graph.mergeEntities(keep, drop) } } is Outcome.Ok) then()
        }
    }

    fun confirm(id: String) = change { graph.confirmEntity(id) }

    /** "This is not a person": hidden, and never made again. */
    fun reject(id: String, then: () -> Unit) {
        scope.launch { if (c.changeAndSay(R.string.msg_person_removed, R.string.msg_action_failed) { graph.rejectEntity(id) } is Outcome.Ok) then() }
    }

    fun forget(id: String, withItems: Boolean, then: () -> Unit) {
        scope.launch { if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetEntity(id, withItems) } is Outcome.Ok) then() }
    }

    fun setCommitmentState(id: String, state: String) = change { graph.setCommitmentState(id, state) }
}
