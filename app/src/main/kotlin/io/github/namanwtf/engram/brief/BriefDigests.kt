package io.github.namanwtf.engram.brief

import android.content.Context
import io.github.namanwtf.engram.core.brief.DigestSealer
import io.github.namanwtf.engram.core.brief.SealedDigestFile
import io.github.namanwtf.engram.vault.KeystoreWrapper
import java.io.File

/**
 * The sealed digest (D161): one file, `files/brief/digest.sealed`, outside the vault, the backups' allowlist and every export, sealed
 * with its own Keystore key. The key needs no unlock of Engram (the alarm reads it while Engram is locked), but Android only lets
 * Engram itself use it.
 */
object BriefDigests {
    const val KEY_ALIAS = "engram.brief.v1"
    const val PATH = "brief/digest.sealed"

    @Volatile private var file: SealedDigestFile? = null

    /** One instance per process, so reads and writes of the file are never interleaved. */
    fun of(context: Context): SealedDigestFile = file ?: synchronized(this) {
        file ?: SealedDigestFile(File(context.applicationContext.filesDir, PATH), KeystoreSealer()).also { file = it }
    }

    private class KeystoreSealer : DigestSealer {
        private val keys = KeystoreWrapper(KEY_ALIAS)
        override fun seal(plain: ByteArray): ByteArray { keys.ensureKey(); return keys.wrap(plain) }
        override fun open(sealed: ByteArray): ByteArray = keys.unwrap(sealed)
        override fun destroyKey() = keys.delete()
    }
}
