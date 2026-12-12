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
    data class Ready(val detail: ItemDetail) : ItemLoad
}

/** Reading one item with everything derived from it, and the person's corrections to it. */
class ItemModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    fun detail(id: String): Flow<ItemLoad> = c.version.mapLatest {
        c.store {
            val item = getItem(id) ?: return@store ItemLoad.Gone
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
        } ?: ItemLoad.Loading
    }

    fun confirmExtraction(e: StoredExtraction) { scope.launch { c.mutate { graph.setExtractionState(e.id, UserState.CONFIRMED) } } }

    /** "This is wrong": the fact is hidden and never comes back when the text is read again. Its links and promise go with it. */
    fun rejectExtraction(e: StoredExtraction, links: List<LinkView>, commitments: List<Commitment>) {
        scope.launch {
            c.mutate {
                db.transaction {
                    graph.setExtractionState(e.id, UserState.REJECTED)
                    links.filter { it.link.extractionId == e.id }.forEach { graph.setLinkState(it.link.id, UserState.REJECTED) }
                    if (e.kind == "promise") {
                        val what = e.attrs["what"] ?: e.value
                        commitments.filter { it.what == what && it.state == "open" }.forEach { graph.setCommitmentState(it.id, "dropped") }
                    }
                }
            }
            c.message(R.string.msg_fact_removed)
        }
    }

    fun restoreExtraction(e: StoredExtraction) { scope.launch { c.mutate { graph.setExtractionState(e.id, UserState.AUTO) } } }

    fun rejectLink(l: Link) { scope.launch { c.mutate { graph.setLinkState(l.id, UserState.REJECTED) } } }

    fun setCommitmentState(id: String, state: String) { scope.launch { c.mutate { graph.setCommitmentState(id, state) } } }

    /** The person's name on a fact was spelled wrong or is someone else: rename the person it points at (this may merge two people). */
    fun renameEntity(entityId: String, name: String) {
        if (name.isBlank()) return
        scope.launch { c.mutate { db.transaction { graph.renameEntity(entityId, name.trim()) } } }
    }

    fun saveText(id: String, title: String, text: String) {
        scope.launch {
            c.mutate { updateItem(id, title = title.trim(), text = text.trim()) }
            c.message(R.string.msg_item_updated)
        }
    }

    fun setSensitivity(id: String, s: Sensitivity) { scope.launch { c.mutate { updateItem(id, sensitivity = s) } } }

    fun clearDue(id: String) { scope.launch { c.mutate { updateItem(id, clearDue = true) } } }

    fun forget(id: String, then: () -> Unit) {
        scope.launch {
            val r = c.mutate { forgetter.forgetItem(id) }
            if (r != null) { c.message(R.string.msg_forgotten); then() }
        }
    }
}
