package io.github.namanwtf.engram.core.models

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCatalogTest {
    @Test fun builtInTableIsSoundAndHonest() {
        val c = ModelCatalog.builtIn()
        assertTrue(c.models.isNotEmpty())
        assertEquals(emptyList(), c.problems())
        for (m in c.models) {
            assertTrue(m.licence in OsiLicences.ALLOWED, m.id)
            // nothing is pinned until the owner has the real files: a made-up hash would be worse than none
            if (m.sha256 == null) { assertNull(m.sizeBytes, m.id); assertFalse(m.pinned, m.id) } else assertTrue(m.pinned, m.id)
            // every file has a direct link at a fixed revision for the Models workflow and the person's browser
            assertTrue(m.downloadUrl.startsWith("https://") && m.downloadUrl.endsWith("/" + m.fileName), m.id)
        }
        val ocr = c.forFeature("ocr")
        assertTrue(ocr.any { it.role == "detector" })
        assertTrue(ocr.any { it.role == "recognizer" && it.script == "latin" })
        assertTrue(ocr.any { it.role == "recognizer" && it.script == "devanagari" })
        assertTrue(ocr.filter { it.format == "onnx" }.isNotEmpty())
    }

    @Test fun problemsAreFound() {
        val ok = spec()
        val bad = listOf(
            ok.copy(id = "Bad Id"), ok.copy(licence = "CC-BY-NC-4.0"), ok.copy(sha256 = "ABC"), ok.copy(sha256 = "a".repeat(64)),
            ok.copy(sourceUrl = "http://example.org"), ok.copy(fileName = "../x.onnx"), ok.copy(format = "pickle"), ok.copy(maxBytes = 0),
            // a download link must name a commit, on one of the two hosts, and end with the file's name
            ok.copy(downloadUrl = "https://huggingface.co/o/r/resolve/main/x.onnx"),
            ok.copy(downloadUrl = "https://huggingface.co/o/r/blob/${"0".repeat(40)}/x.onnx"),
            ok.copy(downloadUrl = "http://huggingface.co/o/r/resolve/${"0".repeat(40)}/x.onnx"),
            ok.copy(downloadUrl = "https://example.org/o/r/resolve/${"0".repeat(40)}/x.onnx"),
            ok.copy(downloadUrl = "https://raw.githubusercontent.com/o/r/v1.0/x.onnx"),
            ok.copy(downloadUrl = "https://huggingface.co/o/r/resolve/${"0".repeat(40)}/y.onnx"),
            ok.copy(downloadUrl = ""),
        )
        for (b in bad) assertTrue(ModelCatalog(listOf(b)).problems().isNotEmpty(), b.toString())
        assertTrue(ModelCatalog(listOf(ok, ok)).problems().any { "duplicate" in it })
        assertEquals(emptyList(), ModelCatalog(listOf(ok)).problems())
        assertEquals(emptyList(), ModelCatalog(listOf(ok.copy(downloadUrl = "https://raw.githubusercontent.com/o/r/${"a".repeat(40)}/d/x.onnx"))).problems())
    }

    @Test fun deviceFit() {
        val m = spec().copy(minRamMb = 1536, minSdk = 26)
        assertTrue(DeviceFit(2048, 26).fits(m))
        assertFalse(DeviceFit(1024, 34).fits(m))
        assertFalse(DeviceFit(4096, 25).fits(m))
    }
}

internal fun spec(id: String = "test-det", sha: String? = null, size: Long? = null, max: Long = 1_000_000, format: String = "onnx") = ModelSpec(
    id = id, feature = "ocr", role = "detector", purpose = "test", format = format, fileName = "x.$format", licence = "Apache-2.0",
    sourceUrl = "https://example.org/x", downloadUrl = "https://huggingface.co/o/r/resolve/${"0".repeat(40)}/x.$format", publisherPage = "https://example.org/", sizeBytes = size, maxBytes = max, sha256 = sha, minRamMb = 1024,
)

/** The table with its pins taken out, for tests that import made-up bytes under the real ids (a real pin would refuse them). */
internal fun ModelCatalog.withoutPins() = ModelCatalog(models.map { it.copy(sha256 = null, sizeBytes = null) })

class ModelInventoryTest {
    private val dir: File = Files.createTempDirectory("engram-models").toFile()
    private var clock = 1_000L

