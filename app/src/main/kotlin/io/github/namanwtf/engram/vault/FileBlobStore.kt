package io.github.namanwtf.engram.vault

import io.github.namanwtf.engram.core.store.BlobStore
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Encrypted attachment files (the store gives it ciphertext) with random names. Written to a temp file, then renamed. */
class FileBlobStore(private val dir: File) : BlobStore {
    init { dir.mkdirs() }

    override fun write(name: String, input: InputStream) {
        require(name.matches(Regex("[A-Za-z0-9]+"))) { "bad blob name" }
        val tmp = File(dir, "$name.tmp")
        // a write that fails half-way (a damaged export being restored, a full disk) leaves no partial file behind
        try { tmp.outputStream().use { input.copyTo(it) } } catch (e: Throwable) { tmp.delete(); throw e }
        if (!tmp.renameTo(File(dir, name))) { tmp.delete(); error("could not store file") }
    }

    override fun writeWith(name: String, body: (OutputStream) -> Unit) {
        require(name.matches(Regex("[A-Za-z0-9]+"))) { "bad blob name" }
        val tmp = File(dir, "$name.tmp")
        try {
            tmp.outputStream().buffered(64 * 1024).use(body)
        } catch (e: Throwable) { tmp.delete(); throw e }
        if (!tmp.renameTo(File(dir, name))) { tmp.delete(); error("could not store file") }
    }

    override fun read(name: String): InputStream = File(dir, name).inputStream()

    override fun exists(name: String): Boolean = name.matches(Regex("[A-Za-z0-9]+")) && File(dir, name).isFile

    override fun delete(name: String) {
        val f = File(dir, name)
        // best effort overwrite before unlinking; the content is ciphertext whose key is deleted from the database
        if (f.isFile) runCatching { java.io.RandomAccessFile(f, "rw").use { r -> r.write(ByteArray(minOf(f.length(), 1L shl 20).toInt())) } }
        f.delete()
    }

    override fun names(): List<String> = dir.list()?.filter { !it.endsWith(".tmp") } ?: emptyList()
}
