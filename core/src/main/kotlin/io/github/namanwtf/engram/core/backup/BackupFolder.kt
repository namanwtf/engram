package io.github.namanwtf.engram.core.backup

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The folder the person picked for automatic backups, addressed by file name (D131). In the app it is a Storage Access Framework tree
 * (the phone, an SD card, a USB drive, or a folder the person's own sync app copies elsewhere); in tests, a plain directory. Only the
 * files directly in it are seen. Every method may throw [IOException] (the folder went away, its app failed, no room).
 */
interface BackupFolder {
    data class Entry(val name: String, val size: Long)

    /** The files directly in the folder. */
    fun list(): List<Entry>

    /** Makes a new, empty file named [name] and returns the name it got (a folder app may change it). */
    fun create(name: String): String

    /** Opens [name] for writing from its start (whatever it held is replaced). */
    fun openWrite(name: String): OutputStream

    fun openRead(name: String): InputStream

    /**
     * Renames [from] to [to] and returns the name it got, or null when this folder cannot rename at all (the caller then copies).
     * Throws [IOException] when a rename that the folder supports failed.
     */
    fun rename(from: String, to: String): String?

    /** Deletes [name]. True when it is gone afterwards (also when it was not there). */
    fun delete(name: String): Boolean
}

/**
 * A [BackupFolder] over a directory of this machine (tests, and the plain-file contract the app's folder follows). [canRename] false
 * behaves like a folder app that cannot rename. Writes are forced to disk when the stream is closed.
 */
class DirBackupFolder(private val dir: File, private val canRename: Boolean = true) : BackupFolder {
    init { dir.mkdirs() }

    override fun list(): List<BackupFolder.Entry> =
        (dir.listFiles() ?: throw IOException("the folder cannot be read")).filter { it.isFile }.map { BackupFolder.Entry(it.name, it.length()) }

    override fun create(name: String): String {
        val f = file(name)
        if (!f.createNewFile()) throw IOException("$name exists")
        return name
    }

    override fun openWrite(name: String): OutputStream {
        val fos = FileOutputStream(file(name))
        return object : FilterOutputStream(fos) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() { try { flush(); fos.fd.sync() } finally { fos.close() } }
        }
    }

    override fun openRead(name: String): InputStream = FileInputStream(file(name))

    override fun rename(from: String, to: String): String? {
        if (!canRename) return null
        val target = file(to)
        if (target.exists() || !file(from).renameTo(target)) throw IOException("could not rename $from")
        return to
    }

    override fun delete(name: String): Boolean { val f = file(name); return !f.exists() || f.delete() }

    private fun file(name: String): File {
        require(name.isNotEmpty() && '/' !in name && '\\' !in name && name != "." && name != "..") { "not a file name" }
        return File(dir, name)
    }
}
