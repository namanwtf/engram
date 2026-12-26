package io.github.namanwtf.engram.link

import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.ai.AiAudit
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiPrivacy
import io.github.namanwtf.engram.core.ai.AiProtocol
import io.github.namanwtf.engram.core.link.CapabilityTokens
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * Reads the text in an item's pictures with Atom's on-device reader (D448), the Cosmos Link counterpart of Engram's own [OcrRunner].
 * It is used when Engram would read a picture and "Use Atom's AI" is on and Atom offers on-device `read_text`; otherwise, and whenever
 * anything here does not work out, Engram reads with its own built-in reader instead.
 *
 * No picture bytes cross the Link: for each picture Engram mints a one-time capability token (into [EngramApp.linkTokens], the same
 * registry the Cosmos Link service redeems against) and sends Atom `engram://file/<id>?once=<token>`; Atom fetches the bytes itself
 * through Engram's `open(uri)`, on-device only. The token is for that one file, from Atom only, and dies with the request or the lock.
 *
 * Privacy: a picture is never sent to a cloud model (`ai.read_text` is always `on_device_only`), and an item that is sensitive, a call,
 * a stay or archived is never handed to Atom at all — Engram reads those itself. Store calls hold the store's lock only to read the
 * item's facts and to write the text, never while the Link call runs, so this is safe to call off the main thread and from a job.
 */
object AtomReader {
    /** How long a single picture's read may take. */
    private const val READ_DEADLINE_MS = 30_000L
    /** How long a minted token stays good: the read deadline plus the small margin Engram itself waits beyond it, and no more. */
    private const val TOKEN_TTL_MS = READ_DEADLINE_MS + 2_000L

    /** One picture read on Atom, held until the whole item has read so the text is filed in one pass. */
    private data class PicRead(val attachmentId: String, val text: String, val confidence: Float, val model: String)

    /**
     * Reads every picture of [itemId] through Atom, files the text with [MemoryStore.setImageText], and returns the outcome; or null to
     * leave the item to Engram's own reader (the switch is off, Atom is not installed or able, it offers no on-device `read_text`, the
     * item may not be sent, it has no picture, or a read failed). Nothing is written until every picture has read, so a failure part way
     * through leaves the item untouched for a clean fallback. Blocking on the Link call: call it off the main thread.
     *
     * [shouldStop] is checked before each picture: a background run that must give way (the person asked for a transcription, or the job
     * was stopped) breaks out with [OcrOutcome.Locked] so the batch leaves the item queued, exactly as a mid-read local stop does. A single
     * picture's Atom read is a remote call that can only be bounded by its deadline, so the window between checks is at most one picture.
     */
    suspend fun readItem(app: EngramApp, itemId: String, shouldStop: () -> Boolean = { false }, client: AiClient = AiClient(app)): OcrOutcome? {
        if (!app.prefs.aiUseAtom) return null
        val session = app.vault.session ?: return null
        fun <T> onStore(block: MemoryStore.() -> T): T? = synchronized(session.store.lock) { if (app.vault.session !== session) null else session.store.block() }

        val item = onStore { getItem(itemId) } ?: return null
        // Engram reads these itself: a call or a stay (never leaves the phone), an archived item, or one already known sensitive
        if (LocalOnly.isLocalOnly(item) || item.state == "archived" || item.sensitivity == Sensitivity.SENSITIVE) return null
        val pictures = item.attachments.filter { it.kind == "image" }
        if (pictures.isEmpty()) return null

        val languages = buildList {
            app.resources.configuration.locales[0]?.language?.takeIf { it.isNotBlank() }?.let { add(it) }
            if (app.prefs.ocrAlsoHindi) add("hi")
        }.distinct()

        val result = client.batch(allowCloud = false) { b ->
            // Atom offers no model that reads text on this phone: leave the whole item to Engram's reader
            if (!b.info.canOnDevice(AiProtocol.CAN_READ_TEXT)) return@batch null
            val cert = CallerIdentity.certs(app.packageManager, b.provider)?.firstOrNull() ?: return@batch null
            // read every picture first; write and audit only once the whole item succeeds (mirrors OcrItem.read), so a failure part way
            // through leaves nothing half-written and the local reader takes the item cleanly, with no stale "read by Atom" audit row
            val reads = ArrayList<PicRead>(pictures.size)
            for (a in pictures) {
                if (shouldStop() || app.vault.session !== session) return@batch OcrOutcome.Locked
                if (a.mime !in AiProtocol.READ_TEXT_MIMES) return@batch null // a format Atom does not take: Engram reads the item itself
                val token = app.linkTokens.mint(a.id, b.provider, cert, TOKEN_TTL_MS, System.currentTimeMillis())
                val uri = "engram://file/${a.id}${CapabilityTokens.ONCE_PARAM}$token"
                val read = when (val o = b.readText(uri, a.mime, languages, READ_DEADLINE_MS).outcome) {
                    is AiOutcome.Ok -> o.value
                    is AiOutcome.Err -> return@batch null // this picture did not read on Atom: let Engram read the whole item
                }
                val conf = read.lines.map { it.confidence }.average().let { if (it.isNaN()) 0.0 else it }.toFloat()
                reads += PicRead(a.id, read.text, conf, read.model.ifBlank { b.provider })
            }
            onStore {
                for (r in reads) {
                    setImageText(itemId, r.attachmentId, r.text, r.confidence, r.model)
                    // one row per ai.read_text call (D448): the item id goes in ids= so forgetting the item scrubs it; never the text
                    audit.log(
                        actor = b.provider, action = AuditAction.AI_GENERATE, dataClass = AiPrivacy.ON_DEVICE_ONLY.wire,
                        detail = "task=read_text chars=${r.text.length} where=on_device result=ok ids=$itemId",
                        n = 1, allowed = true, maxDetail = AiAudit.MAX_DETAIL,
                    )
                }
            } ?: return@batch OcrOutcome.Locked
            val chars = reads.sumOf { it.text.length }
            if (chars == 0) OcrOutcome.NothingFound
            else OcrOutcome.Read(chars, (reads.sumOf { it.confidence.toDouble() * it.text.length } / chars).toFloat())
        }
        // Err from the binding (not installed, no AI role, cloud_refused, bind failed) → null → Engram's own reader takes the item
        return (result as? AiOutcome.Ok)?.value
    }
}
