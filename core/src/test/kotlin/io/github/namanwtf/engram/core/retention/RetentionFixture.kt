package io.github.namanwtf.engram.core.retention

import io.github.namanwtf.engram.core.ai.AiTemplates
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.ai.DigestWork
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.shots.DAY
import io.github.namanwtf.engram.core.shots.ShotsFixture
import io.github.namanwtf.engram.core.store.Digests
import io.github.namanwtf.engram.core.store.StoredDigest
import kotlin.test.assertTrue

/**
 * Notes as retention sees them (D427). [ready] is a screenshot that passes all eight checks: old enough, read (with words), its
 * preview there, its way back kept (a screenshot's origin row), Atom's digest of it stored, and no work waiting.
 */
class RetentionFixture {
    val s = ShotsFixture()
    val f get() = s.f
    val store get() = s.store
    val db get() = s.f.db
    val now get() = s.now
    val retention get() = store.retention

    /** A small budget for the budget's tests: 100 000 bytes, floor 90 000 (a screenshot's original is 40 000). */
    val small = RetentionPolicy(budgetBytes = 100_000, floorPercent = 90)

    /** A screenshot [daysAgo] days old that passes every check (but the age, when it is young). */
    fun ready(daysAgo: Double = 120.0, text: String = "a receipt from the shop"): String {
        val id = s.shot(daysAgo, text)
        checked(id)
        return id
    }

    /** Atom's digest of [id] as it reads now, and its work done. */
    fun checked(id: String) {
        val item = store.getItem(id)!!
        assertTrue(store.digests.put(StoredDigest(id, "A receipt", "From the shop", Digests.ENGINE_ATOM, "m", DigestWork.inputHash(item), AiTemplates.DIGEST_V, now)))
        settle(id)
    }

    /** No work waits on [id] (what the workers do when they finish). */
    fun settle(id: String) {
        db.execute("UPDATE jobs SET state = 'done' WHERE item_id = ? AND state = 'pending'", listOf(id))
    }

    /** A recording shared into Engram [daysAgo] days old, transcribed to [transcript] (null: not yet), checked. */
    fun voice(daysAgo: Double = 120.0, transcript: String? = "call the plumber about the leak", typed: String = ""): String {
        val at = f.clock - (daysAgo * DAY).toLong()
        val saved = f.clock
        f.clock = at
        val id = f.note(typed, source = CaptureSource.SHARE, kind = ItemKind.VOICE, createdAt = at,
            attachments = listOf(NewAttachment("audio", "audio/ogg", ByteArray(30_000) { (it * 3).toByte() })))
        f.clock = saved
        if (transcript != null) {
            val att = store.getItem(id)!!.attachments.single { it.kind == "audio" }.id
            store.setTranscript(id, att, transcript, "test-asr", "en", 0.9f)
        }
        if (transcript != null || typed.isNotBlank()) checked(id)
        return id
    }

    fun plan(policy: RetentionPolicy = RetentionPolicy.DEFAULT) = retention.plan(now, policy)
    fun planned(policy: RetentionPolicy = RetentionPolicy.DEFAULT) = plan(policy).candidates.map { it.itemId }
    fun failing(id: String, skipAge: Boolean = false) = retention.failing(id, now, skipAge = skipAge)

    /** Everything a delete would touch, to show nothing changed. */
    fun snapshot(): List<Any> = listOf(
        db.query("SELECT id, item_id, kind, size, blob_name FROM attachments ORDER BY id", emptyList()) { (0..4).map { n -> it.getStringOrNull(n) } },
        db.query("SELECT key, value FROM meta ORDER BY key", emptyList()) { it.getString(0) to it.getStringOrNull(1) },
        db.query("SELECT item_id, attachment_id, text FROM recognized_text ORDER BY item_id, created_at", emptyList()) { (0..2).map { n -> it.getStringOrNull(n) } },
        db.query("SELECT id, actor, action FROM audit ORDER BY id", emptyList()) { (0..2).map { n -> it.getStringOrNull(n) } },
        s.blobs.blobs.mapValues { it.value.contentHashCode() },
    )

    /** The file name of [id]'s preview. */
    fun thumbBlob(id: String): String =
        db.queryOne("SELECT blob_name FROM attachments WHERE item_id = ? AND kind = 'thumb'", listOf(id)) { it.getString(0) }!!

    /** An open card on [id]. */
    fun card(id: String, state: String = "open") {
        db.execute(
            "INSERT INTO cards(id, kind, dedupe_key, item_id, title, subtitle, reason, priority, sensitivity, state, created_at, actions) " +
                "VALUES(?, 'reply_owed', ?, ?, 't', 's', 'r', 1, 'personal', ?, 1, '[]')",
            listOf("c-$id-$state", "k-$id-$state", id, state),
        )
    }

    /** One more original on [id], added as a row (a picture's text not read; a file Engram cannot read). */
    fun extra(id: String, kind: String, mime: String, size: Long = 50_000): String {
        val att = "x-$id-$kind-${size}"
        db.execute(
            "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
            listOf(att, id, kind, mime, size, "blob$att".filter { it.isLetterOrDigit() }, ByteArray(1), now),
        )
        return att
    }
}
