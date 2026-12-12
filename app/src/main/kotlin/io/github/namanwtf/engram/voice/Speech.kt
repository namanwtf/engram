package io.github.namanwtf.engram.voice

import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.voice.SpeechFiles
import io.github.namanwtf.engram.core.voice.SpeechModelState
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.WhisperConfig

/** Whether this phone can turn voice notes into text. */
sealed interface SpeechStatus {
    data class Ready(val config: WhisperConfig, val files: SpeechFiles) : SpeechStatus
    /** No speech model has been imported (or only some of its files). Voice notes are kept without text. */
    data object NoModel : SpeechStatus
    /** A model is imported, but this phone has less memory than it needs. Voice notes are kept without text. */
    data class TooLittleMemory(val totalMb: Long, val neededMb: Long) : SpeechStatus
    /** An imported model's files are damaged, or ([mismatch]) do not belong together: Settings, Models says which to import again. */
    data class NeedsAttention(val mismatch: Boolean) : SpeechStatus
}

/**
 * Where the speech model comes from: the model import (Settings, Models), whose checked, content-addressed files in
 * `noBackupFilesDir/models` the speech code opens directly (decisions D79). Engram only looks; it never downloads anything.
 */
object Speech {
    fun status(app: EngramApp): SpeechStatus {
        val packs = app.models
        val ram = packs.device().totalRamMb
        val states = packs.speechStates()
        SpeechModels.choose(states, ram)?.let { (cfg, files) -> return SpeechStatus.Ready(cfg, files) }
        val ready = SpeechModels.all.filter { states[it.modelId] is SpeechModelState.Ready }
        if (ready.isNotEmpty()) return SpeechStatus.TooLittleMemory(ram, ready.minOf { it.minRamMb })
        if (states.values.any { it is SpeechModelState.Mismatch }) return SpeechStatus.NeedsAttention(mismatch = true)
        if (states.values.any { it is SpeechModelState.Damaged }) return SpeechStatus.NeedsAttention(mismatch = false)
        return SpeechStatus.NoModel
    }
}
