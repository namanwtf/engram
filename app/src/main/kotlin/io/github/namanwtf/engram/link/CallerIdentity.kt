package io.github.namanwtf.engram.link

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import io.github.namanwtf.engram.core.link.Caller
import io.github.namanwtf.engram.core.link.CallerResolver
import java.security.MessageDigest

/**
 * Turns a binder caller's UID into the packages and signing-certificate digests that belong to it, straight from the PackageManager.
 * It fails closed: when any package of the UID cannot be read (including one that package visibility hides), the caller is unidentified.
 */
object CallerIdentity {
    fun of(context: Context, uid: Int): Caller {
        val pm = context.packageManager
        return CallerResolver.resolve(uid, pm.getPackagesForUid(uid)?.toList()) { name -> certs(pm, name) }
    }

    /** SHA-256 (lower-case hex) of the certificates the package is signed with right now (not the old ones of a key rotation). Null if it cannot be read. */
    @Suppress("DEPRECATION")
    fun certs(pm: PackageManager, name: String): Set<String>? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            val info: PackageInfo = pm.getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES)
            val si = info.signingInfo
            val sigs = when {
                si == null -> emptyArray()
                si.hasMultipleSigners() -> si.apkContentsSigners
                else -> si.signingCertificateHistory?.lastOrNull()?.let { arrayOf(it) } ?: emptyArray()
            }
            sigs.map { sha256(it.toByteArray()) }.toSet()
        } else {
            val info = pm.getPackageInfo(name, PackageManager.GET_SIGNATURES)
            info.signatures.orEmpty().map { sha256(it.toByteArray()) }.toSet()
        }
    } catch (_: PackageManager.NameNotFoundException) { null }

    fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
