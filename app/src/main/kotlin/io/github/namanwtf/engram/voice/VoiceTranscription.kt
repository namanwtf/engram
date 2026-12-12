package io.github.namanwtf.engram.voice

import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.models.ModelWork
import io.github.namanwtf.engram.core.models.ModelWorkLock
import io.github.namanwtf.engram.core.ocr.OcrItem
import io.github.namanwtf.engram.core.voice.SpeechEngine
import io.github.namanwtf.engram.core.voice.SpeechFiles
import io.github.namanwtf.engram.core.voice.SpeechFit
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.Suppression
import io.github.namanwtf.engram.core.voice.TranscribeOutcome
import io.github.namanwtf.engram.core.voice.TranscriptionRunner
import io.github.namanwtf.engram.core.voice.WhisperConfig
import io.github.namanwtf.engram.core.voice.WhisperTokenizer
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/** One voice note being transcribed: windows done out of all. */
data class TranscribeProgress(val done: Int, val total: Int)

/**
 * Turns voice notes into text on this phone. It runs only while the memory is unlocked (the audio is encrypted and the keys exist only
 * then), on the calling background thread: from the charging job ([TranscribeJobService]) or from "Transcribe now" on an item. It never
 * runs during a capture. The work itself, the counting of tries and the handling of a lock in the middle are in [TranscriptionRunner];
 * this class opens the model (tokenizer, suppression list, ONNX sessions) once per run, holds the shared model lock while it does
 * (so OCR never loads its models at the same time, D81), and tells the screens how far it is.
 */
class VoiceTranscription(private val app: EngramApp, private val vault: Vault) {
    private val _progress = MutableStateFlow<Map<String, TranscribeProgress>>(emptyMap())
    /** Item id -> progress, for the notes being transcribed right now. */
    val progress: StateFlow<Map<String, TranscribeProgress>> = _progress

    private val _updates = MutableStateFlow(0L)
    /** Goes up whenever a transcription ended (the screens reload). */
    val updates: StateFlow<Long> = _updates

    private val runner = TranscriptionRunner(
        currentStore = { vault.session?.store },
        openEngine = ::openEngine,
        onProgress = { id, d, t -> _progress.update { it + (id to TranscribeProgress(d, t)) } },
        onEnd = { id -> _progress.update { it - id }; _updates.update { it + 1 } },
    )

    fun status(): SpeechStatus = Speech.status(app)

    /**
     * Opens the chosen model: each file's hash computed again first (D82), then its tokenizer, its suppression list and its sessions,
     * and checks that they belong together (D83, recorded so the Models screen can say so). Null when none is usable on this phone.
     */
    private fun openEngine(): SpeechEngine? {
        val ready = status() as? SpeechStatus.Ready ?: return null
        val cfg = ready.config
        val files = app.models.verifiedSpeechFiles(cfg, ready.files) ?: return null
        return when (val o = open(app, cfg, files)) {
            is Opened.Ok -> o.engine
            is Opened.Refused -> null
        }
    }

    /**
     * Every voice note waiting for text, oldest first, until [shouldStop], the memory locks, or the person asks for OCR now (the run
     * then gives way, D81). Waits for the model lock first; returns -1 when it stopped before it got it. Otherwise how many still wait.
     */
    fun transcribePending(shouldStop: () -> Boolean): Pending {
        val lease = app.models.work.acquire(ModelWork.SPEECH, onDemand = false) { shouldStop() || vault.session == null }
            ?: return Pending(left = -1, gaveWay = false)
        return lease.use { l -> Pending(runner.transcribePending { shouldStop() || l.giveWay }, l.giveWay) }
    }

    /** How a background run ended: notes still waiting (-1 when it never got the model lock) and whether it stopped to let OCR in. */
    data class Pending(val left: Int, val gaveWay: Boolean)

    /** One note now ("Transcribe now"): waits for a running OCR to finish (a background one is asked to stop at its next step). */
    fun transcribe(itemId: String, shouldStop: () -> Boolean = { false }): TranscribeOutcome {
        val lease = app.models.work.acquire(ModelWork.SPEECH, onDemand = true) { shouldStop() || vault.session == null }
            ?: return TranscribeOutcome.LOCKED
        return lease.use { runner.transcribe(itemId, shouldStop) }
    }

    /** What opening a model's files showed. */
    sealed interface Opened {
        data class Ok(val engine: SpeechEngine) : Opened
        data class Refused(val fit: SpeechFit?) : Opened
    }

    companion object {
        /**
         * Opens [files] as [cfg] and checks they fit together; records what it found (not a failure for want of memory, which says
         * nothing about the files). The caller holds the model lock.
         */
        fun open(app: EngramApp, cfg: WhisperConfig, files: SpeechFiles): Opened {
            try {
                val tokenizer = WhisperTokenizer.fromJson(files.tokenizer.readText())
                val generation = files.generationConfig?.takeIf { it.isFile && it.length() < 1_000_000 }?.readText()
                val suppress = Suppression.forModel(tokenizer, generation)
                val model = OrtWhisper(cfg, files)
                val fit = try { SpeechFit.check(cfg, model.shapes(), tokenizer) } catch (t: Throwable) { model.close(); throw t }
                app.models.putSpeechFit(cfg, fit)
                if (fit == SpeechFit.Fits) return Opened.Ok(SpeechEngine(cfg, model, tokenizer, suppress))
                model.close()
                return Opened.Refused(fit)
            } catch (_: OutOfMemoryError) {
                return Opened.Refused(null)
            } catch (_: java.io.IOException) {
                return Opened.Refused(null) // the disk, not the file's content: nothing is recorded, the next run tries again
            } catch (e: Exception) {
                if (OcrItem.outOfMemory(e)) return Opened.Refused(null)
                // the runtime refused a file, or the tokenizer is not one (a file of another kind imported in its place)
                val why = SpeechFit.Unopenable(e.javaClass.simpleName + ": " + e.message.orEmpty().take(120))
                app.models.putSpeechFit(cfg, why)
                return Opened.Refused(why)
            }
        }

        /**
         * Opens each speech model whose files are all installed but were never opened together, to tell the Models screen early
         * whether they fit (a few seconds; off the main thread). Takes the model lock as work the person asked for when [onDemand]
         * (right after an import), else waits behind it.
         */
        fun probeNew(app: EngramApp, onDemand: Boolean, shouldStop: () -> Boolean = { false }) {
            val todo = SpeechModels.all.filter { app.models.speechState(it) is SpeechModelState.Ready && app.models.speechFit(it) == null }
            if (todo.isEmpty()) return
            // never shared, not even with a transcription: a check must not load a model next to the one a run has loaded
            val lease: ModelWorkLock.Lease = app.models.work.acquire(ModelWork.SPEECH, onDemand, exclusive = true, shouldStop = shouldStop) ?: return
            lease.use {
                for (cfg in todo) {
                    val st = app.models.speechState(cfg) as? SpeechModelState.Ready ?: continue
                    val files = app.models.verifiedSpeechFiles(cfg, st.files) ?: continue
                    (open(app, cfg, files) as? Opened.Ok)?.engine?.close()
                }
            }
        }
    }
}
