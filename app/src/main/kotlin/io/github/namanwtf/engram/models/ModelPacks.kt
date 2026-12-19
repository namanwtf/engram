package io.github.namanwtf.engram.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import io.github.namanwtf.engram.core.models.DeviceFit
import io.github.namanwtf.engram.core.models.ModelCatalog
import io.github.namanwtf.engram.core.models.ModelInventory
import io.github.namanwtf.engram.core.models.ModelSpec
import io.github.namanwtf.engram.core.models.ModelStatus
import io.github.namanwtf.engram.core.models.ModelWorkLock
import io.github.namanwtf.engram.core.ocr.CtcDictionary
import io.github.namanwtf.engram.core.ocr.OcrReadiness
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.ocr.RecognizerFacts
import io.github.namanwtf.engram.core.voice.SpeechFiles
import io.github.namanwtf.engram.core.voice.SpeechFit
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.WhisperConfig
import java.io.File

/**
 * The model files imported on this phone, for every feature (OCR and speech; embeddings would register their ids in `models.json`).
 *
 * The API other features use is small: [fileFor] gives the checked file of a model id (or null), [verifiedFile] the same after its
 * hash was computed again (call it just before opening the file), [usable] says whether the phone may run it, [spec] gives its
 * pin-table entry. [work] is the one lock every heavy model run takes, so speech and OCR never load their models at the same time. Files live in `noBackupFilesDir/models`: never in a backup or a device transfer, removed
 * by "delete the vault", not encrypted (they are public files; see docs/threat-model.md).
 */
class ModelPacks internal constructor(private val context: Context, val catalog: ModelCatalog) {
    /** The app's packs, on the table compiled into the app. (Instrumented tests pass the same table without its pins, D385.) */
    constructor(context: Context) : this(context, ModelCatalog.builtIn())

    val inventory = ModelInventory(dir(context), catalog)

    fun spec(id: String): ModelSpec? = catalog[id]

    /** The checked file of [id], or null when it is not installed (or damaged, or no longer matches the pin). */
    fun fileFor(id: String): File? = inventory.fileFor(id)

    /** [fileFor] after the file's SHA-256 was computed again (once per process): for the moment just before a model is opened. */
    fun verifiedFile(id: String): File? = inventory.verifiedFileFor(id)

    /** Held by every run that loads a model: one kind (speech or OCR) at a time in this process (decisions D81). */
    val work = ModelWorkLock()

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

    /** What opening each installed OCR model showed (keyed by its stored file name, so a new import starts with no record). */
    val probes = ModelProbes(context)

    sealed interface OcrAvailability {
        /** OCR can run for [scripts]; [unusable] were chosen and installed but cannot be used (shown on the Models screen). */
        data class Ready(val scripts: List<OcrScript>, val unusable: List<OcrScript> = emptyList()) : OcrAvailability
        /** Files to import: the detector, the recognisers, or the dictionary of a recogniser that carries none. */
        data class NeedsModels(val missing: List<String>) : OcrAvailability
        /** Every installed recogniser and its dictionary do not fit together. */
        data class Mismatch(val scripts: List<OcrScript>) : OcrAvailability
        /** ONNX Runtime could not open these files. */
        data class Broken(val ids: List<String>) : OcrAvailability
        /** The phone is below the models' RAM or Android minimum. */
        data class DeviceTooSmall(val needRamMb: Int, val haveRamMb: Long, val needSdk: Int) : OcrAvailability
    }

    fun ocr(scripts: List<OcrScript>): OcrAvailability {
        val det = spec(OCR_DETECTOR) ?: return OcrAvailability.NeedsModels(listOf(OCR_DETECTOR))
        val d = device()
        val wanted = listOf(det) + scripts.mapNotNull { spec(recognizerId(it)) }
        val tooBig = wanted.firstOrNull { !d.fits(it) }
        if (tooBig != null) return OcrAvailability.DeviceTooSmall(wanted.maxOf { it.minRamMb }, d.totalRamMb, wanted.maxOf { it.minSdk })
        val detFile = fileFor(OCR_DETECTOR)
        val facts = scripts.map { s ->
            val rec = fileFor(recognizerId(s))
            RecognizerFacts(s, rec != null, dictionary(s)?.let { it.size - 2 }, rec?.let { probes.get(it.name) })
        }
        return when (val r = OcrReadiness.of(detFile != null, detFile?.let { probes.get(it.name) }, facts, OCR_DETECTOR, ::recognizerId, ::dictionaryId)) {
            is OcrReadiness.Ready -> OcrAvailability.Ready(r.scripts, r.unusable)
            is OcrReadiness.Missing -> OcrAvailability.NeedsModels(r.ids)
            is OcrReadiness.Mismatch -> OcrAvailability.Mismatch(r.scripts)
            is OcrReadiness.Broken -> OcrAvailability.Broken(r.ids)
        }
    }