    @AfterTest fun cleanup() { dir.deleteRecursively() }

    private fun onnxBytes(n: Int, seed: Int = 1): ByteArray = ByteArray(n) { i -> if (i == 0) 0x08 else ((i * 31 + seed) and 0xff).toByte() }
    private fun sha(b: ByteArray) = ModelInventory.hex(MessageDigest.getInstance("SHA-256").digest(b))
    private fun inv(vararg specs: ModelSpec) = ModelInventory(dir, ModelCatalog(specs.toList())) { clock }
    private fun files() = dir.listFiles()!!.map { it.name }.sorted()
    /** Every file but the record: staged and switched-on model files. */
    private fun models() = files() - "installed.json"

    @Test fun aPinnedFileIsSwitchedOnWithoutAsking() {
        val bytes = onnxBytes(200_000)
        val i = inv(spec(sha = sha(bytes), size = bytes.size.toLong()))
        val staged = assertIs<StageResult.Ready>(i.stage("test-det", bytes.inputStream())).staged
        assertTrue(staged.pinned)
        val rec = assertIs<ActivateResult.Installed>(i.activate(staged)).record
        assertEquals(Trust.PINNED.wire, rec.trust)
        val f = assertNotNull(i.fileFor("test-det"))
        assertTrue(f.readBytes().contentEquals(bytes))
        assertEquals(listOf("installed.json", rec.storedName), files())
        assertTrue(rec.storedName.startsWith("test-det-") && rec.storedName.endsWith(".onnx"))
    }

    @Test fun aPinnedFileWithAnotherHashIsRefusedAndLeavesNothing() {
        val bytes = onnxBytes(5000)
        val i = inv(spec(sha = sha(onnxBytes(5000, seed = 2)), size = 5000))
        val r = assertIs<StageResult.Rejected>(i.stage("test-det", bytes.inputStream()))
        assertEquals(StageResult.Reason.HASH_MISMATCH, r.reason)
        assertEquals(sha(bytes), r.detail)
        assertTrue(files().isEmpty())
        assertNull(i.fileFor("test-det"))
    }

    /**
     * The guarantee the pins exist for, on every entry of the real table: once a file has a pin, other bytes of the same size are
     * refused and leave nothing behind, and only the pinned bytes are switched on, without asking. An entry with no hash is not
     * pinned: its file is never switched on without the typed confirmation.
     */
    @Test fun everyBuiltInFileOncePinnedAcceptsOnlyItsOwnBytes() {
        for (real in ModelCatalog.builtIn().models) {
            val good = bytesFor(real, seed = 1); val other = bytesFor(real, seed = 2)
            val pinned = real.copy(sha256 = sha(good), sizeBytes = good.size.toLong())
            val r = assertIs<StageResult.Rejected>(inv(pinned).stage(real.id, other), real.id)
            assertEquals(StageResult.Reason.HASH_MISMATCH, r.reason, real.id)
            assertEquals(emptyList(), models(), real.id)
            assertNull(inv(pinned).fileFor(real.id), real.id)
            val ok = assertIs<StageResult.Ready>(inv(pinned).stage(real.id, good), real.id).staged
            assertTrue(ok.pinned, real.id)
            assertEquals(Trust.PINNED.wire, assertIs<ActivateResult.Installed>(inv(pinned).activate(ok), real.id).record.trust)
            assertTrue(inv(pinned).remove(real.id))

            val unpinned = real.copy(sha256 = null, sizeBytes = null)
            val staged = assertIs<StageResult.Ready>(inv(unpinned).stage(real.id, good), real.id).staged
            assertFalse(staged.pinned, real.id)
            assertEquals(ActivateResult.WrongConfirmation, inv(unpinned).activate(staged, null), real.id)
            assertNull(inv(unpinned).fileFor(real.id), real.id)
            inv(unpinned).discard(staged)
            assertEquals(emptyList(), models(), real.id)
        }
    }

    /** Made-up bytes that pass the format check of [s]: a protobuf-like start for ONNX, UTF-8 for text. */
    private fun bytesFor(s: ModelSpec, seed: Int): ByteArray =
        if (s.format == "onnx") onnxBytes(4096, seed) else "line $seed\nह\n".padEnd(64, 'x').toByteArray()

