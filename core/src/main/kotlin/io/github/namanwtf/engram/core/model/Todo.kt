package io.github.namanwtf.engram.core.model

/**
 * A to-do another app sends over Cosmos Link (`memory.todo.add`, D441; spec/cosmos-link-v1-memory.md sections 2.2 and 3.10). It is
 * kept as a commitment, the row every to-do of Engram's TASKS list is, on the note it belongs to: [noteId] when the caller named one
 * it may read, else the caller's own "AI to-dos" note.
 */
data class NewTodo(
    val text: String,
    val due: Long? = null,
    val remindAt: Long? = null,
    /** The caller's own label for who made it (`from`): kept as it said, and never taken for who the caller is. */
    val label: String,
    /** The note or session it belongs to: an item id, or a session's `s_` id. */
    val noteId: String? = null,
    /** Who it is for, then anyone else it names. The first is the to-do's person; the others are named on its note. */
    val people: List<String> = emptyList(),
    /** Who sent it, as Engram knows the caller (its pinned name, else its package). */
    val author: String,
    /** The classes the caller may read: [noteId] must be one of them, or the to-do goes on the caller's own note. */
    val readable: Set<Sensitivity> = emptySet(),
    /** When the caller sent it (a queued one keeps that time). */
    val at: Long,
)

/** What `memory.session` sends (spec section 3.4): one AI task, how it ended, and what it left. Kept as an "AI chat" note (D425). */
data class NewSession(
    /** The caller's own name for itself: a label. Engram records [author] as well. */
    val label: String,
    val task: String,
    val outcome: String,
    val decided: List<String> = emptyList(),
    val learned: List<String> = emptyList(),
    val todo: List<String> = emptyList(),
    /** When the task ended. */
    val at: Long,
    /** The `agent.act` it ran for; with [author], it names the session, so sending it again updates it. */
    val workId: String? = null,
    val author: String,
)

/** `memory.todo.done` that waited while Engram was locked: the to-do's id and who asked. */
data class TodoDone(val id: String, val author: String, val at: Long)

/** A to-do as the Link shows it (section 2.2). [from] is `person`, `engram`, `atom` (Atom's digest) or the label a caller gave. */
data class LinkTodo(
    val id: String,
    val text: String,
    val due: Long?,
    val remindAt: Long?,
    val from: String,
    val noteId: String,
    val people: List<String>,
    val done: Boolean,
    val doneAt: Long?,
    val createdAt: Long,
    val updatedAt: Long,
)

sealed class TodoResult {
    /** Kept, or the same open to-do from the same caller was already there ([duplicate]); [id] is the Link's `t_` id. */
    data class Stored(val id: String, val duplicate: Boolean = false) : TodoResult()
    data class Refused(val reason: RememberResult.Reason) : TodoResult()
}

sealed class SessionResult {
    /** [id] is the session's `s_` id; [updated] when the same session was sent before. */
    data class Stored(val id: String, val updated: Boolean, val todos: Int, val lessons: Int) : SessionResult()
    data class Refused(val reason: RememberResult.Reason) : SessionResult()
    /** The person forgot this session: sent again, it stays forgotten. */
    data object Forgotten : SessionResult()
}
