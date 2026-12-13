package io.github.namanwtf.engram.backup

import android.annotation.SuppressLint
import android.content.Context
import io.github.namanwtf.engram.core.backup.AutoBackup
import io.github.namanwtf.engram.core.backup.BackupLedger
import io.github.namanwtf.engram.core.backup.BackupNames
import io.github.namanwtf.engram.core.backup.BackupSchedule
import io.github.namanwtf.engram.core.db.Schema

/**
 * What Engram keeps about automatic backups, outside the encrypted memory, in a preferences file of its own (`engram_backup`, D136):
 * the folder's address, the last good backup (name, time, size, how long it took), why the last try failed (a word), how many to keep,
 * the set id that names this memory's backups, the one file that may be half written, and when "forget everything" last ran. No
 * content and no key: the threat model says what someone with a copy of the app's data learns from it. Cleared when the vault is
 * deleted.
 */
@SuppressLint("ApplySharedPref") // commit on purpose: the ledger and the folder must be on disk before the file work that follows them
class BackupPrefs(context: Context) : BackupLedger {
    private val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The folder's tree URI as the system picker gave it, or null when automatic backup is off. */
    var folder: String?
        get() = p.getString("folder", null)
        set(v) { p.edit().apply { if (v == null) remove("folder") else putString("folder", v) }.commit() }

    /** The folder's name as its app shows it, for Settings. */
    var folderName: String?
        get() = p.getString("folder_name", null)
        set(v) { p.edit().apply { if (v == null) remove("folder_name") else putString("folder_name", v) }.apply() }

    /** 8 random hex digits naming this memory's backups (made the first time it is asked for). */
    val setId: String
        get() = p.getString("set", null)?.takeIf { BackupNames.isSetId(it) } ?: BackupNames.newSetId().also { p.edit().putString("set", it).commit() }

    var keep: Int
        get() = p.getInt("keep", AutoBackup.DEFAULT_KEEP).coerceIn(AutoBackup.MIN_KEEP, AutoBackup.MAX_KEEP)
        set(v) { p.edit().putInt("keep", v.coerceIn(AutoBackup.MIN_KEEP, AutoBackup.MAX_KEEP)).apply() }

    val lastGoodAt: Long? get() = p.getLong("last_at", 0L).takeIf { it > 0L }
    val lastGoodBytes: Long get() = p.getLong("last_bytes", 0L)
    val lastGoodTookMs: Long get() = p.getLong("last_took_ms", 0L)
    val lastGoodName: String? get() = p.getString("last_name", null)

    fun recordGood(name: String, at: Long, bytes: Long, tookMs: Long) {
        p.edit().putString("last_name", name).putLong("last_at", at).putLong("last_bytes", bytes).putLong("last_took_ms", tookMs)
            .remove("failure").remove("failure_at").commit()
    }

    /** A new folder holds none of the backups made so far: the next one is due at once. */
    fun forgetLast() {
        p.edit().remove("last_name").remove("last_at").remove("last_bytes").remove("last_took_ms").remove("failure").remove("failure_at").commit()
    }

    /** Why the last try did not give a backup ([BackupFailure] by name), and when; cleared by the next good one. */
    val lastFailure: BackupFailure? get() = p.getString("failure", null)?.let { n -> BackupFailure.entries.firstOrNull { it.name == n } }
    val lastFailureAt: Long get() = p.getLong("failure_at", 0L)

    /** How long the run that failed had been going (shown for a stopped run: "stopped after 9 min"). */
    val lastFailureTookMs: Long get() = p.getLong("failure_took_ms", 0L)

    fun recordFailure(f: BackupFailure, at: Long, tookMs: Long = 0L) {
        p.edit().putString("failure", f.name).putLong("failure_at", at).putLong("failure_took_ms", tookMs).apply()
    }

