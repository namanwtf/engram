package io.github.namanwtf.engram.ui.memory

import io.github.namanwtf.engram.core.model.EntityType
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.ui.state.ItemDetail

/** One person, place, organisation or project a note appears with (D430), and in how many notes it appears (this one included). */
data class Appearance(val entityId: String, val name: String, val type: EntityType, val notes: Int)

/**
 * "Appears in" (D430): what the note is linked to in the graph Engram keeps, each once, people first, then places, organisations and
 * projects (the order of the facts, D428), each with the number of notes it is in. Only links nobody cut, to entities nobody rejected
 * (a rejected entity has no name to show). Read only: nothing here writes.
 */
object NoteAppears {
    private val ORDER = listOf(EntityType.PERSON, EntityType.PLACE, EntityType.ORG, EntityType.PROJECT)

    fun of(d: ItemDetail): List<Appearance> = d.links
        .filter { it.link.userState != UserState.REJECTED }
        .mapNotNull { v ->
            val id = v.targetEntityId ?: return@mapNotNull null
            val type = v.targetType ?: return@mapNotNull null
            val name = v.targetName?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            // this note is one of them, whatever the count read a moment before said
            Appearance(id, name, type, (d.entityCounts[id] ?: 1).coerceAtLeast(1))
        }
        .distinctBy { it.entityId }
        .sortedBy { ORDER.indexOf(it.type) }
}
