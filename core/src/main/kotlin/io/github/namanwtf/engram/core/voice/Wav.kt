package io.github.namanwtf.engram.core.voice

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Limits of a voice note. 16 kHz mono 16-bit PCM is what the speech model reads, so nothing is resampled or lost. */
object VoiceFormat {
    const val SAMPLE_RATE = 16_000
    const val MAX_SECONDS = 600
    const val MAX_SAMPLES = SAMPLE_RATE * MAX_SECONDS
    /**
     * A meeting (D451) may run far longer than a voice note, so it has its own cap: 30 minutes. The samples are still held in memory
     * until [stop] (about 57.6 MB at the cap, transiently doubled while the WAV is built), so this is bounded to stay safe on a
     * modest phone; running out of memory is caught and reported. Lifting the cap to hours needs a recorder that streams to disk and
     * a transcriber that reads in windows (a later step), not a bigger number here.
     */
    const val MEETING_MAX_SECONDS = 1_800
    const val MEETING_MAX_SAMPLES = SAMPLE_RATE * MEETING_MAX_SECONDS
    const val MIME = "audio/wav"
    const val ATTACHMENT_KIND = "audio"
    /** A full 10-minute note: 19.2 MB of samples plus the 44-byte header. */
    const val MAX_WAV_BYTES = Wav.HEADER_BYTES + MAX_SAMPLES * 2
}

/** Samples as read back from a WAV file, converted to mono floats in -1..1. */
class Pcm(val samples: FloatArray, val sampleRate: Int) {
    val seconds: Double get() = samples.size.toDouble() / sampleRate
}

/**
 * The canonical 44-byte RIFF/WAVE header around little-endian 16-bit PCM. Written and read in memory only: a voice note's samples go
 * from the microphone into a byte array, into the sealed inbox and then into an encrypted file, and are never written in the clear.
 */
object Wav {
    const val HEADER_BYTES = 44

    fun encode(pcm: ShortArray, sampleRate: Int = VoiceFormat.SAMPLE_RATE, count: Int = pcm.size): ByteArray {
        require(count in 0..pcm.size) { "count out of range" }
        val b = header(count, sampleRate)
        for (i in 0 until count) b.putShort(pcm[i])
        return b.array()
    }

    /**
     * The WAV of [count] samples held in [chunks] (as the recorder collects them), written straight into the one output array; each
     * chunk is zeroed as soon as it is copied, so the samples are never held in a second full-length array.
     */
    fun encode(chunks: MutableList<ShortArray>, count: Int, sampleRate: Int = VoiceFormat.SAMPLE_RATE): ByteArray {
        require(count >= 0 && count <= chunks.sumOf { it.size }) { "count out of range" }
        val b = header(count, sampleRate)
        var left = count
        for (i in chunks.indices) {
            val c = chunks[i]
            val n = minOf(left, c.size)
            for (j in 0 until n) b.putShort(c[j])
            left -= n
            c.fill(0)
            chunks[i] = EMPTY // let go of it now, not when the whole list goes
        }
        return b.array()
    }

    private val EMPTY = ShortArray(0)

    private fun header(count: Int, sampleRate: Int): ByteBuffer {
        val dataBytes = count * 2
        val b = ByteBuffer.allocate(HEADER_BYTES + dataBytes).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + dataBytes).put("WAVE".toByteArray(Charsets.US_ASCII))
        b.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
            .putShort(1) // PCM
            .putShort(1) // mono
            .putInt(sampleRate)
            .putInt(sampleRate * 2) // byte rate
            .putShort(2) // block align
            .putShort(16) // bits per sample
        b.put("data".toByteArray(Charsets.US_ASCII)).putInt(dataBytes)
        return b
    }

    /** Samples in a WAV this code wrote (mono, 16-bit, the canonical header). */
    fun sampleCount(wav: ByteArray): Int = ((wav.size - HEADER_BYTES) / 2).coerceAtLeast(0)

    /**
     * Reads 16-bit PCM (mono, or stereo averaged to mono). Chunks other than `fmt ` and `data` are skipped, so a file written by another
     * tool also reads. Throws [IllegalArgumentException] for anything else.
     */
    fun decode(bytes: ByteArray): Pcm {
        require(bytes.size >= 12 && tag(bytes, 0) == "RIFF" && tag(bytes, 8) == "WAVE") { "not a WAV file" }
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 0; var rate = 0; var bits = 0; var format = 0
        while (pos + 8 <= bytes.size) {
            val id = tag(bytes, pos)
            val len = b.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            when (id) {
                "fmt " -> {
                    require(len >= 16 && body + 16 <= bytes.size) { "short fmt chunk" }
                    format = b.getShort(body).toInt() and 0xffff
                    channels = b.getShort(body + 2).toInt()
                    rate = b.getInt(body + 4)
                    bits = b.getShort(body + 14).toInt()
                }
                "data" -> {
                    require(format == 1 && bits == 16 && channels in 1..2 && rate > 0) { "only 16-bit PCM is read (format $format, $bits bit, $channels channels)" }
                    val n = (minOf(len, (bytes.size - body).toLong()) / (2 * channels)).toInt()
                    val out = FloatArray(n)
                    for (i in 0 until n) {
                        var s = 0f
                        for (c in 0 until channels) s += b.getShort(body + (i * channels + c) * 2)
                        out[i] = s / channels / 32768f
                    }
                    return Pcm(out, rate)
                }
            }
            val next = body.toLong() + len + (len and 1) // chunks are padded to an even length
            if (next > bytes.size) break
            pos = next.toInt()
        }
        throw IllegalArgumentException("no data chunk")
    }

    /**
     * Duration in milliseconds from the chunk headers alone (nothing is decoded or copied), or null if it is not 16-bit PCM WAV. A data
     * chunk that claims more than the file holds counts only what is there.
     */
    fun durationMs(bytes: ByteArray): Long? {
        if (bytes.size < 12 || tag(bytes, 0) != "RIFF" || tag(bytes, 8) != "WAVE") return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        var channels = 0; var rate = 0; var bits = 0
        while (pos + 8 <= bytes.size) {
            val len = b.getInt(pos + 4).toLong() and 0xffffffffL
            val body = pos + 8
            when (tag(bytes, pos)) {
                "fmt " -> {
                    if (len < 16 || body + 16 > bytes.size) return null
                    channels = b.getShort(body + 2).toInt(); rate = b.getInt(body + 4); bits = b.getShort(body + 14).toInt()
                }
                "data" -> {
                    if (bits != 16 || channels !in 1..2 || rate <= 0) return null
                    val frames = minOf(len, (bytes.size - body).toLong()) / (2 * channels)
                    return frames * 1000L / rate
                }
            }
            val next = body.toLong() + len + (len and 1)
            if (next > bytes.size) break
            pos = next.toInt()
        }
        return null
    }

    private fun tag(bytes: ByteArray, at: Int) = String(bytes, at, 4, Charsets.US_ASCII)
}