    @Test fun aPinnedSizeMustMatchExactly() {
        val bytes = onnxBytes(5000)
        assertEquals(StageResult.Reason.SIZE_MISMATCH, assertIs<StageResult.Rejected>(inv(spec(sha = sha(bytes), size = 4999)).stage("test-det", bytes.inputStream())).reason)
        assertEquals(StageResult.Reason.SIZE_MISMATCH, assertIs<StageResult.Rejected>(inv(spec(sha = sha(bytes), size = 5001)).stage("test-det", bytes.inputStream())).reason)
        assertTrue(files().isEmpty())
    }

    @Test fun anUnpinnedFileNeedsTheFirstEightCharactersOfItsHash() {
        val bytes = onnxBytes(10_000)
        val i = inv(spec())
        val staged = assertIs<StageResult.Ready>(i.stage("test-det", bytes.inputStream())).staged
        assertFalse(staged.pinned)
        assertEquals(sha(bytes), staged.sha256)
        assertEquals(sha(bytes).take(8), staged.prefix)
        assertEquals(ActivateResult.WrongConfirmation, i.activate(staged, null))
        assertEquals(ActivateResult.WrongConfirmation, i.activate(staged, "00000000"))
        assertEquals(ActivateResult.WrongConfirmation, i.activate(staged, sha(bytes).take(7)))
        assertNull(i.fileFor("test-det"), "nothing is switched on before the confirmation")
        // spaces and capitals are forgiven
        val rec = assertIs<ActivateResult.Installed>(i.activate(staged, " " + sha(bytes).take(8).uppercase())).record
        assertEquals(Trust.CONFIRMED.wire, rec.trust)
        assertEquals(sha(bytes).take(8), rec.confirmedPrefix)
        assertEquals(clock, rec.installedAt)
        assertNotNull(i.fileFor("test-det"))
        // the decision is kept across restarts
        assertEquals(rec, inv(spec()).installed().single())
    }

    @Test fun oversizedUnpinnedImportStopsAtTheLimitWithoutReadingItAll() {
        var served = 0L
        val endless = object : InputStream() {
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int { b.fill(0x08, off, off + len); served += len; return len }
        }
        val r = assertIs<StageResult.Rejected>(inv(spec(max = 300_000)).stage("test-det", endless))
        assertEquals(StageResult.Reason.TOO_LARGE, r.reason)
        assertTrue(served < 300_000 + 128 * 1024, "read $served bytes")
        assertTrue(files().isEmpty())
    }

    @Test fun formatChecks() {
        assertEquals(StageResult.Reason.NOT_ONNX, assertIs<StageResult.Rejected>(inv(spec()).stage("test-det", "PK zip".toByteArray().inputStream())).reason)
        assertEquals(StageResult.Reason.EMPTY, assertIs<StageResult.Rejected>(inv(spec()).stage("test-det", ByteArray(0).inputStream())).reason)
        val dict = spec(id = "test-dict", format = "text")
        assertIs<StageResult.Ready>(inv(dict).stage("test-dict", "a\nb\nह\n".toByteArray().inputStream()))
        assertEquals(StageResult.Reason.NOT_TEXT, assertIs<StageResult.Rejected>(inv(dict).stage("test-dict", byteArrayOf(0xC3.toByte(), 0x28))).reason)
        assertEquals(StageResult.Reason.UNKNOWN_MODEL, assertIs<StageResult.Rejected>(inv(spec()).stage("nope", ByteArray(1).inputStream())).reason)
    }

    private fun ModelInventory.stage(id: String, b: ByteArray) = stage(id, b.inputStream())

    @Test fun aFileAcceptedBeforeAPinExistedIsNotUsedWhenThePinSaysOtherwise() {
        val bytes = onnxBytes(4000)
        val first = inv(spec())
        first.activate(assertIs<StageResult.Ready>(first.stage("test-det", bytes)).staged, sha(bytes).take(8))
        // an app update pins a different file
        val later = inv(spec(sha = sha(onnxBytes(4000, seed = 9)), size = 4000))
        assertIs<ModelStatus.PinChanged>(later.status("test-det"))
        assertNull(later.fileFor("test-det"))
        // and the same file once pinned is fine
        assertIs<ModelStatus.Ready>(inv(spec(sha = sha(bytes), size = 4000)).status("test-det"))
    }

