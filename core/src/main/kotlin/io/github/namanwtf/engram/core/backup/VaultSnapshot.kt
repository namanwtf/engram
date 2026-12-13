package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.crypto.CryptoException
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.export.ExportException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * Snapshot format 1 (docs/export-format.md, D131): a copy of the files of a locked vault, which are ciphertext already, in one container.
 *
 * ```
 * "ENGS" | format (1 byte) = 1 | header length (2 bytes, big endian) | header (UTF-8 "key=value\n" lines, fixed order)
 * entries:  1 | path length (2 bytes) | path (UTF-8) | size (8 bytes) | the file's bytes
 * end:    127 | count (4 bytes) | count x SHA-256 of each entry's bytes | SHA-256 of every byte of the file before it
 * ```
 *
 * Only the files of [allowed] are ever in it (the allowlist), `vault/mk.rec` first. Nothing in the container is a MAC: a locked job has
 * no key. The trailer catches corruption; the parts authenticate themselves when they are opened (threat model, "Automatic backup").
 */
object SnapshotFormat {
    const val FORMAT = 1
    const val MAX_HEADER = 4096
    const val MAX_PATH = 160
    const val MAX_ENTRIES = 2_000_000
    const val MAX_ENTRY_BYTES = 64L shl 30
    /** `mk.rec`, `inbox.pub` and `inbox.key` are a few hundred bytes. */
    const val MAX_KEY_FILE = 64 * 1024
    internal const val REC_ENTRY = 1
    internal const val REC_END = 127
    private val MAGIC = "ENGS".toByteArray(Charsets.US_ASCII)

    const val MK_REC = "vault/mk.rec"
    const val INBOX_PUB = "vault/inbox.pub"
    const val INBOX_KEY = "vault/inbox.key"
    const val DB = "engram.db"
    /** In this order at the head of every snapshot; a restore needs all four. */
    val REQUIRED = listOf(MK_REC, INBOX_PUB, INBOX_KEY, DB)
    private val BLOB = Regex("blobs/[A-Za-z0-9]{1,64}")
    /** Left next to the database by a write that did not finish, or by a WAL not checkpointed: the database is not closed cleanly. */
    val DB_SIDE_FILES = listOf("engram.db-journal", "engram.db-wal")
    /**
     * Files of a change of the master key that has not finished (new words being made, D139): while one is there the vault is half
     * way between two keys, so no snapshot is taken (the next unlock finishes the change).
     */
    const val ROTATION_MARKER = "vault/rotate.ok"

    /** Every file of a change of key in `vault/` starts with this; while one is there no snapshot is taken. */
    const val ROTATION_PREFIX = "rotate."

    /**
     * The allowlist: the only paths (relative to the app's files directory) a snapshot holds. Never `vault/mk.ks` (the Keystore wrap),
     * `vault/words.sealed`, `vault/vault.ok`, the database's journal or WAL, `.tmp` files, the files of a key change, preferences,
     * models, or anything else. Not the inbox's envelopes either (D131): anyone with a snapshot holds `inbox.pub` and could make an
     * envelope, so a restore would have no way to tell a real one from a planted one. A capture made while locked is filed at the next
     * unlock and is in the backup made after it.
     */
    fun allowed(path: String): Boolean = path in REQUIRED || BLOB.matches(path)

    /** The place of [path] in the order of a snapshot: the four required files, then the attachment files. */
    internal fun rank(path: String): Int = REQUIRED.indexOf(path).takeIf { it >= 0 } ?: 10

    private val KEYS = listOf("engram-snapshot", "format", "schema", "created", "set", "key", "wrap")

    data class Header(val schema: Int, val createdAt: Long, val setId: String)

    /** True when [first] (at least 4 bytes) starts like a snapshot. */
    fun isSnapshot(first: ByteArray): Boolean = first.size >= 4 && first.copyOf(4).contentEquals(MAGIC)

    internal fun headerBytes(h: Header): ByteArray {
        require(BackupNames.isSetId(h.setId))
        val text = listOf("1", FORMAT.toString(), h.schema.toString(), h.createdAt.toString(), h.setId, "recovery-phrase", MK_REC)
            .zip(KEYS).joinToString("") { (v, k) -> "$k=$v\n" }.toByteArray(Charsets.UTF_8)
        return MAGIC + byteArrayOf(FORMAT.toByte(), (text.size shr 8).toByte(), text.size.toByte()) + text
    }

