package io.github.namanwtf.engram.ui.state

import android.net.Uri
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.models.ActivateResult
import io.github.namanwtf.engram.core.models.ModelSpec
import io.github.namanwtf.engram.core.models.ModelStatus
import io.github.namanwtf.engram.core.models.StageResult
import io.github.namanwtf.engram.core.models.StagedModel
import io.github.namanwtf.engram.core.ocr.OcrLanguages
import io.github.namanwtf.engram.core.ocr.OcrScript
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.TranscriptionRunner
import io.github.namanwtf.engram.models.ModelPacks
import io.github.namanwtf.engram.ocr.OcrJobService
import io.github.namanwtf.engram.ocr.OcrRunner
import io.github.namanwtf.engram.voice.TranscribeJobService
import io.github.namanwtf.engram.voice.VoiceTranscription
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the Models section. */
data class ModelRow(val spec: ModelSpec, val status: ModelStatus, val fits: Boolean)

/** One speech model on the Models section: what its files add up to, whether this phone has the memory, and its files. */
data class SpeechCardState(val modelId: String, val state: SpeechModelState, val fits: Boolean, val minRamMb: Long, val rows: List<ModelRow>)

data class ModelsState(
    val loaded: Boolean = false,
    val rows: List<ModelRow> = emptyList(),
    val ocr: ModelPacks.OcrAvailability? = null,
    /** The speech models, best first. */
    val speech: List<SpeechCardState> = emptyList(),
    val alsoHindi: Boolean = false,
    /** The phone's own language is written in Devanagari: Hindi is read anyway, the switch is not shown. */
    val devanagariPhone: Boolean = false,
    val totalRamMb: Long = 0,
)

/** Where an import is. */
sealed interface ImportStep {
    data object Idle : ImportStep
    data class Checking(val spec: ModelSpec) : ImportStep
    /** No pin yet: the person must compare the hash with the publisher's page and type its first 8 characters. */
    data class Confirm(val staged: StagedModel, val wrongTries: Int = 0) : ImportStep
    data class Rejected(val spec: ModelSpec, val reason: StageResult.Reason, val detail: String) : ImportStep
}

/**
 * The Models section of the Privacy screen: what is installed, importing a file with the system file picker (no storage permission),
 * the typed confirmation for unpinned files, and removing. Lives with the controller, not with the unlocked session: model files are
 * not part of the memory, and an import must survive Engram locking while the file picker is open.
 */
class ModelsModel(private val c: AppController, private val scope: CoroutineScope) {
    private val packs get() = c.app.models

    private val _state = MutableStateFlow(ModelsState())
    val state: StateFlow<ModelsState> = _state

    private val _step = MutableStateFlow<ImportStep>(ImportStep.Idle)
    val step: StateFlow<ImportStep> = _step

    /** The model the file picker was opened for (kept here: the Activity can be recreated while the picker is open). */
    @Volatile var picking: String? = null

    fun refresh() {
        scope.launch {
            _state.value = withContext(Dispatchers.IO) {
                val d = packs.device()
                val lang = c.app.resources.configuration.locales[0]?.language.orEmpty()
                val rows = packs.catalog.models.map { ModelRow(it, packs.inventory.status(it.id), d.fits(it)) }
                ModelsState(
                    loaded = true,
                    rows = rows.filter { it.spec.feature != FEATURE_SPEECH },
                    ocr = OcrRunner.availability(c.app),
                    speech = SpeechModels.all.map { m ->
                        SpeechCardState(m.modelId, packs.speechState(m), d.totalRamMb >= m.minRamMb, m.minRamMb, rows.filter { it.spec.model == m.modelId })
                    },
                    alsoHindi = c.prefs.ocrAlsoHindi,
                    devanagariPhone = OcrLanguages.scripts(lang, false).first() != OcrScript.LATIN,
                    totalRamMb = d.totalRamMb,
                )
            }
        }
    }

    fun setAlsoHindi(on: Boolean) {
        c.prefs.ocrAlsoHindi = on
        refresh()
        c.changed()
    }

