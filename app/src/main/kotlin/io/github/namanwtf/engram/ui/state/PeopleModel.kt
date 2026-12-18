package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Entity
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.people.LoopFilter
import io.github.namanwtf.engram.core.people.LoopSide
import io.github.namanwtf.engram.core.people.OpenLoop
import io.github.namanwtf.engram.core.people.People
import io.github.namanwtf.engram.core.people.PersonSummary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PeopleState(val loaded: Boolean = false, val failed: Boolean = false, val people: List<Entity> = emptyList())

/**
 * One person page (D184): the header, what is open between the owner and them (both ways, with reasons), and the timeline of memories
 * and calls with them, newest first, [hasMore] when another page waits.
 */
data class PersonDetail(
    val summary: PersonSummary,
    /** What the owner owes them: replies, promises, missed calls not returned. */
    val iOwe: List<OpenLoop>,
    /** What they owe the owner: their promises, questions the owner asked them. */
    val theyOwe: List<OpenLoop>,
    val items: List<Item>,
    val hasMore: Boolean,
    /** Their row on the "What matters" important list (part 6), or null when they are not on it. */
    val importantId: String? = null,
    /** What matters to me is on (D301): only then does the page offer the "important" switch. */
    val mattersOn: Boolean = true,
) {
    val important: Boolean get() = importantId != null
    val person: Entity get() = summary.person
}

sealed interface PersonLoad {
    data object Loading : PersonLoad
    data object Gone : PersonLoad
    data object Failed : PersonLoad
    data class Ready(val detail: PersonDetail) : PersonLoad
}

class PeopleModel(private val c: AppController, private val scope: CoroutineScope, loops: LoopsModel) : LoopActions by loops {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PeopleState> = c.version.mapLatest {
        when (val r = c.attempt { PeopleState(loaded = true, people = graph.entities(EntityType.PERSON, 1000)) }) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> PeopleState(failed = true)
            Outcome.Locked -> PeopleState()
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), PeopleState())

    /** How many pages of the timeline each open person page shows. */
    private val pages = MutableStateFlow<Map<String, Int>>(emptyMap())

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<PersonLoad> = combine(c.version, pages.map { it[id] ?: 1 }.distinctUntilChanged()) { _, n -> n }.mapLatest { n ->
        val r = c.attempt {
            val summary = people.summary(id) ?: return@attempt PersonLoad.Gone
            // Engram's own page: the missed calls with them too (D181)
            val open = loops.list(filter = LoopFilter(personId = id, includeLocal = true)).loops
            val important = matters.importantPeople().firstOrNull { it.entityId == id }?.id
            val page = people.timeline(id, limit = People.PAGE * n)
            PersonLoad.Ready(
                PersonDetail(
                    summary = summary,
                    iOwe = open.filter { it.side == LoopSide.I_OWE },
                    theyOwe = open.filter { it.side == LoopSide.OWED_TO_ME },
                    items = page.items,
                    hasMore = page.next != null,
                    importantId = important,
                    mattersOn = matters.enabled,
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> PersonLoad.Failed
            Outcome.Locked -> PersonLoad.Loading
        }
    }

    fun showMore(id: String) = pages.update { it + (id to ((it[id] ?: 1) + 1)) }

    /** The "important" switch of the person header: on the "What matters" list (part 6, D170) or off it. */
    fun setImportant(d: PersonDetail, on: Boolean) {
        val r = d.importantId
        if (on) change(null, { matters.addPerson(d.person.name, d.person.id) != null })
        else if (r != null) change(null, { matters.removePerson(r) != null })
    }

    fun retry() { c.changed() }

    private fun change(ok: Int?, block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Boolean, then: () -> Unit = {}) {
        scope.launch {
            when (val r = c.change(block)) {
                is Outcome.Ok -> if (r.value) { ok?.let { c.message(it) }; then() } else c.message(R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** A new name; the old one stays an alias. A name another person has merges the two, and [then] closes this page. */
    fun rename(id: String, name: String, then: () -> Unit = {}) {
        if (name.isBlank()) return
        change(R.string.msg_renamed, { people.rename(id, name.trim()) }) {
            scope.launch { if (c.attempt { graph.entity(id) } .let { it is Outcome.Ok && it.value == null }) then() }
        }
    }

    /** "Asha" and "Asha S." are the same person: everything of [drop] moves onto [keep]. */
    fun merge(keep: String, drop: String, then: () -> Unit) = change(R.string.msg_merged, { people.merge(keep, drop) }, then)

    /** This memory is about someone else: its mention moves to [name]. */
    fun split(id: String, itemId: String, name: String) {
        if (name.isBlank()) return
        scope.launch {
            when (val r = c.change { people.split(id, itemId, name.trim()) }) {
                is Outcome.Ok -> if (r.value != null) c.message(R.string.msg_split, name.trim()) else c.message(R.string.msg_action_failed)
                is Outcome.Failed -> c.message(R.string.msg_action_failed)
                Outcome.Locked -> Unit
            }
        }
    }

    /** "This is not a person": hidden, and never made again. */
    fun reject(id: String, then: () -> Unit) = change(R.string.msg_person_removed, { people.notAPerson(id) }, then)

    fun forget(id: String, withItems: Boolean, then: () -> Unit) {
        scope.launch { if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetEntity(id, withItems) } is Outcome.Ok) then() }
    }
}
