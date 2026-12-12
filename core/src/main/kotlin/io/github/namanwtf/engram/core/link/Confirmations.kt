package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.store.ActResult
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * Things another app asked for that need a tap from the user first (forget, a calendar entry, anything that sends, pays, books or
 * deletes). The request waits here; only the user's tap in Engram makes it happen. A request nobody confirmed in a day lapses.
 */
class Confirmations(private val store: MemoryStore) {
    data class Pending(val id: String, val kind: String, val caller: String, val createdAt: Long, val summary: String)

    private val db get() = store.db

    fun request(kind: String, payload: String, caller: String): String = synchronized(store.lock) {
        val id = Ids.new(store.now())
        db.execute("INSERT INTO pending_confirmations(id, kind, payload, caller, created_at) VALUES(?,?,?,?,?)", listOf(id, kind, payload, caller, store.now()))
        store.audit.log(caller, "confirmation_requested", kind, "", 1)
        id
    }

    fun pending(): List<Pending> = synchronized(store.lock) {
        val cutoff = store.now() - EXPIRY_MS
        db.execute("UPDATE pending_confirmations SET state = 'expired' WHERE state = 'pending' AND created_at < ?", listOf(cutoff))
        db.query("SELECT id, kind, payload, caller, created_at FROM pending_confirmations WHERE state = 'pending' ORDER BY created_at DESC") {
            Pending(it.getString(0), it.getString(1), it.getString(3), it.getLong(4), summaryOf(it.getString(1), it.getString(2)))
        }
    }

    private fun summaryOf(kind: String, payload: String): String = when (kind) {
        "forget" -> "Forget “" + (store.getItem(payload)?.title?.ifBlank { null } ?: store.getItem(payload)?.text?.take(60) ?: "an item that is already gone") + "”"
        "card_action" -> {
            val (cardId, actionId) = payload.split('|').let { it.getOrElse(0) { "" } to it.getOrElse(1) { "" } }
            val card = store.cards.get(cardId)
            (card?.actions?.firstOrNull { it.id == actionId }?.label ?: "Run an action") + (card?.let { ": " + it.title } ?: "")
        }
        else -> kind
    }

    /** The user said yes. Returns a short result for the screen, or null if the request is gone or lapsed. */
    fun confirm(id: String): String? = synchronized(store.lock) {
        val row = db.query("SELECT kind, payload, caller, created_at FROM pending_confirmations WHERE id = ? AND state = 'pending'", listOf(id)) {
            arrayOf(it.getString(0), it.getString(1), it.getString(2), it.getLong(3).toString())
        }.firstOrNull() ?: return null
        if (row[3].toLong() < store.now() - EXPIRY_MS) { db.execute("UPDATE pending_confirmations SET state = 'expired' WHERE id = ?", listOf(id)); return null }
        val result = when (row[0]) {
            "forget" -> { val r = store.forgetter.forgetItem(row[1]); "Forgot ${r.items} item" }
            "card_action" -> {
                val p = row[1].split('|')
                when (val r = store.cards.actInternal(p[0], p[1], confirmed = true)) {
                    is ActResult.Done -> r.deepLink ?: r.text ?: "Done"
                    is ActResult.Failed -> r.reason
                    is ActResult.NeedsConfirmation -> "Needs a confirmation"
                }
            }
            else -> "Not supported"
        }
        db.execute("UPDATE pending_confirmations SET state = 'confirmed' WHERE id = ?", listOf(id))
        store.audit.log("user", "confirmation_accepted", row[0], "for ${row[2]}", 1)
        result
    }

    fun reject(id: String) = synchronized(store.lock) {
        db.execute("UPDATE pending_confirmations SET state = 'rejected' WHERE id = ? AND state = 'pending'", listOf(id))
        store.audit.log("user", "confirmation_rejected", "", "", 1)
    }

    private companion object { const val EXPIRY_MS = 24L * 3600 * 1000 }
}