    private val dictionaries = HashMap<String, CtcDictionary?>()

    /** The imported dictionary of [script], parsed (cached by stored file name); null when none is installed or it cannot be read. */
    fun dictionary(script: OcrScript): CtcDictionary? {
        val f = fileFor(dictionaryId(script)) ?: return null
        synchronized(dictionaries) {
            return dictionaries.getOrPut(f.name) { runCatching { CtcDictionary.parse(f.readBytes().toString(Charsets.UTF_8)) }.getOrNull() }
        }
    }

    /**
     * Opens every installed OCR model that was not opened yet, so the screens can tell whether it fits (a few seconds; off the main
     * thread). The caller holds [work] (`OcrRunner.probeNew` takes it).
     */
    fun probeNew() {
        for (id in listOf(OCR_DETECTOR) + OcrScript.entries.map { recognizerId(it) }) {
            val f = fileFor(id) ?: continue
            if (probes.get(f.name) != null) continue
            if (verifiedFile(id) == null) continue // its bytes changed: shown as damaged, never opened
            io.github.namanwtf.engram.ocr.OcrEngine.probe(f)?.let { probes.put(f.name, it) }
        }
    }

    // ---- speech ---------------------------------------------------------------------------------------------------------

    /** What the files of each speech model add up to, best model first, from one reading of the inventory's record. */
    fun speechStates(): Map<String, SpeechModelState> {
        val status = inventory.snapshot()
        return SpeechModels.all.associate { it.modelId to speechState(it, status) }
    }

    fun speechState(model: WhisperConfig, status: (String) -> ModelStatus = inventory.snapshot()): SpeechModelState =
        SpeechModels.state(model, status, speechFit(model, status))

    /** What opening this model's installed files together showed, or null when they were not opened together yet. */
    fun speechFit(model: WhisperConfig, status: (String) -> ModelStatus = inventory.snapshot()): SpeechFit? = speechKey(model, status)?.let { probes.speech(it) }

    fun putSpeechFit(model: WhisperConfig, fit: SpeechFit) { speechKey(model, inventory.snapshot())?.let { probes.putSpeech(it, fit) } }

    /** The stored names of the model's installed ONNX files and tokenizer, in a fixed order; null while one is not installed. */
    private fun speechKey(model: WhisperConfig, status: (String) -> ModelStatus): List<String>? {
        val roles = listOf(SpeechModels.ROLE_ENCODER, SpeechModels.ROLE_DECODER, SpeechModels.ROLE_DECODER_WITH_PAST, SpeechModels.ROLE_TOKENIZER)
        val names = roles.map { role ->
            val id = SpeechModels.fileId(model.modelId, role)
            when (val st = status(id)) {
                is ModelStatus.Ready -> st.record.storedName
                else -> if (role == SpeechModels.ROLE_DECODER_WITH_PAST) "" else return null
            }
        }
        return names.filter { it.isNotEmpty() }
    }

    /**
     * The model's files with each hash computed again just before they are opened (D82); null when one no longer matches (it is then
     * shown as damaged) or is not installed.
     */
    fun verifiedSpeechFiles(model: WhisperConfig, files: SpeechFiles): SpeechFiles? {
        fun v(role: String, f: File?): File? = f?.let { verifiedFile(SpeechModels.fileId(model.modelId, role)) }
        return SpeechFiles(
            encoder = v(SpeechModels.ROLE_ENCODER, files.encoder) ?: return null,
            decoder = v(SpeechModels.ROLE_DECODER, files.decoder) ?: return null,
            tokenizer = v(SpeechModels.ROLE_TOKENIZER, files.tokenizer) ?: return null,
            generationConfig = v(SpeechModels.ROLE_GENERATION_CONFIG, files.generationConfig),
            decoderWithPast = files.decoderWithPast?.let { v(SpeechModels.ROLE_DECODER_WITH_PAST, it) ?: return null },
        )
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
        fun deleteAll(context: Context) { dir(context).deleteRecursively(); ModelProbes.clear(context) }
    }
}
