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

    /** The read classes from the least to the most private: general, personal, sensitive. */
    val readLadder = listOf(READ_GENERAL, READ_PERSONAL, READ_SENSITIVE)

    fun readFor(s: Sensitivity) = when (s) { Sensitivity.GENERAL -> READ_GENERAL; Sensitivity.PERSONAL -> READ_PERSONAL; Sensitivity.SENSITIVE -> READ_SENSITIVE }

    /** [c] and every read class below it: what approving [c] writes (approving "sensitive" also approves "personal" and "general"). */
    fun withLower(c: String): List<String> = readLadder.indexOf(c).let { if (it < 0) listOf(c) else readLadder.take(it + 1) }

    /** [c] and every read class above it: what revoking or refusing [c] takes away (turning "general" off turns "personal" and "sensitive" off). */
    fun withHigher(c: String): List<String> = readLadder.indexOf(c).let { if (it < 0) listOf(c) else readLadder.drop(it) }
}

/** One entry of the pinned allowlist (`config/cosmos-trust.json`, fingerprints filled in at build time). */
data class PinnedApp(val name: String, val packageName: String, val certSha256: Set<String>, val classes: Set<String>)

/** A package that shares the caller's UID and the SHA-256 digests (lower-case hex, no colons) of its signing certificates. */
data class CallerPackage(val packageName: String, val certSha256: Set<String>)

/** Who is calling, as established by the Android layer from `Binder.getCallingUid()` and the PackageManager. */
data class Caller(val uid: Int, val packages: List<CallerPackage>) {
    /** The package used in the audit log and in consents: the first by name (a UID normally has one package). */
    val label: String get() = packages.minOfOrNull { it.packageName } ?: "uid:$uid"
}

/** Builds a [Caller] from what the PackageManager says, failing closed. */
object CallerResolver {
    /**
     * [certsOf] returns the signing certificate digests of a package, or null when they cannot be read. If the UID has no package, or
     * the certificates of any one of its packages cannot be read or are empty, the caller is unidentified (no packages): a package whose
     * lookup failed must never be left out of the check while the others pass.
     */
    fun resolve(uid: Int, packageNames: List<String>?, certsOf: (String) -> Set<String>?): Caller {
        val names = packageNames.orEmpty().distinct().sorted()
        if (names.isEmpty()) return Caller(uid, emptyList())
        val packages = ArrayList<CallerPackage>(names.size)
        for (n in names) {
            val certs = try { certsOf(n) } catch (_: Exception) { null }
            if (certs.isNullOrEmpty()) return Caller(uid, emptyList())
            packages += CallerPackage(n, certs)
        }
        return Caller(uid, packages)
    }
}

object Fingerprint {
    /** "AA:BB:..." or "aabb..." -> "aabb..."; null if it is not 64 hex digits. */
    fun normalize(s: String?): String? {
        val x = s?.filter { it != ':' && !it.isWhitespace() }?.lowercase() ?: return null
        return x.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** A valid digest in two lines of eight groups of four digits, for the approval screen (the whole digest, nothing cut). Empty if invalid. */
    fun twoLines(s: String?): List<String> {
        val x = normalize(s) ?: return emptyList()
        return x.chunked(32).map { it.chunked(4).joinToString(" ") }
    }
}

/** What the pinned allowlist says about one package and its certificates. */
sealed interface PinnedStanding {
    /** The package is on the list and signed with a pinned key. */
    data class Genuine(val app: PinnedApp) : PinnedStanding
    /** The package has the name of a pinned app, which has pinned keys, but it is not signed with one of them: not the real app. */
    data class Impersonator(val app: PinnedApp) : PinnedStanding
    /** Not on the list (or on it without any fingerprint, so there is nothing to compare with): an ordinary app the user may approve. */
    data object Other : PinnedStanding
}

/**
 * The pinned allowlist. A caller is pinned only when every package that shares its UID is on the list and every signing certificate of
 * that package is one of the pinned fingerprints (an entry may list two, for a key rotation). A list entry with no usable fingerprint
 * (a build without the repository variable) never matches. Callers that share a UID with several packages get what all of the matched
 * entries have in common (the intersection of their classes), never more than the weakest of them.
 */
class TrustPolicy(private val pinned: List<PinnedApp>) {
    fun pinnedEntry(caller: Caller): PinnedApp? {
        if (caller.packages.isEmpty()) return null
        val entries = caller.packages.map { p -> (standing(p.packageName, p.certSha256) as? PinnedStanding.Genuine)?.app ?: return null }
        if (entries.size == 1) return entries[0]
        return PinnedApp(
            name = entries.joinToString("+") { it.name }, packageName = entries.minOf { it.packageName },
            certSha256 = entries.flatMapTo(HashSet()) { it.certSha256 }, classes = entries.map { it.classes }.reduce { a, b -> a intersect b },
        )
    }

