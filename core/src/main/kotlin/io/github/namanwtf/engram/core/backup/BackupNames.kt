package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.export.ExportFormat
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Names of automatic backups (D132): `engram-backup-<set>-<UTC time>[-n].engram`, and `.partial` instead of `.engram` while one is
 * written. The set is 8 random hex digits kept by the app, so the backups of this memory are told apart from those another phone (or
 * this phone before a restore) left in the same folder: rotation and "delete old backups" only touch their own set. The time is
 * UTC with a fixed width, so names sort in the order they were made; `-n` only appears when two backups fall in the same second.
 */
object BackupNames {
    const val PREFIX = "engram-backup-"
    const val FINAL = "." + ExportFormat.FILE_EXTENSION
    const val PARTIAL = ".partial"

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
    private val NAME = Regex("""^engram-backup-([0-9a-f]{8})-([0-9]{8}T[0-9]{6}Z)(?:-([0-9]{1,3}))?\.(engram|partial)$""")
    private val SET = Regex("^[0-9a-f]{8}$")

    data class Parsed(val set: String, val at: Long, val n: Int, val partial: Boolean)

    fun newSetId(random: SecureRandom = SecureRandom()): String = ByteArray(4).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    fun isSetId(s: String?): Boolean = s != null && SET.matches(s)

    /** The name without its ending, for a backup made at [at] (milliseconds); [n] above 1 tells apart two in the same second. */
    fun base(set: String, at: Long, n: Int = 1): String {
        require(isSetId(set)) { "not a set id" }
        return PREFIX + set + "-" + STAMP.format(Instant.ofEpochMilli(at)) + if (n > 1) "-$n" else ""
    }

    fun parse(name: String): Parsed? {
        val m = NAME.matchEntire(name) ?: return null
        val at = runCatching { java.time.LocalDateTime.parse(m.groupValues[2], DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrNull() ?: return null
        val n = m.groupValues[3].ifEmpty { "1" }.toInt()
        return Parsed(m.groupValues[1], at, n, m.groupValues[4] == "partial")
    }
}
