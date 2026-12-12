package io.github.namanwtf.engram.vault

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec

/**
 * Wraps the master key with an AES-256-GCM key that lives in the Android Keystore (StrongBox when the phone has it, else the TEE) and
 * cannot be exported. In the standard lock mode the key is device-bound only; the app-level lock is Engram's (docs/threat-model.md).
 */
class KeystoreWrapper(private val alias: String = ALIAS) {
    private val ks: KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun hasKey(): Boolean = ks.containsAlias(alias)

    fun ensureKey() {
        if (hasKey()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try { generate(strongBox = true); return } catch (_: StrongBoxUnavailableException) { /* fall through to the TEE */ }
            catch (_: java.security.ProviderException) { /* some phones report StrongBox trouble this way */ }
        }
        generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .apply { if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setIsStrongBoxBacked(true) }
            .build()
        javax.crypto.KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    fun wrap(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return byteArrayOf(c.iv.size.toByte()) + c.iv + c.doFinal(plain)
    }

    fun unwrap(wrapped: ByteArray): ByteArray {
        val ivLen = wrapped[0].toInt()
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, wrapped, 1, ivLen))
        return c.doFinal(wrapped, 1 + ivLen, wrapped.size - 1 - ivLen)
    }

    /** Where the key lives, for the Privacy screen: "StrongBox", "secure hardware (TEE)" or "software". */
    fun protection(): String {
        if (!hasKey()) return "none"
        return try {
            val key = key()
            val info = SecretKeyFactory.getInstance(key.algorithm, "AndroidKeyStore").getKeySpec(key, KeyInfo::class.java) as KeyInfo
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX -> "StrongBox"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT -> "secure hardware (TEE)"
                Build.VERSION.SDK_INT < Build.VERSION_CODES.S && info.isInsideSecureHardware -> "secure hardware"
                else -> "software only"
            }
        } catch (_: Exception) { "unknown" }
    }

    fun delete() { if (hasKey()) ks.deleteEntry(alias) }

    private fun key(): SecretKey = ks.getKey(alias, null) as SecretKey

    companion object { const val ALIAS = "engram.wrap.v1" }
}
