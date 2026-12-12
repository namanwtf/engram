package io.github.namanwtf.engram.core.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.FilterOutputStream
import java.io.IOException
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
 * chunk = AES-GCM(key = HKDF(fileKey, salt, "engram/stream/v1"), nonce = index(8, big endian) || 0 0 0 || lastFlag(1), aad = header || extra)
 * ```
 *
 * Every chunk is authenticated with its index and a flag saying whether it is the last, so reordering, dropping a chunk from the
 * middle, appending chunks and cutting the file short are all detected. The plaintext chunk is 64 KiB; an empty file is one empty
 * last chunk. Files are read and written as streams, so a long voice note never has to be held in memory. A caller may bind extra
 * bytes into every chunk ([aad]): the export file uses this to authenticate its own header. With no extra bytes the format is exactly
 * the one attachment files have always used.
 */
object StreamAead {
    private val MAGIC = byteArrayOf('E'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 'F'.code.toByte())
    private const val VERSION: Byte = 1
    private const val CHUNK_LOG2: Byte = 16
    const val CHUNK = 1 shl 16
    private const val SALT_LEN = 16
    private const val TAG = Aead.TAG_LEN
    const val HEADER_LEN = 4 + 1 + 1 + SALT_LEN

    fun encrypt(key: ByteArray, input: InputStream, output: OutputStream, aad: ByteArray = ByteArray(0)) {
        val w = Writer(key, output, aad)
        val buf = ByteArray(CHUNK)
        try {
            while (true) { val n = input.read(buf); if (n < 0) break; w.write(buf, 0, n) }
            w.finish()
            output.flush()
        } finally { buf.fill(0); w.wipe() } // the plaintext of the last chunks
    }

    /** The size of the encrypted form of [plaintextLength] bytes: the header and a tag per chunk (an empty input is one empty chunk). */
    fun sealedSize(plaintextLength: Long): Long {
        require(plaintextLength >= 0)
        val chunks = maxOf(1L, (plaintextLength + CHUNK - 1) / CHUNK)
        return HEADER_LEN + plaintextLength + chunks * TAG
    }

    /** Throws [CryptoException] when the data is damaged, cut short or not for this key. */
    fun decrypt(key: ByteArray, input: InputStream, output: OutputStream, aad: ByteArray = ByteArray(0)) {
        val plain = decryptingStream(key, input, aad)
        val buf = ByteArray(CHUNK)
        try {
            while (true) { val n = plain.read(buf); if (n < 0) break; output.write(buf, 0, n) }
        } catch (e: StreamDamaged) {
            throw e.crypto
        } finally { buf.fill(0); (plain as DecryptingInput).wipe() } // zeroed even when the write fails
        output.flush()
    }

    fun encrypt(key: ByteArray, data: ByteArray): ByteArray =
        ByteArrayOutputStream(data.size + 64).also { encrypt(key, ByteArrayInputStream(data), it) }.toByteArray()

    fun decrypt(key: ByteArray, data: ByteArray): ByteArray =
        ByteArrayOutputStream(data.size).also { decrypt(key, ByteArrayInputStream(data), it) }.toByteArray()

    /** Ciphertext of [plain], produced as it is read (pull): at most two chunks are held at a time. */
    fun encryptingStream(key: ByteArray, plain: InputStream, aad: ByteArray = ByteArray(0)): InputStream = EncryptingInput(key, plain, aad)

    /**
     * Plaintext of [cipher], produced as it is read. Each chunk is released only after it has been authenticated; the end of the
     * plaintext (-1) is reported only after the last chunk, flagged as last, has been authenticated, so a reader that reaches the end
     * knows nothing was cut off. Damage throws [CryptoException] (wrapped in an [IOException] subclass, [StreamDamaged]).
     */
    fun decryptingStream(key: ByteArray, cipher: InputStream, aad: ByteArray = ByteArray(0)): InputStream = DecryptingInput(key, cipher, aad)

    /** An [IOException] that carries the [CryptoException] behind it, so stream code can pass it through `InputStream.read`. */
    class StreamDamaged(val crypto: CryptoException) : IOException(crypto.message, crypto)

    /**
     * Push side: write plaintext, ciphertext goes to [out]. The last chunk is only known at [finish] (or [close], which also closes
     * [out]), so one full chunk is held back until more data or the end arrives.
     */
    class Writer(key: ByteArray, private val out: OutputStream, extra: ByteArray = ByteArray(0)) : FilterOutputStream(out) {
        private val header: ByteArray
        private val aad: ByteArray
        private val keySpec: SecretKeySpec
        private val buf = ByteArray(CHUNK)
        private var len = 0
        private var index = 0L
        private var finished = false

        init {
            require(key.size == Aead.KEY_LEN) { "key must be 32 bytes" }
            val salt = Aead.randomBytes(SALT_LEN)
            header = MAGIC + byteArrayOf(VERSION, CHUNK_LOG2) + salt
            aad = header + extra
            keySpec = chunkKey(key, salt)
            out.write(header)
        }

        override fun write(b: Int) { write(byteArrayOf(b.toByte()), 0, 1) }

        override fun write(b: ByteArray, off: Int, n: Int) {
            check(!finished) { "stream is finished" }
            var o = off; var left = n
            while (left > 0) {
                // a full buffer is sealed as "not last" only once we know more data follows it
                if (len == CHUNK) { out.write(sealChunk(keySpec, aad, index++, false, buf, len)); len = 0 }
                val k = minOf(left, CHUNK - len)
                System.arraycopy(b, o, buf, len, k)
                len += k; o += k; left -= k
            }
        }

        /** Seals the held-back data as the last chunk. Does not close [out]. */
        fun finish() {
            if (finished) return
            finished = true
            out.write(sealChunk(keySpec, aad, index, true, buf, len))
            buf.fill(0)
            out.flush()
        }

        override fun flush() { out.flush() }

        /** Zeroes the held-back plaintext (also when the stream fails before [finish]). */
        fun wipe() { buf.fill(0) }

        override fun close() { try { finish() } finally { wipe(); out.close() } }
    }

    private class EncryptingInput(key: ByteArray, private val plain: InputStream, extra: ByteArray) : InputStream() {
        private val header: ByteArray
        private val aad: ByteArray
        private val keySpec: SecretKeySpec
        private var current = ByteArray(CHUNK)
        private var currentLen: Int
        private var next = ByteArray(CHUNK)
        private var index = 0L
        private var done = false
        private var out: ByteArray
        private var pos = 0

        init {
            require(key.size == Aead.KEY_LEN) { "key must be 32 bytes" }
            val salt = Aead.randomBytes(SALT_LEN)
            header = MAGIC + byteArrayOf(VERSION, CHUNK_LOG2) + salt
            aad = header + extra
            keySpec = chunkKey(key, salt)
            currentLen = readFully(plain, current)
            out = header
        }

        private fun refill(): Boolean {
            if (done) return false
            val nextLen = if (currentLen == CHUNK) readFully(plain, next) else 0
            val last = nextLen == 0
            out = sealChunk(keySpec, aad, index++, last, current, currentLen)
            pos = 0
            if (last) { done = true; current.fill(0); next.fill(0) } else {
                val t = current; current = next; next = t; currentLen = nextLen
            }
            return true
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, n: Int): Int {
            if (n == 0) return 0
            while (pos >= out.size) if (!refill()) return -1
            val k = minOf(n, out.size - pos)
            System.arraycopy(out, pos, b, off, k)
            pos += k
            return k
        }

        override fun close() { current.fill(0); next.fill(0); plain.close() }
    }

    private class DecryptingInput(private val key: ByteArray, private val cipher: InputStream, private val extra: ByteArray) : InputStream() {
        private var started = false
        private lateinit var aad: ByteArray
        private lateinit var keySpec: SecretKeySpec
        private var current = ByteArray(CHUNK + TAG)
        private var currentLen = 0
        private var next = ByteArray(CHUNK + TAG)
        private var index = 0L
        private var done = false
        private var out = ByteArray(0)
        private var pos = 0

        init { require(key.size == Aead.KEY_LEN) { "key must be 32 bytes" } }

        private fun start() {
            started = true
            val header = ByteArray(HEADER_LEN)
            try { readExactly(cipher, header) } catch (e: EOFException) { throw StreamDamaged(CryptoException("not an Engram file", e)) }
            if (!header.copyOfRange(0, 4).contentEquals(MAGIC) || header[4] != VERSION || header[5] != CHUNK_LOG2) {
                throw StreamDamaged(CryptoException("not an Engram file"))
            }
            val salt = header.copyOfRange(6, HEADER_LEN)
            aad = header + extra
            keySpec = chunkKey(key, salt)
            currentLen = readFully(cipher, current)
            if (currentLen == 0) throw StreamDamaged(CryptoException("file is truncated"))
        }

        private fun refill(): Boolean {
            if (!started) start()
            if (done) return false
            val nextLen = if (currentLen == CHUNK + TAG) readFully(cipher, next) else 0
            val last = nextLen == 0
            out.fill(0) // the plaintext already handed out
            out = try { openChunk(keySpec, aad, index++, last, current, currentLen) } catch (e: CryptoException) { throw StreamDamaged(e) }
            pos = 0
            if (last) done = true else { val t = current; current = next; next = t; currentLen = nextLen }
            return true
        }

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, n: Int): Int {
            if (n == 0) return 0
            while (pos >= out.size) if (!refill()) return -1
            val k = minOf(n, out.size - pos)
            System.arraycopy(out, pos, b, off, k)
            pos += k
            return k
        }

        fun wipe() { out.fill(0) }

        override fun close() { wipe(); cipher.close() }
    }

    /** The per-file AES key. The derived bytes are zeroed once the key spec holds its own copy. */
    private fun chunkKey(key: ByteArray, salt: ByteArray): SecretKeySpec {
        val k = Hkdf.derive(key, salt, "engram/stream/v1")
        try { return SecretKeySpec(k, "AES") } finally { k.fill(0) }
    }

    private fun nonce(index: Long, last: Boolean): ByteArray {
        val n = ByteArray(Aead.NONCE_LEN)
        for (i in 0 until 8) n[i] = (index ushr (56 - 8 * i)).toByte()
        n[11] = if (last) 1 else 0
        return n
    }

    private fun sealChunk(key: SecretKeySpec, aad: ByteArray, index: Long, last: Boolean, buf: ByteArray, len: Int): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG * 8, nonce(index, last)))
        c.updateAAD(aad)
        return c.doFinal(buf, 0, len)
    }

    private fun openChunk(key: SecretKeySpec, aad: ByteArray, index: Long, last: Boolean, buf: ByteArray, len: Int): ByteArray {
        if (len < TAG) throw CryptoException("file is truncated")
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, nonce(index, last)))
            c.updateAAD(aad)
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