    /** The schedule's state (D133, [BackupSchedule]): failures in a row, the time before which no run is armed, and "choose the folder again". */
    var schedule: BackupSchedule.State
        get() = BackupSchedule.State(lastGoodAt, p.getInt("failures", 0), p.getLong("retry_after", 0L), p.getBoolean("needs_folder", false))
        set(v) { p.edit().putInt("failures", v.failures).putLong("retry_after", v.retryAfter).putBoolean("needs_folder", v.needsFolder).commit() }

    /**
     * Set at every lock while a forget has not finished tidying the database (a compaction that could not run): the nightly snapshot
     * waits until it has, so it never copies what a forget left behind (D134).
     */
    var forgetPending: Boolean
        get() = p.getBoolean("forget_pending", false)
        set(v) { if (p.getBoolean("forget_pending", false) != v) p.edit().putBoolean("forget_pending", v).commit() }

    /** The ledger of [io.github.namanwtf.engram.core.backup.AutoBackup]: written to disk before the file is (commit, not apply). */
    override var writing: String?
        get() = p.getString("writing", null)
        set(v) { p.edit().apply { if (v == null) remove("writing") else putString("writing", v) }.commit() }

    /**
     * The backups of this set that were in the folder when "forget everything" ran (names without the extension): they still hold
     * what was forgotten, and "Delete old backups now" deletes exactly these (D134). Empty = nothing to offer.
     */
    var oldBackups: Set<String>
        get() = p.getStringSet("old_backups", null)?.toSet().orEmpty()
        set(v) { p.edit().apply { if (v.isEmpty()) { remove("old_backups"); remove("old_backups_why") } else putStringSet("old_backups", v.toSet()) }.commit() }

    /** Why [oldBackups] are offered for deletion: after "forget everything", or after "Make new words" (D139). */
    var oldBackupsWhy: OldBackups
        get() = OldBackups.entries.firstOrNull { it.name == p.getString("old_backups_why", null) } ?: OldBackups.FORGOTTEN
        set(v) { p.edit().putString("old_backups_why", v.name).commit() }

    /**
     * The schema version the database was last opened at (recorded at every unlock; this build's version when none is recorded yet),
     * written in a snapshot's header so a restore can refuse a memory newer than it knows. A locked database cannot be read.
     */
    var dbSchema: Int
        get() = p.getInt("db_schema", 0).takeIf { it in 1..Schema.VERSION } ?: Schema.VERSION
        set(v) { if (p.getInt("db_schema", 0) != v) p.edit().putInt("db_schema", v).apply() }

    fun clear() { p.edit().clear().commit() }

    companion object { const val FILE = "engram_backup" }
}

/** Why a backup was not made. Each has a sentence in Settings > Backup. */
enum class BackupFailure {
    /** Engram locked while it was writing (or was locked when the job ran). */
    LOCKED,
    /** A snapshot: the database was not closed cleanly (a journal was left next to it), or a change of key is not finished. */
    NOT_CLOSED,
    /** A snapshot: a forget has not finished tidying the database; the backup waits until it has (the next unlock tries again). */
    FORGET_PENDING,
    /** This memory keeps no backup words (made by 0.1.0): nothing can key the file. */
    NO_WORDS,
    /** The folder cannot be opened any more (removed, the drive unplugged, the grant taken away). */
    NO_ACCESS,
    /** Writing to the folder failed (most often: no room). */
    WRITE_FAILED,
    /** The file did not read back from the folder as the whole export that was written; it was deleted. */
    CHECK_FAILED,
    /** A file kept in this memory could not be read. */
    STORED_DAMAGED,
    /** The person stopped it, or Android did (charging ended). */
    STOPPED,
    FAILED,
}

/** Why the backups noted in [BackupPrefs.oldBackups] are offered for deletion. */
enum class OldBackups {
    /** "Forget everything": they hold what was forgotten (and open with the old words). */
    FORGOTTEN,

    /** "Make new words": they open with the old words. */
    OLD_WORDS,
}
