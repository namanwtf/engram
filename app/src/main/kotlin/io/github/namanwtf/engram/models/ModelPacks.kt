package io.github.namanwtf.engram.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import io.github.namanwtf.engram.core.models.DeviceFit
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelInventory
import io.github.namanwtf.engram.core.models.ModelSpec
import io.github.namanwtf.engram.core.ocr.OcrScript
import java.io.File

/**
 * The model files imported on this phone, for every feature (OCR here; speech and embeddings register their ids in `models.json`).
 *
 * The API other features use is small: [fileFor] gives the checked file of a model id (or null), [usable] says whether the phone may
 * run it, [spec] gives its pin-table entry. Files live in `noBackupFilesDir/models`: never in a backup or a device transfer, removed
 * by "delete the vault", not encrypted (they are public files; see docs/threat-model.md).
 */
class ModelPacks(private val context: Context) {
    val catalog: ModelCatalog = ModelCatalog.builtIn()
    val inventory = ModelInventory(dir(context), catalog)

    fun spec(id: String): ModelSpec? = catalog[id]

    /** The checked file of [id], or null when it is not installed (or damaged, or no longer matches the pin). */
    fun fileFor(id: String): File? = inventory.fileFor(id)

    /** Total RAM and Android version of this phone. */
    fun device(): DeviceFit {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return DeviceFit(info.totalMem / (1024 * 1024), Build.VERSION.SDK_INT)
    }

    /** True when the phone has enough RAM and a new enough Android for [id]. */
    fun usable(id: String): Boolean = spec(id)?.let { device().fits(it) } ?: false

    // ---- OCR ------------------------------------------------------------------------------------------------------------

    sealed interface OcrAvailability {
        /** Models are installed for [scripts] (the chosen scripts that have a recogniser, in the chosen order). */
        data class Ready(val scripts: List<OcrScript>) : OcrAvailability
        /** The detector or every chosen recogniser is missing. */
        data class NeedsModels(val missing: List<String>) : OcrAvailability
        /** The phone is below the models' RAM or Android minimum. */
        data class DeviceTooSmall(val needRamMb: Int, val haveRamMb: Long, val needSdk: Int) : OcrAvailability
    }

    fun ocr(scripts: List<OcrScript>): OcrAvailability {
        val det = spec(OCR_DETECTOR) ?: return OcrAvailability.NeedsModels(listOf(OCR_DETECTOR))
        val d = device()
        val wanted = listOf(det) + scripts.mapNotNull { spec(recognizerId(it)) }
        val tooBig = wanted.firstOrNull { !d.fits(it) }
        if (tooBig != null) return OcrAvailability.DeviceTooSmall(wanted.maxOf { it.minRamMb }, d.totalRamMb, wanted.maxOf { it.minSdk })
        val ready = scripts.filter { fileFor(recognizerId(it)) != null }
        val missing = buildList {
            if (fileFor(OCR_DETECTOR) == null) add(OCR_DETECTOR)
            if (ready.isEmpty()) addAll(scripts.map { recognizerId(it) })
        }
        return if (missing.isEmpty()) OcrAvailability.Ready(ready) else OcrAvailability.NeedsModels(missing)
    }

    companion object {
        const val OCR_DETECTOR = "ocr-det-ppocrv4"

        fun recognizerId(s: OcrScript) = when (s) {
            OcrScript.LATIN -> "ocr-rec-latin-ppocrv4"
            OcrScript.DEVANAGARI -> "ocr-rec-devanagari-ppocrv3"
        }

        fun dictionaryId(s: OcrScript) = when (s) {
            OcrScript.LATIN -> "ocr-dict-latin"
            OcrScript.DEVANAGARI -> "ocr-dict-devanagari"
        }

        fun dir(context: Context) = File(context.noBackupFilesDir, "models")

        /** Removes every imported model (part of "delete the vault"). Works without the catalog, so it cannot fail on a bad table. */
        fun deleteAll(context: Context) { dir(context).deleteRecursively() }
    }
}
