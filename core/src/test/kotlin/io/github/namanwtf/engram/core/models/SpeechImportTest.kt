package io.github.namanwtf.engram.core.models

import io.github.namanwtf.engram.core.voice.ModelFiles
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Speech files go through the same import as the OCR files, with the real table (decisions D79). Its pins are taken out: these
 * bytes are made up, and a real pin refuses them (ModelInventoryTest.everyBuiltInFileOncePinnedAcceptsOnlyItsOwnBytes).
 */
class SpeechImportTest {
    private val dir: File = Files.createTempDirectory("engram-speech-import").toFile()
    private val inv = ModelInventory(dir, ModelCatalog.builtIn().withoutPins())

    @AfterTest fun cleanup() { dir.deleteRecursively() }

    private fun bytesFor(id: String): ByteArray {
        val spec = inv.catalog[id]!!
        return if (spec.format == "onnx") ByteArray(4096) { i -> if (i == 0) 0x08 else ((i * 7 + id.length) and 0xff).toByte() }
        else """{"id":"$id","model":{"vocab":{}}}""".toByteArray()
    }

    /** The unpinned path: the person compared the hash and typed its first 8 characters. */
    private fun install(id: String): InstalledModel {
        val staged = assertIs<StageResult.Ready>(inv.stage(id, bytesFor(id).inputStream()), id).staged
        return assertIs<ActivateResult.Installed>(inv.activate(staged, staged.prefix), id).record
    }

    private fun state(model: String) = SpeechModels.state(SpeechModels.config(model)!!, inv::status, null)
    private val tinyIds = SpeechModels.REQUIRED_ROLES.map { SpeechModels.fileId(SpeechModels.TINY, it) }

    @Test fun importedFilesAreWhereSpeechLooks() {
        assertEquals(SpeechModelState.NotInstalled, state(SpeechModels.TINY))
        val records = tinyIds.map { install(it) }
        records.forEach { assertEquals(Trust.CONFIRMED.wire, it.trust); assertEquals(it.sha256.take(8), it.confirmedPrefix) }
        val ready = assertIs<SpeechModelState.Ready>(state(SpeechModels.TINY))
        // the speech code gets the inventory's own content-addressed files: no second copy, no directory per model
        for ((f, r) in listOf(ready.files.encoder, ready.files.decoder, ready.files.tokenizer).zip(records)) {
            assertEquals(dir, f.parentFile)
            assertEquals(r.storedName, f.name)
            assertTrue(ModelInventory.STORED_NAME.matches(f.name))
        }
        assertEquals(ready.files, SpeechModels.files(SpeechModels.tiny, ModelFiles(inv::fileFor)))
        assertEquals(SpeechModelState.NotInstalled, state(SpeechModels.BASE), "base is a model of its own")
        assertTrue(dir.listFiles()!!.none { it.isDirectory })
    }

    @Test fun anEncoderIsNotAcceptedAsATokenizerAndTheReverse() {
        val tok = SpeechModels.fileId(SpeechModels.TINY, "tokenizer")
        val enc = SpeechModels.fileId(SpeechModels.TINY, "encoder")
        assertEquals(StageResult.Reason.NOT_TEXT, assertIs<StageResult.Rejected>(inv.stage(tok, ByteArray(100) { 0xC3.toByte() }.inputStream())).reason)
        assertEquals(StageResult.Reason.NOT_ONNX, assertIs<StageResult.Rejected>(inv.stage(enc, "{}".toByteArray().inputStream())).reason)
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test fun removingASpeechFileNeverTouchesOcrAndTheReverse() {
        val ocr = listOf("ocr-det-ppocrv4", "ocr-rec-latin-ppocrv4", "ocr-dict-latin")
        ocr.forEach { install(it) }
        tinyIds.forEach { install(it) }
        val ocrFiles = ocr.map { assertNotNull(inv.fileFor(it)) }
        val ocrBytes = ocrFiles.map { it.readBytes() }

        assertTrue(inv.remove(SpeechModels.fileId(SpeechModels.TINY, "decoder")))
        assertIs<SpeechModelState.Partial>(state(SpeechModels.TINY))
        ocr.zip(ocrBytes).forEach { (id, b) -> assertTrue(inv.fileFor(id)!!.readBytes().contentEquals(b), id) }
        tinyIds.forEach { if (!it.endsWith("decoder")) inv.remove(it) }
        assertEquals(SpeechModelState.NotInstalled, state(SpeechModels.TINY))
        ocr.forEach { assertNotNull(inv.fileFor(it), it) }

        tinyIds.forEach { install(it) }
        ocr.forEach { assertTrue(inv.remove(it)) }
        assertIs<SpeechModelState.Ready>(state(SpeechModels.TINY), "removing the OCR files leaves speech ready")
        tinyIds.forEach { assertTrue(inv.verifiedFileFor(it) != null, it) }
        inv.cleanUp() // start-up clean-up keeps every recorded file of both kinds
        assertIs<SpeechModelState.Ready>(state(SpeechModels.TINY))
    }

    @Test fun deletingTheVaultsModelsTakesSpeechToo() {
        install("ocr-det-ppocrv4")
        tinyIds.forEach { install(it) }
        val files = dir.listFiles()!!.toList()
        assertTrue(files.size >= 5)
        inv.deleteAll()
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        files.forEach { assertTrue(!it.exists(), it.name) }
        assertEquals(SpeechModelState.NotInstalled, state(SpeechModels.TINY))
        assertNull(inv.fileFor("ocr-det-ppocrv4"))
        // and a fresh inventory over the same folder finds nothing either
        assertEquals(SpeechModelState.NotInstalled, SpeechModels.state(SpeechModels.tiny, ModelInventory(dir, ModelCatalog.builtIn().withoutPins())::status, null))
    }

    @Test fun aSpeechFileWhoseBytesChangedIsDamagedBeforeItIsOpened() {
        val records = tinyIds.map { install(it) }
        val enc = tinyIds.first()
        val f = File(dir, records.first().storedName)
        assertNotNull(inv.verifiedFileFor(enc))
        // same size, other bytes, other time: the size check cannot see it, the hash re-check before opening does
        val b = f.readBytes(); b[100] = (b[100] + 1).toByte(); f.writeBytes(b); f.setLastModified(f.lastModified() + 5_000)
        assertNotNull(inv.fileFor(enc), "the cheap check still passes")
        assertNull(inv.verifiedFileFor(enc))
        assertIs<ModelStatus.Damaged>(inv.status(enc))
        assertIs<SpeechModelState.Damaged>(state(SpeechModels.TINY))
        // imported again, it is sound again
        install(enc)
        assertNotNull(inv.verifiedFileFor(enc))
        assertIs<SpeechModelState.Ready>(state(SpeechModels.TINY))
    }
}