    /** Is this package, signed with these certificates, the app the allowlist names? Used by the approval screen to refuse an impersonator. */
    fun standing(packageName: String, certs: Set<String>): PinnedStanding {
        val named = pinned.filter { it.packageName == packageName }
        if (named.isEmpty()) return PinnedStanding.Other
        named.firstOrNull { it.certSha256.isNotEmpty() && certs.isNotEmpty() && it.certSha256.containsAll(certs) }?.let { return PinnedStanding.Genuine(it) }
        return named.firstOrNull { it.certSha256.isNotEmpty() }?.let { PinnedStanding.Impersonator(it) } ?: PinnedStanding.Other
    }
}

/** What a caller may do right now. */
data class Grants(val pinned: PinnedApp?, val classes: Set<String>, val revoked: Set<String>) {
    fun has(c: String) = c in classes

    /**
     * The one read rule, used by search, get, open, forget, cards and the attachment file: an item of sensitivity [s] may be read exactly
     * when the class for [s] is granted. Classes are granted one by one; approving one writes the classes below it too (see [LinkConsents]),
     * so no rule has to guess a hierarchy.
     */
    fun canRead(s: Sensitivity) = has(DataClass.readFor(s))

    /** Every sensitivity the caller may read (what a search or a list is filtered to). */
    val readable: Set<Sensitivity> get() = Sensitivity.entries.filterTo(LinkedHashSet()) { canRead(it) }
}

/** What the user approved for other apps, per package and data class (a screen in Engram; revocable in the Privacy screen). */
class LinkConsents(private val db: io.github.namanwtf.engram.core.db.SqlDb, private val now: () -> Long) {
    data class Entry(val packageName: String, val dataClass: String, val grantedAt: Long, val revokedAt: Long?, val certSha256: String = "")

    /**
     * The user allows [dataClass]. A read class is stored together with the read classes below it, each as its own row (allowing
     * "sensitive" also allows "personal" and "general"), so what an app may read is always the exact set of rows that are on.
     */
    fun grant(pkg: String, certSha256: String, dataClass: String) {
        require(dataClass in DataClass.all) { "unknown data class" }
        for (c in DataClass.withLower(dataClass)) {
            db.execute(
                "INSERT INTO link_consents(package, cert_sha256, data_class, granted_at, revoked_at) VALUES(?,?,?,?,NULL) " +
                    "ON CONFLICT(package, data_class) DO UPDATE SET cert_sha256 = excluded.cert_sha256, granted_at = excluded.granted_at, revoked_at = NULL",
                listOf(pkg, certSha256, c, now()),
            )
        }
    }

    /** The user turns [dataClass] off. A read class goes together with the read classes above it (turning "general" off turns "personal" and "sensitive" off). */
    fun revoke(pkg: String, dataClass: String) {
        val classes = DataClass.withHigher(dataClass)
        db.execute("UPDATE link_consents SET revoked_at = ? WHERE package = ? AND revoked_at IS NULL AND data_class IN (${classes.joinToString(",") { "?" }})", listOf(now(), pkg) + classes)
    }

    fun revokeAll(pkg: String) { db.execute("UPDATE link_consents SET revoked_at = ? WHERE package = ? AND revoked_at IS NULL", listOf(now(), pkg)) }

    /** A user "not now" is stored as a revoked entry, so the app is not asked again until the user re-enables it in the Privacy screen. */
    fun deny(pkg: String, certSha256: String, dataClass: String) {
        for (c in DataClass.withHigher(dataClass)) {
            db.execute(
                "INSERT INTO link_consents(package, cert_sha256, data_class, granted_at, revoked_at) VALUES(?,?,?,?,?) " +
                    "ON CONFLICT(package, data_class) DO UPDATE SET revoked_at = excluded.revoked_at, cert_sha256 = excluded.cert_sha256",
                listOf(pkg, certSha256, c, now(), now()),
            )
        }
    }

    /** Grants stored for this package whose certificate is one the package signs with now (a reinstall with another key loses them). */
    fun granted(pkg: String, certs: Set<String>): Set<String> =
        db.query("SELECT data_class, cert_sha256 FROM link_consents WHERE package = ? AND revoked_at IS NULL", listOf(pkg)) { it.getString(0) to it.getString(1) }
            .filter { it.second in certs }.map { it.first }.toSet()

    fun denied(pkg: String): Set<String> =
        db.query("SELECT data_class FROM link_consents WHERE package = ? AND revoked_at IS NOT NULL", listOf(pkg)) { it.getString(0) }.toSet()

    fun list(): List<Entry> =
        db.query("SELECT package, data_class, granted_at, revoked_at, cert_sha256 FROM link_consents ORDER BY package, data_class") { Entry(it.getString(0), it.getString(1), it.getLong(2), it.getLongOrNull(3), it.getString(4)) }
}
