package io.github.namanwtf.engram.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Chunked AES-256-GCM for files (a STREAM construction).
 *
 * ```
 * "ENGF" | version 1 | chunk size log2 (16) | salt (16) | chunk 0 | chunk 1 | ... | last chunk
 * chunk = AES-GCM(key = HKDF(fileKey, salt, "engram/stream/v1"), nonce = index(8, big endian) || 0 0 0 || lastFlag(1), aad = header)
 * ```
 *
 * Every chunk is authenticated with its index and a flag saying whether it is the last, so reordering, dropping a chunk from the
 * middle, appending chunks and cutting the file short are all detected. The plaintext chunk is 64 KiB; an empty file is one empty
 * last chunk. Files are read and written as streams, so a long voice note never has to be held in memory.
 */
object StreamAead {
    private val MAGIC = byteArrayOf('E'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 'F'.code.toByte())
    private const val VERSION: Byte = 1
    private const val CHUNK_LOG2: Byte = 16
    const val CHUNK = 1 shl 16
    private const val SALT_LEN = 16
    private const val TAG = Aead.TAG_LEN
    private const val HEADER_LEN = 4 + 1 + 1 + SALT_LEN

    fun encrypt(key: ByteArray, input: InputStream, output: OutputStream) {
        require(key.size == Aead.KEY_LEN) { "key must be 32 bytes" }
        val salt = Aead.randomBytes(SALT_LEN)
        val header = MAGIC + byteArrayOf(VERSION, CHUNK_LOG2) + salt
        output.write(header)
        val chunkKey = Hkdf.derive(key, salt, "engram/stream/v1")
        val keySpec = SecretKeySpec(chunkKey, "AES")
        val current = ByteArray(CHUNK)
        val next = ByteArray(CHUNK)
        try {
            var currentLen = readFully(input, current)
            var index = 0L
            while (true) {
                // look one chunk ahead: the chunk is the last one when nothing follows it
                val nextLen = if (currentLen == CHUNK) readFully(input, next) else 0
                val last = nextLen == 0
                output.write(sealChunk(keySpec, header, index, last, current, currentLen))
                if (last) break
                System.arraycopy(next, 0, current, 0, nextLen)
                currentLen = nextLen
                index++
            }
            output.flush()
        } finally {
            current.fill(0); next.fill(0); chunkKey.fill(0) // the plaintext of the last chunks
        }
    }

    /** The size of the encrypted form of [plaintextLength] bytes: the header and a tag per chunk (an empty input is one empty chunk). */
    fun sealedSize(plaintextLength: Long): Long {
        require(plaintextLength >= 0)
        val chunks = maxOf(1L, (plaintextLength + CHUNK - 1) / CHUNK)
        return HEADER_LEN + plaintextLength + chunks * TAG
    }

    fun decrypt(key: ByteArray, input: InputStream, output: OutputStream) {
        require(key.size == Aead.KEY_LEN) { "key must be 32 bytes" }
        val header = ByteArray(HEADER_LEN)
        try {
            readExactly(input, header)
        } catch (e: EOFException) {
            throw CryptoException("not an Engram file", e)
        }
        if (!header.copyOfRange(0, 4).contentEquals(MAGIC) || header[4] != VERSION || header[5] != CHUNK_LOG2) {
            throw CryptoException("not an Engram file")
        }
        val salt = header.copyOfRange(6, HEADER_LEN)
        val keySpec = SecretKeySpec(Hkdf.derive(key, salt, "engram/stream/v1"), "AES")
        var current = ByteArray(CHUNK + TAG)
        var currentLen = readFully(input, current)
        if (currentLen == 0) throw CryptoException("file is truncated")
        var index = 0L
        val next = ByteArray(CHUNK + TAG)
        while (true) {
            val nextLen = if (currentLen == CHUNK + TAG) readFully(input, next) else 0
            val last = nextLen == 0
            val plain = openChunk(keySpec, header, index, last, current, currentLen)
            try { output.write(plain) } finally { plain.fill(0) } // zeroed even when the write fails
            if (last) break
            System.arraycopy(next, 0, current, 0, nextLen)
            currentLen = nextLen
            index++
        }
        output.flush()
    }

    fun encrypt(key: ByteArray, data: ByteArray): ByteArray =
        ByteArrayOutputStream(data.size + 64).also { encrypt(key, ByteArrayInputStream(data), it) }.toByteArray()

    fun decrypt(key: ByteArray, data: ByteArray): ByteArray =
        ByteArrayOutputStream(data.size).also { decrypt(key, ByteArrayInputStream(data), it) }.toByteArray()

    private fun nonce(index: Long, last: Boolean): ByteArray {
        val n = ByteArray(Aead.NONCE_LEN)
        for (i in 0 until 8) n[i] = (index ushr (56 - 8 * i)).toByte()
        n[11] = if (last) 1 else 0
        return n
    }

    private fun sealChunk(key: SecretKeySpec, header: ByteArray, index: Long, last: Boolean, buf: ByteArray, len: Int): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG * 8, nonce(index, last)))
        c.updateAAD(header)
        return c.doFinal(buf, 0, len)
    }

    private fun openChunk(key: SecretKeySpec, header: ByteArray, index: Long, last: Boolean, buf: ByteArray, len: Int): ByteArray {
        if (len < TAG) throw CryptoException("file is truncated")
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, nonce(index, last)))
            c.updateAAD(header)
            return c.doFinal(buf, 0, len)
        } catch (e: GeneralSecurityException) {
            throw CryptoException("authentication failed", e)
        }
    }

    /** Reads until [buf] is full or the stream ends; returns the number of bytes read. */
    private fun readFully(input: InputStream, buf: ByteArray): Int {
        var n = 0
        while (n < buf.size) {
            val r = input.read(buf, n, buf.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    private fun readExactly(input: InputStream, buf: ByteArray) {
        if (readFully(input, buf) != buf.size) throw EOFException()
    }
}
