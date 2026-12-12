package io.github.namanwtf.engram.core.inbox

import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.SealedBox
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

@Serializable
private data class AttachmentHeader(val kind: String, val mime: String, val size: Int)

@Serializable
private data class EventHeader(
    val calendarId: String,
    val eventId: Long,
    val start: Long,
    val end: Long,
    val allDay: Boolean = false,
    val location: String = "",
    val attendees: List<String> = emptyList(),
)

@Serializable
private data class Header(
    val v: Int = 1,
    val source: String,
    val kind: String,
    val text: String = "",
    val title: String = "",
    val createdAt: Long,
    val sensitivity: String? = null,
    val direction: String = "self",
    val sender: String? = null,
    val app: String? = null,
    val thread: String? = null,
    val dueAt: Long? = null,
    val people: List<String> = emptyList(),
    val actor: String = "user",
    val attachments: List<AttachmentHeader> = emptyList(),
    // optional fields added later: an older reader ignores them, a missing one reads as null
    val sourceKey: String? = null,
    val event: EventHeader? = null,
)

/**
 * A capture on its way into the memory while Engram is locked. Wire format (before sealing):
 * `[4 bytes: header length][header JSON][attachment 0 bytes][attachment 1 bytes]...`, then sealed with [SealedBox] to the inbox
 * public key. Anything that can write a file can add an envelope; only an unlocked Engram can open one.
 */
object Envelope {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    const val MAX_ATTACHMENT = 32 * 1024 * 1024
    /** The largest sealed envelope an inbox accepts. A 10-minute voice note (19.2 MB of WAV) fits in one envelope with room to spare. */
    const val MAX_SEALED_BYTES = 64L * 1024 * 1024

    fun encode(c: NewCapture): ByteArray {
        val header = Header(
            source = c.source.wire, kind = c.kind.wire, text = c.text, title = c.title, createdAt = c.createdAt,
            sensitivity = c.sensitivity?.wire, direction = c.direction.name.lowercase(), sender = c.sender, app = c.app, thread = c.thread,
            dueAt = c.dueAt, people = c.people, actor = c.actor,
            attachments = c.attachments.map { AttachmentHeader(it.kind, it.mime, it.bytes.size) },
            sourceKey = c.sourceKey,
            event = c.event?.let { EventHeader(it.calendarId, it.eventId, it.start, it.end, it.allDay, it.location, it.attendees) },
        )
        val h = json.encodeToString(header).toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(h.size + 4 + c.attachments.sumOf { it.bytes.size })
        out.write(ByteBuffer.allocate(4).putInt(h.size).array())
        out.write(h)
        c.attachments.forEach { out.write(it.bytes) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): NewCapture {
        if (bytes.size < 4) throw CryptoException("envelope too short")
        val hl = ByteBuffer.wrap(bytes, 0, 4).int
        if (hl <= 0 || hl > bytes.size - 4) throw CryptoException("bad envelope header")
        val h = try { json.decodeFromString<Header>(String(bytes, 4, hl, Charsets.UTF_8)) } catch (e: Exception) { throw CryptoException("bad envelope header", e) }
        if (h.v != 1) throw CryptoException("unknown envelope version ${h.v}")
        var pos = 4 + hl
        val atts = h.attachments.map { a ->
            if (a.size < 0 || a.size > MAX_ATTACHMENT || pos + a.size > bytes.size) throw CryptoException("bad attachment size")
            NewAttachment(a.kind, a.mime, bytes.copyOfRange(pos, pos + a.size)).also { pos += a.size }
        }
        return NewCapture(
            source = CaptureSource.parse(h.source), kind = ItemKind.parse(h.kind), text = h.text, title = h.title, createdAt = h.createdAt,
            sensitivity = h.sensitivity?.let { Sensitivity.parse(it) },
            direction = Direction.entries.firstOrNull { it.name.equals(h.direction, true) } ?: Direction.SELF,
            sender = h.sender, app = h.app, thread = h.thread, dueAt = h.dueAt, people = h.people, attachments = atts, actor = h.actor,
            sourceKey = h.sourceKey,
            event = h.event?.let { EventDetails(it.calendarId, it.eventId, it.start, it.end, it.allDay, it.location, it.attendees) },
        )
    }

    fun seal(inboxPublic: ByteArray, c: NewCapture): ByteArray = SealedBox.seal(inboxPublic, encode(c))

    fun open(inboxPrivate: ByteArray, inboxPublic: ByteArray, sealed: ByteArray): NewCapture = decode(SealedBox.open(inboxPrivate, inboxPublic, sealed))
}
