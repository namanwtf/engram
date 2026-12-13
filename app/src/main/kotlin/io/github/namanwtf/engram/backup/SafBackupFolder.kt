package io.github.namanwtf.engram.backup

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import io.github.namanwtf.engram.core.backup.BackupFolder
import io.github.namanwtf.engram.core.export.ExportFormat
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * The folder the person picked with the system's folder picker (`ACTION_OPEN_DOCUMENT_TREE`), through the Storage Access Framework
 * (D131): no storage permission, only the persistable grant for that one folder. It may live on the phone, an SD card, a USB drive, or
 * in a provider of the person's own sync or cloud app; Engram only talks to the folder's app on the phone, never to a network.
 * Files are found by their display name among the folder's direct children. Errors of the provider come back as [IOException], a
 * withdrawn grant as [SecurityException].
 */
class SafBackupFolder(context: Context, private val tree: Uri) : BackupFolder {
    private val resolver = context.contentResolver
    private val treeDocId = DocumentsContract.getTreeDocumentId(tree)
    private val dirUri = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId)

    private class Doc(val id: String, val name: String, val size: Long, val mime: String?, val flags: Int)

    private fun children(): List<Doc> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE, Document.COLUMN_FLAGS)
        val c = try { resolver.query(uri, cols, null, null, null) } catch (e: IllegalArgumentException) { throw IOException("the folder is gone", e) }
            ?: throw IOException("the folder cannot be read")
        return c.use {
            buildList {
                while (it.moveToNext()) {
                    val id = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    add(Doc(id, name, if (it.isNull(2)) 0L else it.getLong(2), it.getString(3), if (it.isNull(4)) 0 else it.getInt(4)))
                }
            }
        }
    }

    private fun find(name: String): Doc? = children().firstOrNull { it.name == name && it.mime != Document.MIME_TYPE_DIR }

    private fun uriOf(name: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, (find(name) ?: throw FileNotFoundException(name)).id)

    override fun list(): List<BackupFolder.Entry> = children().filter { it.mime != Document.MIME_TYPE_DIR }.map { BackupFolder.Entry(it.name, it.size) }

    override fun create(name: String): String {
        val uri = try { DocumentsContract.createDocument(resolver, dirUri, ExportFormat.MIME, name) } catch (e: IllegalArgumentException) { throw IOException(e) }
            ?: throw IOException("the folder's app did not make the file")
        return displayName(uri) ?: name
    }

    override fun openWrite(name: String): OutputStream {
        val uri = uriOf(name)
        // "wt" truncates; a provider that does not know it gets "w" (the file was just made empty, so nothing old is left either way)
        return runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: resolver.openOutputStream(uri, "w") ?: throw IOException("no stream")
    }

    override fun openRead(name: String): InputStream = resolver.openInputStream(uriOf(name)) ?: throw IOException("no stream")

    override fun rename(from: String, to: String): String? {
        val doc = find(from) ?: throw FileNotFoundException(from)
        if (doc.flags and Document.FLAG_SUPPORTS_RENAME == 0) return null
        val renamed = try {
            DocumentsContract.renameDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, doc.id), to)
        } catch (e: UnsupportedOperationException) {
            return null
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            throw IOException("rename failed", e)
        } ?: throw IOException("rename failed")
        return displayName(renamed) ?: to
    }

    override fun delete(name: String): Boolean {
        val doc = find(name) ?: return true
        return try { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, doc.id)) } catch (e: Exception) { false }
    }

    /** The folder's name as its app shows it. */
    fun name(): String? = displayName(dirUri)

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()

    companion object {
        const val GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** True while Engram still holds a persistable read and write grant for [tree]. */
        fun granted(context: Context, tree: Uri): Boolean =
            context.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission }
    }
}
