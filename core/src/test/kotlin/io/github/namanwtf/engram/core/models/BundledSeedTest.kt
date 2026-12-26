package io.github.namanwtf.engram.core.models

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundledSeedTest {
    private val dir: File = Files.createTempDirectory("seed").toFile()

    @AfterTest fun cleanUp() { dir.deleteRecursively() }

    // ONNX files start with protobuf field 1 (0x08); the staged import checks that first byte for an "onnx" model.
    private fun onnxBytes(tag: Byte): ByteArray = byteArrayOf(0x08, 0x01, 0x12, tag)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun catalog(vararg specs: ModelSpec) = ModelCatalog(specs.toList())
    private fun inventory(c: ModelCatalog) = ModelInventory(dir, c)

    @Test fun seedsAPinnedBundledModel() {
        val bytes = onnxBytes(7)
        val c = catalog(spec(id = "ocr-det", sha = sha(bytes), size = bytes.size.toLong()))
        val inv = inventory(c)

        val done = BundledSeed.seed(inv, c, listOf("ocr-det")) { id -> if (id == "ocr-det") ByteArrayInputStream(bytes) else null }

        assertEquals(listOf("ocr-det"), done)
        assertIs<ModelStatus.Ready>(inv.status("ocr-det"))
        assertNotNull(inv.fileFor("ocr-det"))
    }

    @Test fun alreadyReadyIsSkippedAndNotReopened() {
        val bytes = onnxBytes(7)
        val c = catalog(spec(id = "ocr-det", sha = sha(bytes), size = bytes.size.toLong()))
        val inv = inventory(c)
        BundledSeed.seed(inv, c, listOf("ocr-det")) { ByteArrayInputStream(bytes) }

        var opened = 0
        val done = BundledSeed.seed(inv, c, listOf("ocr-det")) { opened++; ByteArrayInputStream(bytes) }

        assertEquals(emptyList(), done)
        assertEquals(0, opened) // the Ready check comes before the asset is opened
    }

    @Test fun anUnpinnedSpecIsNeverSeeded() {
        // no sha256 → not pinned → only a hand import (with the person confirming the hash) may install it
        val bytes = onnxBytes(7)
        val c = catalog(spec(id = "ocr-det", sha = null, size = null))
        val inv = inventory(c)

        val done = BundledSeed.seed(inv, c, listOf("ocr-det")) { ByteArrayInputStream(bytes) }

        assertEquals(emptyList(), done)
        assertIs<ModelStatus.NotInstalled>(inv.status("ocr-det"))
    }

    @Test fun aFileTheBuildDidNotCarryIsSkipped() {
        val bytes = onnxBytes(7)
        val c = catalog(spec(id = "ocr-det", sha = sha(bytes), size = bytes.size.toLong()))
        val inv = inventory(c)

        val done = BundledSeed.seed(inv, c, listOf("ocr-det")) { null } // asset absent

        assertEquals(emptyList(), done)
        assertIs<ModelStatus.NotInstalled>(inv.status("ocr-det"))
    }

    @Test fun wrongBytesAreRefusedNotTrusted() {
        val pinned = onnxBytes(7)
        val tampered = onnxBytes(9) // same length, different content → different hash
        val c = catalog(spec(id = "ocr-det", sha = sha(pinned), size = pinned.size.toLong()))
        val inv = inventory(c)

        val done = BundledSeed.seed(inv, c, listOf("ocr-det")) { ByteArrayInputStream(tampered) }

        assertEquals(emptyList(), done)
        assertIs<ModelStatus.NotInstalled>(inv.status("ocr-det"))
        assertNull(inv.fileFor("ocr-det"))
    }

    @Test fun seedsOnlyTheIdsItCarriesAndReportsThem() {
        val det = onnxBytes(1)
        val rec = onnxBytes(2)
        val c = catalog(
            spec(id = "ocr-det", sha = sha(det), size = det.size.toLong()),
            spec(id = "ocr-rec", sha = sha(rec), size = rec.size.toLong()),
            spec(id = "ocr-dict", sha = sha(onnxBytes(3)), size = 4), // asset not provided below
        )
        val inv = inventory(c)

        val open: (String) -> InputStream? = { id ->
            when (id) {
                "ocr-det" -> ByteArrayInputStream(det)
                "ocr-rec" -> ByteArrayInputStream(rec)
                else -> null // dictionary not carried by this build
            }
        }
        val done = BundledSeed.seed(inv, c, listOf("ocr-det", "ocr-rec", "ocr-dict", "ocr-unknown"), open)

        assertEquals(listOf("ocr-det", "ocr-rec"), done)
        assertNotNull(inv.fileFor("ocr-det"))
        assertNotNull(inv.fileFor("ocr-rec"))
        assertNull(inv.fileFor("ocr-dict"))
    }
}
