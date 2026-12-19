package io.github.namanwtf.engram

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.RealModelFiles.log
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.models.ModelWork
import io.github.namanwtf.engram.core.ocr.OcrOutcome
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrEngine
import io.github.namanwtf.engram.ocr.OcrRunner
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OCR with the real model files on the three made-up screenshots (English, Hinglish in Latin script, Hindi in Devanagari): the files
 * go through Engram's import, the engine reads each picture, and a captured screenshot is read and found by search. Run only by the
 * Models workflow ([RealModels]); it logs what was read, the time and the memory under the tag [RealModelFiles.TAG], which is where
 * the sizes and RAM figures of docs/models.md come from. A reading passes when it finds at least [ENOUGH] of the fixture's words.
 */
@RealModels
@RunWith(AndroidJUnit4::class)
class OcrInstrumentedTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val ids = listOf(
        ModelPacks.OCR_DETECTOR,
        ModelPacks.recognizerId(OcrScript.LATIN), ModelPacks.dictionaryId(OcrScript.LATIN),
        ModelPacks.recognizerId(OcrScript.DEVANAGARI), ModelPacks.dictionaryId(OcrScript.DEVANAGARI),
    )

    @Before fun setUp() {
        RealModelFiles.assumeSupplied(ids)
        app.vault.destroy(); app.vault.create()
        log("before import: ${RealModelFiles.memory()}")
        ids.forEach { RealModelFiles.install(app.models, it) }
    }

    @After fun tearDown() { app.vault.destroy() }

    private fun screens(): List<JSONObject> = RealModelFiles.fixtures.getJSONArray("screens").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun JSONObject.words(): List<String> = getJSONArray("words").let { a -> (0 until a.length()).map { a.getString(it) } }

    private fun script(wire: String) = OcrScript.entries.first { it.wire == wire }

    /** Opens the engine for [scripts] under the shared model lock, as the app does, and gives it to [block]. */
    private fun <T> withEngine(scripts: List<OcrScript>, block: (OcrEngine) -> T): T {
        val lease = checkNotNull(app.models.work.acquire(ModelWork.OCR, onDemand = true) { false })
        return lease.use {
            val t0 = System.nanoTime()
            val load = OcrEngine.load(app.models, scripts)
            val engine = (load as? OcrEngine.Load.Ok)?.engine ?: throw AssertionError("the real models did not load for $scripts: $load")
            log("loaded $scripts in ${(System.nanoTime() - t0) / 1_000_000} ms: ${RealModelFiles.memory()}")
            for (s in scripts) {
                val stored = app.models.fileFor(ModelPacks.recognizerId(s))!!.name
                // tells whether the recogniser carries its own character list, or needs the imported dictionary
                log("recognizer $s probe ${app.models.probes.get(stored)}")
            }
            engine.use(block)
        }
    }

    /** Reads [screen] with [engine], logs the result and checks that enough of its words were found. */
    private fun readAndCheck(engine: OcrEngine, screen: JSONObject, label: String) {
        val name = screen.getString("name")
        val t0 = System.nanoTime()
        val result = checkNotNull(engine.read(RealModelFiles.fixture(name)) { false }) { "$name did not decode" }
        val ms = (System.nanoTime() - t0) / 1_000_000
        val found = RealModelFiles.words(result.text)
        val wanted = screen.words()
        val hits = wanted.filter { it in found }
        log("$label $name in $ms ms: ${hits.size}/${wanted.size} words, missing ${wanted - hits.toSet()}; ${RealModelFiles.memory()}")
        log("$label $name text: ${result.text.replace('\n', '|')}")
        assertTrue("$label $name: found ${hits.size} of ${wanted.size} words (${wanted - hits.toSet()} missing) in \"${result.text}\"",
            hits.size >= Math.ceil(wanted.size * ENOUGH).toInt())
    }

    @Test fun eachRecognizerReadsTheScreenshotsOfItsScript() {
        for (s in screens()) {
            val script = script(s.getString("script"))
            withEngine(listOf(script)) { readAndCheck(it, s, "only $script") }
            assertTrue("$script is ready once its files are imported and open", app.models.ocr(listOf(script)) is ModelPacks.OcrAvailability.Ready)
        }
    }

    /** The app reads with both recognisers when Hindi is on, keeping the more confident reading of each line (docs/models.md). */
    @Test fun bothRecognizersTogetherKeepTheRightReadingOfEachLine() {
        withEngine(listOf(OcrScript.LATIN, OcrScript.DEVANAGARI)) { engine -> screens().forEach { readAndCheck(engine, it, "both") } }
    }

    /** The whole path: a screenshot is captured, "Read text now" reads it into the encrypted store, and search finds it. */
    @Test fun aCapturedScreenshotIsReadAndFoundBySearch() {
        val store = app.vault.session!!.store
        store.consents.set(CaptureSource.SCREENSHOT.wire, true)
        val png = RealModelFiles.fixture("ocr-english.png")
        val id = (store.capture(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = System.currentTimeMillis(), actor = "test",
            attachments = listOf(NewAttachment("image", "image/png", png)))) as CaptureResult.Stored).itemId
        val outcome = OcrRunner.readItem(app, id)
        log("readItem: $outcome")
        assertTrue("$outcome", outcome is OcrOutcome.Read)
        assertTrue("search finds the screenshot by a word only its picture holds", store.search.search("mumbai").any { it.item.id == id })
        assertTrue(store.search.search("qx7rta").any { it.item.id == id })
    }

    companion object {
        /** The share of a fixture's words a reading must find: clean rendered text, so most must be read exactly. */
        const val ENOUGH = 0.8
    }
}
