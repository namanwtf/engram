package io.github.namanwtf.engram

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.core.models.ActivateResult
import io.github.namanwtf.engram.core.models.InstalledModel
import io.github.namanwtf.engram.core.models.StageResult
import io.github.namanwtf.engram.models.ModelPacks
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import java.io.File
import java.io.InputStream

/**
 * Marks a test that runs the real model files. The default instrumentation arguments of the app (`notAnnotation`, app/build.gradle.kts)
 * leave these tests out of every ordinary run, `connectedDebugAndroidTest` in e2e.yml included, so they are never counted there as run
 * or as skipped. Only `.github/workflows/models.yml` runs them, with `-e annotation` naming this class and `-e engramModels <folder>`
 * naming the files it downloaded (decisions D383).
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class RealModels

/**
 * The model files the Models workflow pushed to the emulator, one per pin-table id, in the folder named by the instrumentation
 * argument [ARGUMENT]. The app cannot read that folder (it belongs to the shell), so each file is streamed through `cat` run by the
 * instrumentation's shell and imported by Engram's own import, exactly as a file the person picks: a pinned entry must match its pin,
 * an unpinned one is confirmed with the first 8 characters of its hash.
 */
object RealModelFiles {
    const val ARGUMENT = "engramModels"
    const val TAG = "EngramRealModels"
    private val SAFE = Regex("[A-Za-z0-9_./-]+")

    private val inst get() = InstrumentationRegistry.getInstrumentation()

    /** The folder, or null when this run was not started by the Models workflow. */
    val dir: String? get() = InstrumentationRegistry.getArguments().getString(ARGUMENT)?.takeIf { SAFE.matches(it) }

    /** Skips the calling test, saying why, unless the workflow supplied every file of [ids]. */
    fun assumeSupplied(ids: List<String>) {
        val d = dir
        assumeTrue("no real model files: only the Models workflow supplies them (instrumentation argument $ARGUMENT)", d != null)
        val missing = ids.filter { size(it) == null }
        assumeTrue("the Models workflow did not supply ${missing.joinToString()} in $d", missing.isEmpty())
    }

    private fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().toString(Charsets.UTF_8) }

    private fun path(id: String): String {
        require(SAFE.matches(id)) { id }
        return "${dir!!}/$id"
    }

    fun size(id: String): Long? = shell("stat -c %s ${path(id)}").trim().toLongOrNull()

    private fun open(id: String): InputStream = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("cat ${path(id)}"))

    /** Imports [id] through Engram's import; fails the test when Engram refuses it. */
    fun install(packs: ModelPacks, id: String): InstalledModel {
        val spec = checkNotNull(packs.spec(id)) { "$id is not in models.json" }
        val result = open(id).use { packs.inventory.stage(id, it) }
        val staged = (result as? StageResult.Ready)?.staged ?: throw AssertionError("Engram refused $id: $result")
        assertEquals("$id: a file with a pin is checked against it, one without is not pinned", spec.sha256 != null, staged.pinned)
        val done = packs.inventory.activate(staged, if (staged.pinned) null else staged.prefix)
        val record = (done as? ActivateResult.Installed)?.record ?: throw AssertionError("$id was not switched on: $done")
        log("installed $id size=${staged.size} sha256=${staged.sha256} trust=${record.trust}")
        return record
    }

    fun log(line: String) { Log.i(TAG, line) }

    /** The fixtures made by tools/fixtures/make_fixtures.py, from the test APK's assets. */
    fun fixture(name: String): ByteArray = inst.context.assets.open("fixtures/$name").use { it.readBytes() }

    val fixtures: JSONObject by lazy { JSONObject(fixture("fixtures.json").toString(Charsets.UTF_8)) }

    /** Resident memory of this process now and at its peak (kB, from /proc/self/status): what the docs' RAM figures start from. */
    fun memory(): String {
        val status = File("/proc/self/status").readLines()
        fun kb(key: String) = status.firstOrNull { it.startsWith("$key:") }?.substringAfter(':')?.trim()?.substringBefore(' ') ?: "?"
        return "VmRSS=${kb("VmRSS")}kB VmHWM=${kb("VmHWM")}kB javaHeap=${(Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1024}kB " +
            "nativeHeap=${android.os.Debug.getNativeHeapAllocatedSize() / 1024}kB"
    }

    /** The words of [text], lowercased, split on anything that is not a letter, a combining sign or a digit. */
    fun words(text: String): Set<String> =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFC).split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
}