    internal fun readHeader(input: DataInputStream): Header {
        val magic = ByteArray(4)
        try { input.readFully(magic) } catch (e: EOFException) { throw ExportException(ExportException.Reason.NOT_AN_EXPORT, "too short") }
        if (!magic.contentEquals(MAGIC)) throw ExportException(ExportException.Reason.NOT_AN_EXPORT, "not a vault snapshot")
        val format = input.readUnsignedByte()
        if (format != FORMAT) throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "snapshot format $format")
        val len = input.readUnsignedShort()
        if (len > MAX_HEADER) throw ExportException(ExportException.Reason.TOO_LARGE, "header")
        val text = ByteArray(len).also { input.readFully(it) }.toString(Charsets.UTF_8)
        val lines = text.split('\n')
        if (lines.size != KEYS.size + 1 || lines.last().isNotEmpty()) throw damaged("header")
        val v = lines.dropLast(1).mapIndexed { i, l -> if (l.substringBefore('=') != KEYS[i] || '=' !in l) throw damaged("header"); l.substringAfter('=') }
        if (v[0] != "1" || v[1] != FORMAT.toString() || v[5] != "recovery-phrase" || v[6] != MK_REC) throw damaged("header")
        val schema = v[2].toIntOrNull()?.takeIf { it in 1..10_000 } ?: throw damaged("schema")
        val created = v[3].toLongOrNull() ?: throw damaged("created")
        if (!BackupNames.isSetId(v[4])) throw damaged("set")
        return Header(schema, created, v[4])
    }

    internal fun damaged(why: String) = ExportException(ExportException.Reason.DAMAGED, why)
}

/** Why a snapshot was not written. */
class SnapshotException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason {
        /** Engram was opened (unlocked, recovered, restored or deleted) while the copy ran: the copy is worthless and was dropped. */
        UNLOCKED,
        /** A journal or WAL file sits next to the database: it was not closed cleanly, so a copy of the file alone may not be whole. */
        NOT_CLOSED,
        /** A file the snapshot needs is not there (no vault, or a damaged one). */
        NOT_A_VAULT,
        /** A file changed size while it was copied. */
        CHANGED,
    }
}

data class SnapshotEntry(val path: String, val size: Long, val sha256: ByteArray)

/** What was written: each entry's path, size and SHA-256, the SHA-256 of the whole file, and its size in bytes. */
class SnapshotSummary(val header: SnapshotFormat.Header, val entries: List<SnapshotEntry>, val whole: ByteArray, val bytes: Long) {
    val files: Int get() = entries.count { it.path.startsWith("blobs/") }
}

/** A snapshot read back into a staging directory: the master key the words opened (the caller zeroes it) and what was staged. */
class RestoredSnapshot(val master: ByteArray, val header: SnapshotFormat.Header, val paths: List<String>)

/**
 * Writes and reads vault snapshots. [root] is the directory the vault's paths are relative to (the app's files directory). Writing
 * reads only files and uses no key; [stillLocked] is asked before the first read and after every read, and a false answer stops the
 * copy at once (the caller drops what was written).
 */
class VaultSnapshot(private val root: File) {

    /** The files a snapshot of [root] holds now, in snapshot order. */
    fun plan(): List<String> {
        for (side in SnapshotFormat.DB_SIDE_FILES) {
            val f = File(root, side)
            if (f.exists() && f.length() > 0L) throw SnapshotException(SnapshotException.Reason.NOT_CLOSED, "$side is there")
        }
        // a change of key under way (any of its files: being prepared, or prepared and not finished) is never copied; files a crash
        // left while preparing are cleared at the next unlock, and the copy waits until then
        if (File(root, "vault").list().orEmpty().any { it.startsWith(SnapshotFormat.ROTATION_PREFIX) }) {
            throw SnapshotException(SnapshotException.Reason.NOT_CLOSED, "a change of key is not finished")
        }
        for (p in SnapshotFormat.REQUIRED) if (!File(root, p).isFile) throw SnapshotException(SnapshotException.Reason.NOT_A_VAULT, "$p is missing")
        fun listed(dir: String) = File(root, dir).list().orEmpty().sorted().map { "$dir/$it" }.filter { SnapshotFormat.allowed(it) && File(root, it).isFile }
        return SnapshotFormat.REQUIRED + listed("blobs")
    }

