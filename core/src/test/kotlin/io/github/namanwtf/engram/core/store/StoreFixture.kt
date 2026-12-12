package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.extract.Extractor
import io.github.namanwtf.engram.core.extract.RuleExtractor
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.search.HashingEmbedder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

/** A store over plain SQLite, in memory or in a file, with a clock the test moves. */
class StoreFixture(file: File? = null, extractor: Extractor = RuleExtractor, embedder: io.github.namanwtf.engram.core.search.Embedder = HashingEmbedder()) {
    val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    var clock: Long = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, zone).toInstant().toEpochMilli() // Friday
    val db = JdbcSqlDb.migrated(file)
    val blobs = MemoryBlobStore()
    val keys = VaultKeys(VaultKeys.newMasterKey())
    val store = MemoryStore(db, keys, blobs, embedder, extractor, { clock }, zone)

    init { store.open() }

    fun at(y: Int, mo: Int, d: Int, h: Int = 10, mi: Int = 0): Long = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()

    fun note(text: String, title: String = "", source: CaptureSource = CaptureSource.MANUAL, kind: ItemKind = ItemKind.NOTE,
             direction: Direction = Direction.SELF, sender: String? = null, thread: String? = null, createdAt: Long = clock, app: String? = null,
             attachments: List<io.github.namanwtf.engram.core.model.NewAttachment> = emptyList()): String {
        val r = store.capture(NewCapture(source, kind, text, title, createdAt, direction = direction, sender = sender, thread = thread, app = app, attachments = attachments))
        return (r as CaptureResult.Stored).itemId
    }
}
