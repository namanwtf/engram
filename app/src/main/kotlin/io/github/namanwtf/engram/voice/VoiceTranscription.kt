package io.github.namanwtf.engram.voice

import android.content.Context
import io.github.namanwtf.engram.core.voice.SpeechEngine
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.Suppression
import io.github.namanwtf.engram.core.voice.TranscribeOutcome
import io.github.namanwtf.engram.core.voice.TranscriptionRunner
import io.github.namanwtf.engram.core.voice.WhisperConfig
import io.github.namanwtf.engram.core.voice.WhisperModel
import io.github.namanwtf.engram.core.voice.WhisperTokenizer
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/** One voice note being transcribed: windows done out of all. */
data class TranscribeProgress(val done: Int, val total: Int)

/**
 * Turns voice notes into text on this phone. It runs only while the memory is unlocked (the audio is encrypted and the keys exist only
 * then), on the calling background thread: from the charging job ([TranscribeJobService]) or from "Transcribe now" on an item. It never
 * runs during a capture. The work itself, the counting of tries and the handling of a lock in the middle are in [TranscriptionRunner];
 * this class opens the model (tokenizer, suppression list, ONNX sessions) once per run and tells the screens how far it is.
 */
class VoiceTranscription(
    private val context: Context,
    private val vault: Vault,
    private val modelFactory: (WhisperConfig, File) -> WhisperModel = { cfg, dir -> OrtWhisper(cfg, dir) },
) {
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

    fun status(): SpeechStatus = Speech.status(context)

    /** Opens the chosen model: its tokenizer, its suppression list and its sessions. Null when none is usable on this phone. */
    private fun openEngine(): SpeechEngine? {
        val ready = status() as? SpeechStatus.Ready ?: return null
        val cfg = ready.config
        val tokenizer = WhisperTokenizer.fromJson(SpeechModels.fileIn(ready.dir, cfg.tokenizerFile).readText())
        val generation = File(ready.dir, Suppression.GENERATION_CONFIG).takeIf { it.isFile && it.length() < 1_000_000 }?.readText()
        val suppress = Suppression.forModel(tokenizer, generation)
        return SpeechEngine(cfg, modelFactory(cfg, ready.dir), tokenizer, suppress)
    }

    /** Every voice note waiting for text, oldest first, until [shouldStop] or the memory locks. Returns how many are still waiting. */
    fun transcribePending(shouldStop: () -> Boolean): Int = runner.transcribePending(shouldStop)

    fun transcribe(itemId: String, shouldStop: () -> Boolean = { false }): TranscribeOutcome = runner.transcribe(itemId, shouldStop)
}