    fun write(
        out: OutputStream,
        schema: Int,
        setId: String,
        createdAt: Long,
        stillLocked: () -> Boolean,
        progress: (Long, Long) -> Unit = { _, _ -> },
    ): SnapshotSummary {
        fun ensureLocked() { if (!stillLocked()) throw SnapshotException(SnapshotException.Reason.UNLOCKED, "Engram was opened") }
        ensureLocked()
        val paths = plan()
        val total = paths.sumOf { File(root, it).length() }
        val header = SnapshotFormat.Header(schema, createdAt, setId)
        val whole = MessageDigest.getInstance("SHA-256")
        val counted = HashingOutput(out, whole)
        val data = DataOutputStream(counted)
        data.write(SnapshotFormat.headerBytes(header))
        val entries = ArrayList<SnapshotEntry>(paths.size)
        val buf = ByteArray(1 shl 16)
        var done = 0L
        for (p in paths) {
            val input = try { FileInputStream(File(root, p)) } catch (e: FileNotFoundException) {
                throw SnapshotException(SnapshotException.Reason.NOT_A_VAULT, "$p is missing")
            }
            input.use {
                val size = input.channel.size()
                if (size > SnapshotFormat.MAX_ENTRY_BYTES) throw SnapshotException(SnapshotException.Reason.CHANGED, "$p is too large")
                val name = p.toByteArray(Charsets.UTF_8)
                data.writeByte(SnapshotFormat.REC_ENTRY); data.writeShort(name.size); data.write(name); data.writeLong(size)
                val md = MessageDigest.getInstance("SHA-256")
                var left = size
                while (left > 0) {
                    val k = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    ensureLocked() // after the read: an unlock that began before it is seen here, so nothing it changed is kept
                    if (k < 0) throw SnapshotException(SnapshotException.Reason.CHANGED, "$p got shorter")
                    md.update(buf, 0, k); data.write(buf, 0, k)
                    left -= k; done += k
                    progress(done, total)
                }
                if (input.read() >= 0) throw SnapshotException(SnapshotException.Reason.CHANGED, "$p got longer")
                ensureLocked()
                entries += SnapshotEntry(p, size, md.digest())
            }
        }
        data.writeByte(SnapshotFormat.REC_END)
        data.writeInt(entries.size)
        for (e in entries) data.write(e.sha256)
        data.flush()
        val w = whole.digest()
        out.write(w)
        out.flush()
        buf.fill(0)
        return SnapshotSummary(header, entries, w, counted.count + w.size)
    }

