package io.github.namanwtf.engram.voice

import android.app.ActivityManager
import android.content.Context
import io.github.namanwtf.engram.core.voice.ModelFiles
import io.github.namanwtf.engram.core.voice.SpeechModels
import io.github.namanwtf.engram.core.voice.WhisperConfig
import java.io.File

/**
 * Where imported models live: `noBackupFilesDir/models/<model id>/` (not backed up, not shared, plain files: models are public and are
 * checked against their SHA-256 pin when imported). This is the stand-in until the model import (file picker, pin table, Privacy
 * list) joins it; it only looks, it never downloads or writes anything.
 */
class LocalModelFiles(context: Context) : ModelFiles {
    private val root = File(context.noBackupFilesDir, "models")

    override fun path(modelId: String): File? {
        if (!ID.matches(modelId)) return null
        return File(root, modelId).takeIf { it.isDirectory }
    }

    private companion object { val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}") }
}

/** Whether this phone can turn voice notes into text. */
sealed interface SpeechStatus {
    data class Ready(val config: WhisperConfig, val dir: File) : SpeechStatus
    /** No speech model has been imported. Voice notes are kept without text. */
    data object NoModel : SpeechStatus
    /** A model is imported, but this phone has less memory than it needs. Voice notes are kept without text. */
    data class TooLittleMemory(val totalMb: Long, val neededMb: Long) : SpeechStatus
}

object Speech {
    fun totalRamMb(context: Context): Long {
        val am = context.getSystemService(ActivityManager::class.java) ?: return 0
        val info = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        return info.totalMem / (1024 * 1024)
    }

    fun status(context: Context, files: ModelFiles = LocalModelFiles(context)): SpeechStatus {
        val ram = totalRamMb(context)
        SpeechModels.choose(files, ram)?.let { (cfg, dir) -> return SpeechStatus.Ready(cfg, dir) }
        val imported = SpeechModels.all.filter { m -> files.path(m.modelId)?.let { d -> SpeechModels.load(d, m).files.all { File(d, it).isFile } } == true }
        return if (imported.isEmpty()) SpeechStatus.NoModel else SpeechStatus.TooLittleMemory(ram, imported.minOf { it.minRamMb })
    }
}