    @Test fun aDamagedFileIsNotUsed() {
        val bytes = onnxBytes(4000)
        val i = inv(spec())
        val rec = assertIs<ActivateResult.Installed>(i.activate(assertIs<StageResult.Ready>(i.stage("test-det", bytes)).staged, sha(bytes).take(8))).record
        File(dir, rec.storedName).appendBytes(byteArrayOf(1))
        assertIs<ModelStatus.Damaged>(i.status("test-det"))
        assertNull(i.fileFor("test-det"))
    }

    @Test fun reimportReplacesTheOldFile() {
        val a = onnxBytes(3000, 1); val b = onnxBytes(3500, 2)
        val i = inv(spec())
        i.activate(assertIs<StageResult.Ready>(i.stage("test-det", a)).staged, sha(a).take(8))
        i.activate(assertIs<StageResult.Ready>(i.stage("test-det", b)).staged, sha(b).take(8))
        assertTrue(i.fileFor("test-det")!!.readBytes().contentEquals(b))
        assertEquals(2, files().size) // the record and the one file
    }

    @Test fun removeDeleteAllAndCleanUp() {
        val bytes = onnxBytes(3000)
        val i = inv(spec(), spec(id = "test-rec"))
        i.activate(assertIs<StageResult.Ready>(i.stage("test-det", bytes)).staged, sha(bytes).take(8))
        i.activate(assertIs<StageResult.Ready>(i.stage("test-rec", bytes)).staged, sha(bytes).take(8))
        assertTrue(i.remove("test-det"))
        assertNull(i.fileFor("test-det")); assertNotNull(i.fileFor("test-rec"))
        assertFalse(i.remove("test-det"))
        // leftovers of an import cut off by a crash: a staging file and a file no record names
        File(dir, ".staging-x.part").writeBytes(bytes)
        File(dir, "test-det-0000000000000000.onnx").writeBytes(bytes)
        // a directory in the folder (the speech folders that builds before D79 looked in) is left alone, even when empty
        val speech = File(dir, "speech-whisper-tiny").apply { mkdirs() }
        File(speech, "tokenizer.json").writeText("{}")
        val empty = File(dir, "speech-whisper-base").apply { mkdirs() }
        i.cleanUp()
        assertEquals("{}", File(speech, "tokenizer.json").readText())
        assertTrue(empty.isDirectory)
        speech.deleteRecursively(); empty.delete()
        assertEquals(2, files().size)
        assertNotNull(i.fileFor("test-rec"))
        i.deleteAll()
        assertTrue(files().isEmpty())
        assertNull(i.fileFor("test-rec"))
    }

    @Test fun discardThrowsTheStagedFileAway() {
        val i = inv(spec())
        val staged = assertIs<StageResult.Ready>(i.stage("test-det", onnxBytes(100))).staged
        assertEquals(1, files().size)
        i.discard(staged)
        assertTrue(files().isEmpty())
    }
    @Test fun aRecordThatNamesAFileOutsideTheFolderIsDamagedAndNothingOutsideIsDeleted() {
        val outside = File(dir.parentFile, "engram-outside-" + System.nanoTime()).apply { writeText("keep me") }
        try {
            val bytes = onnxBytes(4000)
            val i = inv(spec(sha = null, size = null))
            val staged = assertIs<StageResult.Ready>(i.stage("test-det", bytes.inputStream())).staged
            assertIs<ActivateResult.Installed>(i.activate(staged, staged.prefix))
            val record = File(dir, "installed.json")
            val good = record.readText()
            for (bad in listOf(outside.absolutePath, "test-det-${sha(bytes).take(16)}.text", "test-det-0000000000000000.onnx", "x/test-det-${sha(bytes).take(16)}.onnx", "../" + outside.name)) {
                val stored = Regex("\"storedName\":\"[^\"]*\"").find(good)!!.value
                record.writeText(good.replace(stored, "\"storedName\":\"" + bad.replace("\\", "\\\\") + "\""))
                assertIs<ModelStatus.Damaged>(i.status("test-det"), bad)
                assertNull(i.fileFor("test-det"), bad)
            }
            assertTrue(i.remove("test-det")) // the record now points at ../<outside>
            i.cleanUp()
            assertEquals("keep me", outside.readText(), "remove() never deletes outside the models folder")
        } finally { outside.delete() }
    }
}
