package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.crypto.Aead
import io.github.namanwtf.engram.core.crypto.StreamAead
import io.github.namanwtf.engram.core.crypto.VaultKeys
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.BlobStore
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.SplittableRandom
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file far larger than any buffer the export uses goes out and comes back while, at every moment, the bytes taken in and the bytes
 * handed on differ by less than [MAX_LAG]. If either side held the whole file (or any large part of it) the lag would reach its size.
 */
class ExportMemoryTest {
    private val size = 24L * 1024 * 1024
    private val dir = Files.createTempDirectory("engram-export-test").toFile()

    @AfterTest fun cleanUp() { dir.deleteRecursively() }

    /** [size] pseudo-random bytes made as they are read, with their SHA-256. */
    private class Generated(private val size: Long, seed: Long) : InputStream() {
        private val rnd = SplittableRandom(seed)
        private var left = size
        val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
        override fun read(): Int = throw UnsupportedOperationException()
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left == 0L) return -1
            val n = minOf(len.toLong(), left).toInt()
            for (i in 0 until n) b[off + i] = rnd.nextInt(256).toByte()
            digest.update(b, off, n)
            left -= n
            return n
        }
    }

    private class Counter { var bytes = 0L }

    private class CountingIn(input: InputStream, private val c: Counter) : FilterInputStream(input) {
        override fun read(): Int = super.read().also { if (it >= 0) c.bytes++ }
        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) c.bytes += it }
    }

    private class LagOut(out: OutputStream, private val taken: Counter, private val given: Counter, private val lag: (Long) -> Unit) : FilterOutputStream(out) {
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); given.bytes += len; lag(taken.bytes - given.bytes) }
        override fun write(b: Int) { out.write(b); given.bytes++; lag(taken.bytes - given.bytes) }
    }

    /** Files in a directory, like the phone's blob store; [onWrite] watches every write. */
    private class DirBlobs(private val dir: File, private val onWrite: (Long) -> Unit = {}) : BlobStore {
        init { dir.mkdirs() }
        override fun write(name: String, input: InputStream) {
            FileOutputStream(File(dir, name)).use { out ->
                val buf = ByteArray(8192); var n = 0L
                while (true) { val k = input.read(buf); if (k < 0) break; out.write(buf, 0, k); n += k; onWrite(n) }
            }
        }
        override fun read(name: String): InputStream = FileInputStream(File(dir, name))
        override fun delete(name: String) { File(dir, name).delete() }
        override fun names(): List<String> = dir.list()?.toList() ?: emptyList()
    }

    @Test fun aLargeFileIsStreamedBothWaysInBoundedMemory() {
        val p = Phrase()
        // the source memory: one item whose file is made (and encrypted) on the fly as the export reads it
        val gen = Generated(size, 42)
        val taken = Counter()
        val keys = VaultKeys(VaultKeys.newMasterKey())
        val dek = Aead.randomBytes(32)
        val source = object : BlobStore {
            override fun write(name: String, input: InputStream) = error("not used")
            override fun read(name: String): InputStream = StreamAead.encryptingStream(dek, CountingIn(gen, taken))
            override fun delete(name: String) = Unit
            override fun names() = listOf("big")
        }
        val a = MemoryStore(JdbcSqlDb.migrated(), keys, source, now = { 1_000_000L })
        val item = (a.capture(NewCapture(CaptureSource.MANUAL, ItemKind.VOICE, "a long voice note", createdAt = 1L)) as CaptureResult.Stored).itemId
        val attId = Ids.new(1L)
        a.db.execute(
            "INSERT INTO attachments(id, item_id, kind, mime, size, blob_name, wrapped_key, created_at) VALUES(?,?,?,?,?,?,?,?)",
            listOf(attId, item, "audio", "audio/ogg", size, "big", Aead.seal(keys.files, dek, attId.toByteArray()), 1L),
        )

        // export: plaintext taken from the file versus body bytes written out
        val exportFile = File(dir, "memory.engram")
        val written = Counter()
        var maxOut = 0L
        FileOutputStream(exportFile).use { fos ->
            Exporter(a).export(p.recoveryKey, LagOut(fos, taken, written) { maxOut = maxOf(maxOut, it) })
        }
        assertEquals(size, taken.bytes)
        assertTrue(exportFile.length() > size)
        assertTrue(maxOut < MAX_LAG, "export held $maxOut bytes")

        // restore: export bytes read versus file bytes handed to the blob store
        val read = Counter()
        var maxIn = 0L
        val blobs = DirBlobs(File(dir, "blobs")) { }
        var handed = 0L
        val watching = object : BlobStore by blobs {
            override fun write(name: String, input: InputStream) {
                val start = handed
                DirBlobs(File(dir, "blobs")) { n -> handed = start + n; maxIn = maxOf(maxIn, read.bytes - handed) }.write(name, input)
            }
        }
        val b = MemoryStore(JdbcSqlDb.migrated(), VaultKeys(VaultKeys.newMasterKey()), watching, now = { 2_000_000L })
        CountingIn(FileInputStream(exportFile), read).use { Restorer(b).restore(it, p.words) }
        assertTrue(maxIn < MAX_LAG, "restore held $maxIn bytes")

        // and it is the same file
        val back = b.getItem(item)!!.attachments.single()
        assertEquals(size, back.size)
        val d = MessageDigest.getInstance("SHA-256")
        b.openAttachment(back.id)!!.copyTo(object : OutputStream() {
            override fun write(x: Int) = d.update(x.toByte())
            override fun write(buf: ByteArray, off: Int, len: Int) = d.update(buf, off, len)
        })
        assertContentEquals(gen.digest.digest(), d.digest())
    }

    private companion object { const val MAX_LAG = 1L shl 20 }
}
