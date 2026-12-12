package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.Link
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/** A link of an item, with the name of what it points at ("mentions Asha Sharma"). */
data class LinkView(val link: Link, val targetName: String?, val targetEntityId: String?, val targetType: EntityType?)

data class ItemDetail(
    val item: Item,
    val extractions: List<StoredExtraction>,
    val links: List<LinkView>,
    val commitments: List<Commitment>,
)

sealed interface ItemLoad {
    data object Loading : ItemLoad
    data object Gone : ItemLoad
    /** Reading failed (not because Engram is locked). */
    data object Failed : ItemLoad
    data class Ready(val detail: ItemDetail) : ItemLoad
}

/** Reading one item with everything derived from it, and the person's corrections to it. */
class ItemModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<ItemLoad> = c.version.mapLatest {
        val r = c.attempt {
            val item = getItem(id) ?: return@attempt ItemLoad.Gone
            val names = graph.entities(null, 5000).associateBy { it.id }
            ItemLoad.Ready(
                ItemDetail(
                    item = item,
                    extractions = graph.extractionsOf(id),
                    links = graph.linksOf(id).filter { it.srcId == id }.map { l ->
                        val e = if (l.dstType == "entity") names[l.dstId] else null
                        LinkView(l, e?.name, e?.id, e?.type)
                    },
                    commitments = graph.commitments(false, id),
                ),
            )
        }
        when (r) {
            is Outcome.Ok -> r.value
            is Outcome.Failed -> ItemLoad.Failed
            Outcome.Locked -> ItemLoad.Loading
        }
    }

    fun retry() { c.changed() }

    /** A change the person made on this screen: if it did not go through, they are told (nothing is said when Engram locked meanwhile). */
    private fun change(block: io.github.namanwtf.engram.core.store.MemoryStore.() -> Unit) {
        scope.launch { c.changeAndSay(null, R.string.msg_action_failed, block) }
    }

    fun confirmExtraction(e: StoredExtraction) = change { graph.setExtractionState(e.id, UserState.CONFIRMED) }

    /** "This is wrong": the fact is hidden and never comes back when the text is read again. Its links and promise go with it. */
    fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>) {
        scope.launch {
            // "removed" is said only when it was (the change is one transaction: it happens completely or not at all)
            c.changeAndSay(R.string.msg_fact_removed, R.string.msg_action_failed) {
                db.transaction {
                    graph.setExtractionState(e.id, UserState.REJECTED)
                    links.filter { it.link.extractionId == e.id }.forEach { graph.setLinkState(it.link.id, UserState.REJECTED) }
                    if (e.kind == "promise") {
                        val what = e.attrs["what"] ?: e.value
                        commitments.filter { it.what == what && it.state == "open" }.forEach { graph.setCommitmentState(it.id, "dropped") }
                    }
                }
            }
        }
    }

    fun restoreExtraction(e: StoredExtraction) = change { graph.setExtractionState(e.id, UserState.AUTO) }

    fun rejectLink(l: Link) = change { graph.setLinkState(l.id, UserState.REJECTED) }

    fun setCommitmentState(id: String, state: String) = change { graph.setCommitmentState(id, state) }

    /** The person's name on a fact was spelled wrong or is someone else: rename the person it points at (this may merge two people). */
    fun renameEntity(entityId: String, name: String) {
        if (name.isBlank()) return
        change { db.transaction { graph.renameEntity(entityId, name.trim()) } }
    }

    fun saveText(id: String, title: String, text: String) {
        scope.launch { c.changeAndSay(R.string.msg_item_updated, R.string.msg_save_failed) { updateItem(id, title = title.trim(), text = text.trim()) } }
    }

    fun setSensitivity(id: String, s: Sensitivity) = change { updateItem(id, sensitivity = s) }

    fun clearDue(id: String) = change { updateItem(id, clearDue = true) }

    /** [then] runs only when the item was really forgotten. */
    fun forget(id: String, then: () -> Unit) {
        scope.launch {
            if (c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetItem(id) } is Outcome.Ok) then()
        }
    }
}
