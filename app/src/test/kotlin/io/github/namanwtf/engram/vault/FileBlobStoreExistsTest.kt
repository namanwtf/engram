package io.github.namanwtf.engram.vault

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D427: the retention's preview check asks whether one file is there; a name the store never writes is never there. */
class FileBlobStoreExistsTest {
    @Test fun oneFileIsThereOrNot() {
        val dir = Files.createTempDirectory("blobs").toFile()
        try {
            val store = FileBlobStore(dir)
            store.write("ABC123", byteArrayOf(1, 2).inputStream())
            assertTrue(store.exists("ABC123"))
            assertFalse(store.exists("ABC124"))
            // a half-written file is not one
            File(dir, "XYZ.tmp").writeBytes(byteArrayOf(1))
            assertFalse(store.exists("XYZ.tmp"))
            assertFalse(store.exists("XYZ"))
            // a name outside the store's alphabet never reaches the file system
            File(dir, "sub").mkdirs()
            assertFalse(store.exists("../${dir.name}/ABC123"))
            assertFalse(store.exists("sub"), "a directory is not a file")
            assertFalse(store.exists(""))
            store.delete("ABC123")
            assertFalse(store.exists("ABC123"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