    companion object {
        /**
         * Reads a snapshot back from where it was written and checks it against what was written ([expected]): the same header, every
         * entry with the same path, size and SHA-256 as the source file had while it was copied, the trailer, the whole-file SHA-256, and
         * nothing after it. Needs no key; it proves the bytes in the folder are the bytes that were copied. Throws [ExportException]
         * ([ExportException.Reason.DAMAGED]) on any difference.
         */
        fun verify(input: InputStream, expected: SnapshotSummary, progress: (Long) -> Unit = {}) {
            val r = Reader(input, progress)
            if (r.header() != expected.header) throw SnapshotFormat.damaged("another header")
            var i = 0
            val sink = { _: ByteArray, _: Int, _: Int -> }
            while (true) {
                val e = r.next() ?: break
                val want = expected.entries.getOrNull(i++) ?: throw SnapshotFormat.damaged("an entry too many")
                if (e.first != want.path || e.second != want.size) throw SnapshotFormat.damaged("another entry")
                if (!r.body(e.second, sink).contentEquals(want.sha256)) throw SnapshotFormat.damaged("${want.path} differs")
            }
            if (i != expected.entries.size) throw SnapshotFormat.damaged("entries missing")
            if (r.hashes.zip(expected.entries).any { (a, b) -> !a.contentEquals(b.sha256) }) throw SnapshotFormat.damaged("the trailer differs")
            if (!r.whole.contentEquals(expected.whole)) throw SnapshotFormat.damaged("the whole differs")
        }

        /**
         * Reads a snapshot into [staging] (one file per entry, at its path), with nothing but the words' [entropy]. The first entry
         * must be `vault/mk.rec`, and the words must open it ([ExportException.Reason.WRONG_PHRASE] otherwise) before any other entry
         * is read. Every path must be on the allowlist, in order, once; the four required files must be there; every entry's SHA-256
         * and the whole file's must match the trailer, and nothing may follow it. Any failure deletes [staging] and throws
         * [ExportException]: DAMAGED, TOO_LARGE, UNSUPPORTED_VERSION (a schema newer than [maxSchema]), NOT_AN_EXPORT, UNREADABLE (the
         * file could not be read), NO_ROOM (the staging could not be written), CANCELLED.
         */
        fun restore(
            input: InputStream,
            entropy: ByteArray,
            staging: File,
            maxSchema: Int,
            progress: (Long) -> Unit = {},
            cancelled: () -> Boolean = { false },
        ): RestoredSnapshot {
            staging.deleteRecursively()
            var master: ByteArray? = null
            try {
                val r = Reader(UnreadableInput(input), progress)
                val header = r.header()
                if (header.schema > maxSchema) throw ExportException(ExportException.Reason.UNSUPPORTED_VERSION, "schema ${header.schema}")
                val seen = LinkedHashMap<String, ByteArray>()
                var last: String? = null
                while (true) {
                    if (cancelled()) throw ExportException(ExportException.Reason.CANCELLED, "cancelled")
                    val (path, size) = r.next() ?: break
                    if (!SnapshotFormat.allowed(path)) throw SnapshotFormat.damaged("not a vault file")
                    if (last == null && path != SnapshotFormat.MK_REC) throw SnapshotFormat.damaged("mk.rec is not first")
                    if (last != null) {
                        val a = SnapshotFormat.rank(last); val b = SnapshotFormat.rank(path)
                        if (b < a || (b == a && (a < 10 || path <= last))) throw SnapshotFormat.damaged("out of order")
                    }
                    last = path
                    if (path in SnapshotFormat.REQUIRED.take(3) && size > SnapshotFormat.MAX_KEY_FILE) throw ExportException(ExportException.Reason.TOO_LARGE, path)
                    val target = File(staging, path)
                    target.parentFile.mkdirs()
                    val sha = if (path == SnapshotFormat.MK_REC) {
                        val bytes = java.io.ByteArrayOutputStream()
                        val h = r.body(size) { b, o, n -> bytes.write(b, o, n) }
                        // the words must open the recovery wrap before anything else is read
                        master = try { VaultKeys.unwrapFromRecovery(bytes.toByteArray(), entropy) } catch (e: CryptoException) {
                            throw ExportException(ExportException.Reason.WRONG_PHRASE, "these words do not open this snapshot")
                        }
                        stage(target) { it.write(bytes.toByteArray()) }
                        h
                    } else {
                        var h: ByteArray? = null
                        stage(target) { out -> h = r.body(size) { b, o, n -> try { out.write(b, o, n) } catch (e: IOException) { throw NoRoom(e) } } }
                        h!!
                    }
                    seen[path] = sha
                }
                if (r.hashes.size != seen.size || r.hashes.zip(seen.values).any { (a, b) -> !a.contentEquals(b) }) throw SnapshotFormat.damaged("a part does not match its hash")
                for (p in SnapshotFormat.REQUIRED) if (p !in seen) throw SnapshotFormat.damaged("$p is missing")
                return RestoredSnapshot(master!!, header, seen.keys.toList())
            } catch (e: Throwable) {
                master?.fill(0)
                staging.deleteRecursively()
                throw when (e) {
                    is NoRoom -> ExportException(ExportException.Reason.NO_ROOM, "the restore could not be written", e)
                    is Unreadable -> ExportException(ExportException.Reason.UNREADABLE, "the snapshot could not be read", e)
                    is EOFException -> SnapshotFormat.damaged("cut short")
                    else -> e
                }
            }
        }

        private fun stage(target: File, body: (OutputStream) -> Unit) {
            val fos = try { FileOutputStream(target) } catch (e: IOException) { throw NoRoom(e) }
            fos.use { body(it); try { it.flush(); it.fd.sync() } catch (e: IOException) { throw NoRoom(e) } }
        }
    }

    private class NoRoom(cause: Throwable) : RuntimeException(cause)
    private class Unreadable(cause: Throwable) : RuntimeException(cause)

    /** Reading the source failed (not its end): told apart from damage. */
    private class UnreadableInput(input: InputStream) : FilterInputStream(input) {
        override fun read(): Int = try { super.read() } catch (e: IOException) { throw Unreadable(e) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try { super.read(b, off, len) } catch (e: IOException) { throw Unreadable(e) }
    }

    /** The reader both sides share: every byte up to the whole-file hash goes into [whole]. */
    private class Reader(input: InputStream, private val progress: (Long) -> Unit) {
        private val digest = MessageDigest.getInstance("SHA-256")
        private var hashing = true
        private var count = 0L
        private val raw = input
        private val data = DataInputStream(object : InputStream() {
            override fun read(): Int = raw.read().also { if (it >= 0) { if (hashing) digest.update(it.toByte()); count++; progress(count) } }
            override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len).also { if (it > 0) { if (hashing) digest.update(b, off, it); count += it; progress(count) } }
        })
        private var entries = 0
        var hashes: List<ByteArray> = emptyList()
            private set
        var whole: ByteArray = ByteArray(0)
            private set