    /** The picker returned [uri] (null when the person backed out). */
    fun picked(uri: Uri?) {
        val id = picking ?: return
        picking = null
        if (uri == null) return
        val spec = packs.spec(id) ?: return
        _step.value = ImportStep.Checking(spec)
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                try {
                    c.app.contentResolver.openInputStream(uri)?.use { packs.inventory.stage(id, it) } ?: StageResult.Rejected(StageResult.Reason.READ_FAILED)
                } catch (e: Exception) {
                    StageResult.Rejected(StageResult.Reason.READ_FAILED, e.javaClass.simpleName)
                }
            }
            when (r) {
                is StageResult.Rejected -> _step.value = ImportStep.Rejected(spec, r.reason, r.detail)
                is StageResult.Ready -> if (r.staged.pinned) activate(r.staged, null) else _step.value = ImportStep.Confirm(r.staged)
            }
        }
    }

    /** The person typed [typed] in the confirmation dialog. */
    fun confirm(typed: String) {
        val s = (_step.value as? ImportStep.Confirm) ?: return
        scope.launch { activate(s.staged, typed) }
    }

    fun cancel() {
        val s = _step.value
        if (s is ImportStep.Confirm) scope.launch(Dispatchers.IO) { packs.inventory.discard(s.staged) }
        _step.value = ImportStep.Idle
    }

    fun dismiss() { _step.value = ImportStep.Idle }

    private suspend fun activate(staged: StagedModel, typed: String?) {
        when (val r = withContext(Dispatchers.IO) { packs.inventory.activate(staged, typed) }) {
            is ActivateResult.Installed -> {
                _step.value = ImportStep.Idle
                // the decision is in the model record; the audit log of the open memory notes it too (no content, just which model and how)
                c.store { audit.log("user", "model_import", "none", "${r.record.id} ${r.record.trust}") }
                c.message(R.string.models_installed)
                refresh() // the new file shows at once; opening it to check it can take a few seconds
                withContext(Dispatchers.IO) {
                    packs.probes.remove(r.record.storedName) // the same file imported again is checked again
                    if (staged.spec.feature == FEATURE_SPEECH) {
                        // opens the model's files together once all are in: do they load, do they belong together (D83)
                        runCatching { VoiceTranscription.probeNew(c.app, onDemand = true) }
                    } else {
                        runCatching { OcrRunner.probeNew(c.app, onDemand = true) } // does it load, does it fit its dictionary
                        c.store { OcrRunner.requeueIfModelsChanged(c.app, this) } // pictures that failed get another try with the new model
                    }
                    armWaitingWork()
                }
                afterChange()
            }
            ActivateResult.WrongConfirmation -> {
                val cur = _step.value as? ImportStep.Confirm
                _step.value = ImportStep.Confirm(staged, (cur?.wrongTries ?: 0) + 1)
            }
            is ActivateResult.Failed -> {
                _step.value = ImportStep.Idle
                c.message(R.string.models_failed)
            }
        }
    }

    fun remove(id: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                val stored = packs.inventory.installed().firstOrNull { it.id == id }?.storedName
                // only this file goes: the files of the other feature (and of the other speech model) are never touched
                packs.inventory.remove(id).also { removed ->
                    if (removed) {
                        stored?.let { packs.probes.remove(it) }
                        if (packs.spec(id)?.feature != FEATURE_SPEECH) c.store { OcrRunner.requeueIfModelsChanged(c.app, this) }
                    }
                }
            }
            if (ok) { c.store { audit.log("user", "model_remove", "none", id) }; c.message(R.string.models_removed) }
            afterChange()
        }
    }

    /** Removes every file of the speech model [modelId] (and nothing else: not the other model's files, not the OCR files). */
    fun removeSpeechModel(modelId: String) {
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                packs.catalog.filesOf(modelId).filter { spec ->
                    val stored = packs.inventory.installed().firstOrNull { it.id == spec.id }?.storedName
                    packs.inventory.remove(spec.id).also { if (it) stored?.let { n -> packs.probes.remove(n) } }
                }.map { it.id }
            }
            if (removed.isNotEmpty()) { c.store { audit.log("user", "model_remove", "none", removed.joinToString(" ")) }; c.message(R.string.models_removed) }
            afterChange()
        }
    }

    /** Arms the charging job of each kind of work that has something waiting (and only when its models are ready: the jobs check). */
    private suspend fun armWaitingWork() {
        val waiting = c.store { hasPendingJobs(MemoryStore.JOB_OCR) to hasPendingJobs(TranscriptionRunner.JOB) } ?: return // locked: armed at unlock
        if (waiting.first) runCatching { OcrJobService.schedule(c.app) }
        if (waiting.second) runCatching { TranscribeJobService.schedule(c.app) }
    }

    private fun afterChange() { refresh(); c.changed() }

    private companion object { const val FEATURE_SPEECH = "speech" }
}
