package io.github.namanwtf.engram.voice

import android.content.Context
import io.github.namanwtf.engram.core.voice.DecodeOptions
import io.github.namanwtf.engram.core.voice.Transcriber
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.core.voice.Wav
import io.github.namanwtf.engram.core.voice.WhisperModel
import io.github.namanwtf.engram.core.voice.WhisperConfig
import io.github.namanwtf.engram.core.voice.WhisperTokenizer
import io.github.namanwtf.engram.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.File

/** How a transcription ended. */
enum class TranscribeOutcome { DONE, NO_MODEL, LOCKED, STOPPED, FAILED, NOTHING_TO_DO, KEPT_CORRECTION }

/** One voice note being transcribed: windows done out of all. */
data class TranscribeProgress(val done: Int, val total: Int)

/**
 * Turns voice notes into text on this phone. It runs only while the memory is unlocked (the audio is encrypted and the keys exist only
 * then), on the calling background thread: from the charging job ([TranscribeJobService]) or from "Transcribe now" on an item. It never
 * runs during a capture. The decrypted audio exists only in memory, as a byte array and then floats, and both are zeroed when done;
 * nothing is written to disk. Stops between decoding steps when the memory locks.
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
    /** Goes up whenever a transcript was stored (the screens reload). */
    val updates: StateFlow<Long> = _updates

    /** One transcription at a time: the model needs hundreds of megabytes. */
    private val running = Any()

    fun status(): SpeechStatus = Speech.status(context)

    /** Every voice note waiting for text, oldest first, until [shouldStop] or the memory locks. Returns how many are still waiting. */
    fun transcribePending(shouldStop: () -> Boolean): Int {
        val s = vault.session ?: return -1
        val ids = synchronized(s.store.lock) { if (vault.session !== s) return -1 else s.store.pendingJobs("transcribe").map { it.first } }
        var left = ids.size
        for (id in ids) {
            if (shouldStop() || vault.session !== s) break
            when (transcribe(id, shouldStop)) {
                TranscribeOutcome.LOCKED, TranscribeOutcome.STOPPED, TranscribeOutcome.NO_MODEL -> break
                else -> left--
            }
        }
        return left
    }

    fun transcribe(itemId: String, shouldStop: () -> Boolean = { false }): TranscribeOutcome = synchronized(running) {
        val s = vault.session ?: return TranscribeOutcome.LOCKED
        val ready = status() as? SpeechStatus.Ready ?: return TranscribeOutcome.NO_MODEL
        val gone = { shouldStop() || vault.session !== s }
        var bytes: ByteArray? = null
        var samples: FloatArray? = null
        _progress.update { it + (itemId to TranscribeProgress(0, 0)) }
        try {
            val attachmentId: String
            synchronized(s.store.lock) {
                if (vault.session !== s) return TranscribeOutcome.LOCKED
                val item = s.store.getItem(itemId) ?: return TranscribeOutcome.NOTHING_TO_DO
                val att = item.attachments.firstOrNull { it.kind == VoiceFormat.ATTACHMENT_KIND } ?: return TranscribeOutcome.NOTHING_TO_DO
                attachmentId = att.id
                bytes = s.store.readAttachment(att.id)
            }
            val pcm = Wav.decode(bytes ?: return TranscribeOutcome.NOTHING_TO_DO)
            bytes?.fill(0)
            require(pcm.sampleRate == VoiceFormat.SAMPLE_RATE) { "sample rate ${pcm.sampleRate}" }
            samples = pcm.samples
            val cfg = ready.config
            val tokenizer = WhisperTokenizer.fromJson(File(ready.dir, cfg.tokenizerFile).readText())
            val result = modelFactory(cfg, ready.dir).use { model ->
                Transcriber(model, tokenizer, DecodeOptions(languages = cfg.languages, maxTokens = cfg.maxTokens))
                    .transcribe(pcm.samples, gone) { d, t -> _progress.update { it + (itemId to TranscribeProgress(d, t)) } }
            } ?: return if (vault.session !== s) TranscribeOutcome.LOCKED else TranscribeOutcome.STOPPED
            val stored = synchronized(s.store.lock) {
                if (vault.session !== s) return TranscribeOutcome.LOCKED
                s.store.setTranscript(itemId, attachmentId, result.text, cfg.modelId, result.languages.joinToString(","), result.confidence)
            }
            _updates.update { it + 1 }
            return if (stored) TranscribeOutcome.DONE else TranscribeOutcome.KEPT_CORRECTION
        } catch (e: Exception) {
            if (vault.session !== s) return TranscribeOutcome.LOCKED
            runCatching { synchronized(s.store.lock) { if (vault.session === s) s.store.failJob(itemId, "transcribe", e.javaClass.simpleName) } }
            _updates.update { it + 1 }
            return TranscribeOutcome.FAILED
        } catch (e: OutOfMemoryError) {
            runCatching { synchronized(s.store.lock) { if (vault.session === s) s.store.failJob(itemId, "transcribe", "OutOfMemoryError") } }
            _updates.update { it + 1 }
            return TranscribeOutcome.FAILED
        } finally {
            bytes?.fill(0)
            samples?.fill(0f)
            _progress.update { it - itemId }
        }
    }
}