        fun header(): SnapshotFormat.Header = SnapshotFormat.readHeader(data)

        /** The next entry's path and size, or null at the end (the trailer is then read and checked, and the end of the file). */
        fun next(): Pair<String, Long>? {
            when (data.readUnsignedByte()) {
                SnapshotFormat.REC_ENTRY -> {
                    if (++entries > SnapshotFormat.MAX_ENTRIES) throw ExportException(ExportException.Reason.TOO_LARGE, "entries")
                    val len = data.readUnsignedShort()
                    if (len == 0 || len > SnapshotFormat.MAX_PATH) throw SnapshotFormat.damaged("path")
                    val path = ByteArray(len).also { data.readFully(it) }.toString(Charsets.UTF_8)
                    val size = data.readLong()
                    if (size < 0) throw SnapshotFormat.damaged("size")
                    if (size > SnapshotFormat.MAX_ENTRY_BYTES) throw ExportException(ExportException.Reason.TOO_LARGE, "entry")
                    return path to size
                }
                SnapshotFormat.REC_END -> {
                    val n = data.readInt()
                    if (n != entries) throw SnapshotFormat.damaged("count")
                    hashes = List(n) { ByteArray(32).also { data.readFully(it) } }
                    val mine = digest.digest()
                    hashing = false
                    val theirs = ByteArray(32).also { data.readFully(it) }
                    if (!MessageDigest.isEqual(mine, theirs)) throw SnapshotFormat.damaged("the whole does not match its hash")
                    if (data.read() >= 0) throw SnapshotFormat.damaged("data after the end")
                    whole = mine
                    return null
                }
                else -> throw SnapshotFormat.damaged("unknown record")
            }
        }

        /** Reads [size] bytes of an entry into [sink] and returns their SHA-256. */
        fun body(size: Long, sink: (ByteArray, Int, Int) -> Unit): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(1 shl 16)
            var left = size
            while (left > 0) {
                val k = data.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                if (k < 0) throw EOFException()
                md.update(buf, 0, k); sink(buf, 0, k); left -= k
            }
            return md.digest()
        }
    }

    private class HashingOutput(out: OutputStream, private val md: MessageDigest) : FilterOutputStream(out) {
        var count = 0L
            private set
        override fun write(b: Int) { out.write(b); md.update(b.toByte()); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); md.update(b, off, len); count += len }
    }
}

/**
 * What a restore from a snapshot does once the database has opened, as a restore from an export does (D93): every capture source is
 * set off (every consent row, each app's notifications and each calendar with its identity, and every source in
 * [io.github.namanwtf.engram.core.export.Restorer.SOURCES_OFF]), no other app stays approved for Cosmos Link (every approval is
 * revoked; a confirmation that was waiting is dropped), and the restore is written to the activity log. The person switches on what
 * they want on the new phone. Returns the number of items in the memory.
 */
object SnapshotSettle {
    fun settle(store: io.github.namanwtf.engram.core.store.MemoryStore, header: SnapshotFormat.Header): Long = synchronized(store.lock) {
        val db = store.db
        db.transaction {
            val keys = db.query("SELECT source FROM capture_consents") { it.getString(0) }
            for (k in keys) store.consents.set(k, false, "set off by a restore")
            for (src in io.github.namanwtf.engram.core.export.Restorer.SOURCES_OFF) store.consents.set(src, false, "set off by a restore")
            db.execute("UPDATE link_consents SET revoked_at = ? WHERE revoked_at IS NULL", listOf(store.now()))
            db.execute("DELETE FROM pending_confirmations", emptyList())
            val items = db.count("SELECT COUNT(*) FROM items")
            store.audit.log("user", "restore", "all", "restored from a vault snapshot (made ${java.time.Instant.ofEpochMilli(header.createdAt)}); every capture source set off, every linked app unapproved", items.toInt())
            items
        }
    }
}

/** The two halves of the inbox key pair belong together (D131): a restore refuses an `inbox.pub` that is not the one `inbox.key` opens. */
object InboxKeyCheck {
    fun matches(inboxPublic: ByteArray, inboxPrivate: ByteArray): Boolean = runCatching {
        val probe = io.github.namanwtf.engram.core.crypto.Aead.randomBytes(32)
        val opened = io.github.namanwtf.engram.core.crypto.SealedBox.open(inboxPrivate, inboxPublic, io.github.namanwtf.engram.core.crypto.SealedBox.seal(inboxPublic, probe))
        java.security.MessageDigest.isEqual(opened, probe)
    }.getOrDefault(false)
}
