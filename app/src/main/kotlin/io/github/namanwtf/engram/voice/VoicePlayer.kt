package io.github.namanwtf.engram.voice

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer

/**
 * Hands decrypted audio to MediaPlayer straight from memory. There is no temporary file and no pipe: the player pulls bytes through
 * [readAt] (over Binder, into the media server's memory) and the array is zeroed when the player lets go.
 */
class BytesDataSource(bytes: ByteArray) : MediaDataSource() {
    @Volatile private var data: ByteArray? = bytes

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        val d = data ?: return -1
        if (position >= d.size) return -1
        val n = minOf(size.toLong(), d.size - position).toInt()
        System.arraycopy(d, position.toInt(), buffer, offset, n)
        return n
    }

    override fun getSize(): Long = data?.size?.toLong() ?: -1

    override fun close() {
        data?.fill(0)
        data = null
    }
}

/** Plays one voice note. Not thread-safe: used from the main thread of the item screen, released when the screen goes. */
class VoicePlayer {
    private var player: MediaPlayer? = null
    private var source: BytesDataSource? = null
    var onCompletion: (() -> Unit)? = null

    val isPlaying: Boolean get() = runCatching { player?.isPlaying == true }.getOrDefault(false)
    val positionMs: Int get() = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)
    val durationMs: Int get() = runCatching { player?.duration ?: 0 }.getOrDefault(0)
    val isLoaded: Boolean get() = player != null

    /** Prepares [audio] (decrypted WAV bytes; the player owns them from here and zeroes them on [release]) and starts playing. */
    fun play(audio: ByteArray) {
        release()
        val src = BytesDataSource(audio)
        val p = MediaPlayer()
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(src)
            p.setOnCompletionListener { onCompletion?.invoke() }
            p.prepare() // a WAV from memory: quick
            p.start()
        } catch (e: Exception) {
            p.release(); src.close()
            throw e
        }
        player = p; source = src
    }

    fun pause() { runCatching { player?.pause() } }
    fun resume() { runCatching { player?.start() } }
    fun seekTo(ms: Int) { runCatching { player?.seekTo(ms) } }

    fun release() {
        runCatching { player?.release() }
        player = null
        source?.close()
        source = null
    }
}
