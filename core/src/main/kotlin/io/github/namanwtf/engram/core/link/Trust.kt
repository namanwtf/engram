package io.github.namanwtf.engram.core.link

import io.github.namanwtf.engram.core.model.Sensitivity

/** The data classes an app can be allowed. */
object DataClass {
    const val READ_GENERAL = "memory.read.general"
    const val READ_PERSONAL = "memory.read.personal"
    const val READ_SENSITIVE = "memory.read.sensitive"
    const val WRITE = "memory.write"
    const val CARDS = "cards"
    val all = listOf(READ_GENERAL, READ_PERSONAL, READ_SENSITIVE, WRITE, CARDS)

    fun readFor(s: Sensitivity) = when (s) { Sensitivity.GENERAL -> READ_GENERAL; Sensitivity.PERSONAL -> READ_PERSONAL; Sensitivity.SENSITIVE -> READ_SENSITIVE }
}

/** One entry of the pinned allowlist (`config/cosmos-trust.json`, fingerprints filled in at build time). */
data class PinnedApp(val name: String, val packageName: String, val certSha256: Set<String>, val classes: Set<String>)

/** A package that shares the caller's UID and the SHA-256 digests (lower-case hex, no colons) of its signing certificates. */
data class CallerPackage(val packageName: String, val certSha256: Set<String>)

/** Who is calling, as established by the Android layer from `Binder.getCallingUid()` and the PackageManager. */
data class Caller(val uid: Int, val packages: List<CallerPackage>) {
    /** The package used in the audit log and in consents: the first one (a UID normally has one). */
    val label: String get() = packages.firstOrNull()?.packageName ?: "uid:$uid"
}

object Fingerprint {
    /** "AA:BB:..." or "aabb..." -> "aabb..."; null if it is not 64 hex digits. */
    fun normalize(s: String?): String? {
        val x = s?.filter { it != ':' && !it.isWhitespace() }?.lowercase() ?: return null
        return x.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }
}

/**
 * The pinned allowlist. A caller is pinned only when every package that shares its UID is on the list and every signing certificate of
 * that package is one of the pinned fingerprints. A list entry with no usable fingerprint (a build without the repository variable)
 * never matches.
 */
class TrustPolicy(private val pinned: List<PinnedApp>) {
    fun pinnedEntry(caller: Caller): PinnedApp? {
        if (caller.packages.isEmpty()) return null
        var found: PinnedApp? = null
        for (p in caller.packages) {
            val e = pinned.firstOrNull { it.packageName == p.packageName && it.certSha256.isNotEmpty() && p.certSha256.isNotEmpty() && it.certSha256.containsAll(p.certSha256) } ?: return null
            if (found == null) found = e
        }
        return found
    }
}

/** What a caller may do right now. */
data class Grants(val pinned: PinnedApp?, val classes: Set<String>, val revoked: Set<String>) {
    fun has(c: String) = c in classes
    /** The most sensitive data the caller may read. */
    val maxRead: Sensitivity? get() = when {
        DataClass.READ_SENSITIVE in classes -> Sensitivity.SENSITIVE
        DataClass.READ_PERSONAL in classes -> Sensitivity.PERSONAL
        DataClass.READ_GENERAL in classes -> Sensitivity.GENERAL
        else -> null
    }
}

/** What the user approved for other apps, per package and data class (a screen in Engram; revocable in the Privacy screen). */
class LinkConsents(private val db: io.github.namanwtf.engram.core.db.SqlDb, private val now: () -> Long) {
    data class Entry(val packageName: String, val dataClass: String, val grantedAt: Long, val revokedAt: Long?)

    fun grant(pkg: String, certSha256: String, dataClass: String) {
        require(dataClass in DataClass.all) { "unknown data class" }
        db.execute(
            "INSERT INTO link_consents(package, cert_sha256, data_class, granted_at, revoked_at) VALUES(?,?,?,?,NULL) " +
                "ON CONFLICT(package, data_class) DO UPDATE SET cert_sha256 = excluded.cert_sha256, granted_at = excluded.granted_at, revoked_at = NULL",
            listOf(pkg, certSha256, dataClass, now()),
        )
    }

    fun revoke(pkg: String, dataClass: String) { db.execute("UPDATE link_consents SET revoked_at = ? WHERE package = ? AND data_class = ?", listOf(now(), pkg, dataClass)) }

    fun revokeAll(pkg: String) { db.execute("UPDATE link_consents SET revoked_at = ? WHERE package = ? AND revoked_at IS NULL", listOf(now(), pkg)) }

    /** A user "not now" is stored as a revoked entry, so the app is not asked again until the user re-enables it in the Privacy screen. */
    fun deny(pkg: String, certSha256: String, dataClass: String) {
        db.execute(
            "INSERT INTO link_consents(package, cert_sha256, data_class, granted_at, revoked_at) VALUES(?,?,?,?,?) " +
                "ON CONFLICT(package, data_class) DO UPDATE SET revoked_at = excluded.revoked_at, cert_sha256 = excluded.cert_sha256",
            listOf(pkg, certSha256, dataClass, now(), now()),
        )
    }

    /** Grants stored for this package whose certificate is one the package signs with now (a reinstall with another key loses them). */
    fun granted(pkg: String, certs: Set<String>): Set<String> =
        db.query("SELECT data_class, cert_sha256 FROM link_consents WHERE package = ? AND revoked_at IS NULL", listOf(pkg)) { it.getString(0) to it.getString(1) }
            .filter { it.second in certs }.map { it.first }.toSet()

    fun denied(pkg: String): Set<String> =
        db.query("SELECT data_class FROM link_consents WHERE package = ? AND revoked_at IS NOT NULL", listOf(pkg)) { it.getString(0) }.toSet()

    fun list(): List<Entry> =
        db.query("SELECT package, data_class, granted_at, revoked_at FROM link_consents ORDER BY package, data_class") { Entry(it.getString(0), it.getString(1), it.getLong(2), it.getLongOrNull(3)) }
}
