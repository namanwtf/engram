package io.github.namanwtf.engram.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.voice.PcmSource
import io.github.namanwtf.engram.core.voice.VoiceFormat

/** The microphone, through AudioRecord. Opened only while recording and released at once after. */
class MicSource : PcmSource {
    private var rec: AudioRecord? = null

    @SuppressLint("MissingPermission") // checked by the caller (VoiceNotes.start) right before; a refusal throws here and is reported
    override fun start() {
        val min = AudioRecord.getMinBufferSize(VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0) { "this microphone cannot record 16 kHz mono" }
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VoiceFormat.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, VoiceFormat.SAMPLE_RATE / 5 * 2))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("the microphone could not be opened") }
        r.startRecording()
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); error("the microphone is in use") }
        rec = r
    }

    override fun read(buf: ShortArray): Int = rec?.read(buf, 0, buf.size) ?: -1

    override fun stop() {
        rec?.let { runCatching { it.stop() }; it.release() }
        rec = null
    }

    companion object {
        fun hasPermission(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}
