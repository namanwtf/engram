package io.github.namanwtf.engram.ui.state

import android.content.Intent
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.Confirmations
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.LinkConsents
import io.github.namanwtf.engram.capture.CalendarSource
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.store.AuditAction
import io.github.namanwtf.engram.core.store.Metrics
import io.github.namanwtf.engram.ui.common.ToggleableSources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneOffset

data class AppCaller(val actor: String, val reads: Int, val items: Int)

data class MetricsSummary(
    val shown: Long = 0, val acted: Long = 0, val dismissed: Long = 0,
    /** Things Engram prepared and kept quiet instead of interrupting. */
    val waited: Long = 0,
)

/** An app whose notifications may be kept: its name as the phone shows it (the package name when Android does not say), and whether it is on. */
data class NotificationApp(val pkg: String, val label: String, val enabled: Boolean)

/** One data class of another app and whether it is on. An app the user refused or turned off stays listed, with the switch off. */
data class LinkClass(val dataClass: String, val enabled: Boolean)

/** What one other app has been asked about or allowed to do, in the order of [DataClass.all]. */
data class LinkApp(val packageName: String, val classes: List<LinkClass>)
/** An app that can be added to the notification list: one with a launcher icon. */
data class LaunchableApp(val pkg: String, val label: String)

/**
 * A calendar on the phone and whether Engram reads it. [needsChoosing]: it was switched on for a calendar that had this id before (the
 * id was reused), so it is not read until the person switches it on again.
 */
data class CalendarChoice(val id: String, val name: String, val account: String, val enabled: Boolean, val needsChoosing: Boolean = false)

/** The actions [PrivacyState.access] is read for (D422); a refused write among them is not shown (`isAppAccess`). */
val ACCESS_ACTIONS: List<String> = AuditAction.reads + AuditAction.REFUSED

/** How many of those rows are read: more than Apps and AIs shows, so a few refused writes dropped there still leave it full. */
const val ACCESS_FETCH = 40

data class PrivacyState(
    val loaded: Boolean = false,
    /** Reading the memory failed (not because it is locked). */
    val failed: Boolean = false,
    val consents: Map<CaptureSource, Boolean> = emptyMap(),
    val notificationApps: List<NotificationApp> = emptyList(),
    val calendars: List<CalendarChoice> = emptyList(),
    /** When something last came in, by source ("notification") and by consent key ("notification:com.example", "calendar:3"). */
    val lastCaptured: Map<String, Long> = emptyMap(),
    /** Notifications captured while locked that were dropped because the inbox was full (oldest first). */
    val droppedNotifications: Long = 0,
    /** A forget could not finish compacting the database file: deleted text may still sit in its free space until it does. */
    val compactionPending: Boolean = false,
    val audit: List<AuditEntry> = emptyList(),
    /** The newest apps' and AIs' reads and refused requests, read apart from [audit] so captures cannot push them out (D422). */
    val access: List<AuditEntry> = emptyList(),
    val callers: List<AppCaller> = emptyList(),
    val metrics: MetricsSummary = MetricsSummary(),
    val itemCount: Long = 0,
    val keyProtection: String = "",
    val linkApps: List<LinkApp> = emptyList(),
    val pending: List<Confirmations.Pending> = emptyList(),
)

/** The lock options kept in plain preferences. */
data class LockSettings(
    val delayMs: Long,
    val lockOnScreenOff: Boolean,
    val hideInScreenshots: Boolean = AppPrefs.HIDE_DEFAULT,
    val askToUnlock: Boolean = AppPrefs.ASK_TO_UNLOCK_DEFAULT,
)

class PrivacyModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PrivacyState> = c.version.mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PrivacyState())

    private val _lock = MutableStateFlow(LockSettings(c.prefs.lockDelayMs, c.prefs.lockOnScreenOff, c.app.hideInScreenshots.value, c.prefs.askToUnlock))
    val lockSettings: StateFlow<LockSettings> = _lock

    private suspend fun load(): PrivacyState {
        val protection = withContext(Dispatchers.IO) { runCatching { c.vault.keyProtection() }.getOrDefault("") }
        val since = LocalDate.now(ZoneOffset.UTC).minusDays(6).toString()
        val apps = ArrayList<Pair<String, Boolean>>()
        val calendarOn = HashMap<String, Boolean>()
        val identities = HashMap<String, String?>()
        val r = c.attempt {
            apps += consents.notificationAppStates()
            calendarOn += consents.calendarStates()
            calendarOn.keys.forEach { identities[it] = consents.identityOf("calendar:$it") }
            PrivacyState(
                loaded = true,
                consents = ToggleableSources.associateWith { consents.isEnabled(it.wire) },
                compactionPending = forgetter.compactionPending(),
                audit = audit.list(200),
                access = audit.list(ACCESS_FETCH, actions = ACCESS_ACTIONS),
                callers = audit.readsByActor().map { AppCaller(it.first, it.second, it.third) },
                metrics = MetricsSummary(
                    shown = metrics.total(Metrics.CARD_SHOWN, since), acted = metrics.total(Metrics.CARD_ACTED, since),
                    dismissed = metrics.total(Metrics.CARD_DISMISSED, since), waited = metrics.total(Metrics.QUIET, since),
                ),
                itemCount = itemCount(),
                lastCaptured = lastCaptured(),
                keyProtection = protection,
                linkApps = LinkConsents(db, now).list().groupBy { it.packageName }.map { (pkg, e) ->
                    LinkApp(pkg, e.sortedBy { DataClass.all.indexOf(it.dataClass) }.map { LinkClass(it.dataClass, it.revokedAt == null) })
                },
                pending = Confirmations(this).pending(),
            )
        }
        return when (r) {
            is Outcome.Ok -> withContext(Dispatchers.IO) {
                r.value.copy(
                    notificationApps = apps.map { (pkg, on) -> NotificationApp(pkg, appLabel(pkg), on) },
                    calendars = CalendarSource.calendars(c.app).map {
                        val on = calendarOn[it.id] ?: false
                        val same = identities[it.id] == it.identity
                        CalendarChoice(it.id, it.name, it.account, enabled = on && same, needsChoosing = on && !same)
                    },
                    droppedNotifications = c.prefs.droppedNotifications,
                )
            }
            is Outcome.Failed -> PrivacyState(failed = true)
            Outcome.Locked -> PrivacyState()
        }
    }

    /** The name the phone shows for [pkg]; the package name itself when Android does not tell (not installed, or hidden from this app). */
    private fun appLabel(pkg: String): String = runCatching {
        val pm = c.app.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString().ifBlank { pkg }
    }.getOrDefault(pkg)

    // ---- consents ---------------------------------------------------------------------------------------------------------

    fun setConsent(source: CaptureSource, enabled: Boolean) {
        scope.launch { c.sources.set(source, enabled, "set in Settings") }
    }

    fun setNotificationApp(pkg: String, enabled: Boolean) {
        scope.launch {
            c.changeAndSay(null, R.string.msg_consent_failed) {
                consents.set("notification:$pkg", enabled, "set in Settings")
                c.vault.mirrorConsents(this)
            }
        }
    }

    // ---- other apps -------------------------------------------------------------------------------------------------------

    /**
     * The switch of one data class of one app. Off turns it and every read class above it off; on (the only way back for an app the
     * user refused) turns it and the read classes below it on, bound to the certificate the app was refused or allowed with.
     */
    fun setLinkClass(pkg: String, dataClass: String, enabled: Boolean) {
        scope.launch {
            c.mutate {
                val consents = LinkConsents(db, now)
                if (enabled) {
                    val cert = consents.list().firstOrNull { it.packageName == pkg && it.dataClass == dataClass }?.certSha256
                    if (!cert.isNullOrEmpty()) { consents.grant(pkg, cert, dataClass); audit.log("user", "link_allowed", dataClass, pkg, 1) }
                } else {
                    consents.revoke(pkg, dataClass); audit.log("user", "link_revoked", dataClass, pkg, 1)
                }
            }
        }
    }

    /** "Cut off" on Apps and AIs (D422): every kind of access of [pkg] off at once, in one change, with one line in the log. */
    fun cutOff(pkg: String) {
        scope.launch {
            c.mutate { LinkConsents(db, now).revokeAll(pkg); audit.log("user", "link_revoked", "all", pkg, 1) }
            c.message(R.string.msg_cut_off, pkg)
        }
    }

    /** The user's tap on a request an app made (forget, a card action). Only this runs it. */
    fun confirm(id: String) {
        scope.launch {
            val r = c.mutate { Confirmations(this).confirm(id) }
            if (r == null) c.message(R.string.msg_confirm_gone) else c.message(R.string.msg_confirmed, r)
        }
    }

    fun reject(id: String) { scope.launch { c.mutate { Confirmations(this).reject(id) } } }

    private val _launchable = MutableStateFlow<List<LaunchableApp>?>(null)
    /** The apps to pick from while the picker is open; null when it is closed. */
    val launchable: StateFlow<List<LaunchableApp>?> = _launchable

    /** Opens the picker: the apps with a launcher icon (the manifest declares that query; Engram does not ask to see every package). */
    fun openAppPicker() {
        scope.launch {
            _launchable.value = withContext(Dispatchers.IO) {
                val pm = c.app.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
                    .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .filter { (pkg, _) -> pkg != c.app.packageName }
                    .distinctBy { it.first }
                    .map { (pkg, label) -> LaunchableApp(pkg, label.ifBlank { pkg }) }
                    .sortedBy { it.label.lowercase() }
            }
        }
    }

    fun closeAppPicker() { _launchable.value = null }

    fun setCalendar(id: String, enabled: Boolean) {
        scope.launch {
            // the consent records which calendar it is for, not only its id (an id can be reused by another calendar)
            val identity = withContext(Dispatchers.IO) { CalendarSource.calendars(c.app).firstOrNull { it.id == id }?.identity }
            if (enabled && identity == null) { c.message(R.string.msg_consent_failed); return@launch }
            val r = c.changeAndSay(null, R.string.msg_consent_failed) { consents.set("calendar:$id", enabled, "set in Settings", identity) }
            if (enabled && r is Outcome.Ok) c.sources.syncCalendar()
        }
    }

    fun readCalendarNow() = c.sources.syncCalendar()

    fun fixAccess(source: CaptureSource) = c.sources.fix(source)

    // ---- forgetting -------------------------------------------------------------------------------------------------------

    /** Envelopes that were captured while locked and not filed yet are part of "everything from a source": they go first and again after. */
    private suspend fun purgeInbox(source: CaptureSource?): Boolean =
        withContext(Dispatchers.IO) { runCatching { c.vault.purgeInbox(source) }.isSuccess }

    fun forgetSource(source: CaptureSource) {
        scope.launch {
            if (!purgeInbox(source)) { c.message(R.string.msg_forget_failed); return@launch }
            val r = c.changeAndSay(null, R.string.msg_forget_failed) {
                forgetter.forgetSource(source)
                // notifications and the calendar are switched off with it: the plain copy follows (and keeps no package names)
                c.vault.mirrorConsents(this)
            }
            if (r !is Outcome.Ok) return@launch
            withContext(Dispatchers.IO) { c.vault.applySources() } // the listener component goes back to disabled
            if (source == CaptureSource.NOTIFICATION) c.prefs.resetDroppedNotifications()
            // something may have arrived while the memory was being cleared: it came after the forget, but it is from the source too
            c.message(if (purgeInbox(source)) R.string.msg_forgotten else R.string.msg_forget_failed)
        }
    }

    /** How many things were kept from [from] until [until] (Forget by date, D423); null while locked or when it could not be read. */
    suspend fun countKeptBetween(from: Long, until: Long): Int? = c.store { forgetter.countKeptBetween(from, until) }

    /**
     * Forgets what was kept from [from] until [until], the range just counted (D423): item by item through the forgetter, as on each
     * item's page. Nothing is purged from the inbox: the memory is open, so nothing waits there, and what arrives now is after [until].
     */
    fun forgetKeptBetween(from: Long, until: Long) {
        scope.launch { c.changeAndSay(R.string.msg_forgotten, R.string.msg_forget_failed) { forgetter.forgetKeptBetween(from, until) } }
    }

    fun forgetEverything() {
        scope.launch {
            if (!purgeInbox(null)) { c.message(R.string.msg_forget_failed); return@launch }
            if (c.changeAndSay(null, R.string.msg_forget_failed) { forgetter.forgetAll() } !is Outcome.Ok) return@launch
            val words = withContext(Dispatchers.IO) {
                // the words that opened the old memory stop working; new ones are made for the empty one (D100)
                // the card comes back first, so a change of key cut off by a crash (finished at the next unlock, D139) still shows it
                c.prefs.backupCardGone = false; c.prefs.backupCardSnoozedUntil = 0
                // on failure nothing changed: the old words still open the (now empty) memory and stay kept
                val r = runCatching { c.vault.replaceBackupWordsAfterForget() }
                // the backups already in the folder still hold everything: Settings offers to delete them now (D134)
                c.app.backups.forgotEverything()
                r
            }
            c.message(if (purgeInbox(null)) R.string.msg_forgotten_all else R.string.msg_forget_failed)
            // the memory is empty, but its key could not be changed: said, so the person can free space and make new words
            if (words.exceptionOrNull() is io.github.namanwtf.engram.core.vault.NotEnoughSpaceException) c.message(R.string.forget_new_words_no_space)
        }
    }

    /** Tries the compaction that an earlier forget could not finish (it needs free space about the size of the database). */
    fun compactNow() {
        scope.launch {
            when (val r = c.change { forgetter.compactIfNeeded() }) {
                is Outcome.Ok -> c.message(if (r.value) R.string.msg_compacted else R.string.msg_compact_no_space)
                is Outcome.Failed -> c.message(R.string.msg_compact_no_space)
                Outcome.Locked -> Unit
            }
        }
    }

    /** Deletes the vault, its database, files and device key. Engram goes back to its first screen. */
    fun deleteVault() {
        scope.launch {
            withContext(Dispatchers.IO) { c.prefs.clear(); c.vault.destroy() }
        }
    }

    private val _restoreAuth = MutableStateFlow(false)
    /** True while the person is asked to confirm with the screen lock that this empty memory may be replaced by a restore. */
    val restoreAuth: StateFlow<Boolean> = _restoreAuth
    private var restoreAuthClaimed = false

    /**
     * Restore only ever goes into a new, empty memory (decisions D92). When this memory is empty (nothing kept, nothing waiting in the
     * inbox) it can be deleted and setup opens at the restore step; the restored memory then uses the export's phrase. Deleting the
     * vault is asked for again with the screen lock (or fingerprint, face) first: [askReplaceEmptyByRestore] starts that, the screen
     * asks Android once ([claimRestoreAuth]) and reports with [onRestoreAuth].
     */
    fun askReplaceEmptyByRestore() { restoreAuthClaimed = false; _restoreAuth.value = true }

    fun claimRestoreAuth(): Boolean = (_restoreAuth.value && !restoreAuthClaimed).also { if (it) restoreAuthClaimed = true }

    /** The answer of the screen lock: only a success goes on to delete the empty memory. */
    fun onRestoreAuth(ok: Boolean, problem: AuthProblem?) {
        if (!_restoreAuth.value) return
        _restoreAuth.value = false
        if (ok) replaceEmptyByRestore() else if (problem != null) c.message(R.string.restore_privacy_auth_failed)
    }

    private fun replaceEmptyByRestore() {
        scope.launch {
            val empty = c.store { itemCount() == 0L && db.count("SELECT COUNT(*) FROM events") == 0L } == true && c.vault.pendingInbox.value == 0
            if (!empty) { c.message(R.string.restore_privacy_not_empty); return@launch }
            c.restoreRequested = true
            withContext(Dispatchers.IO) { c.prefs.clear(); c.vault.destroy() }
        }
    }

    /** Reads the screen's data again (after a failed read). */
    fun retry() { c.changed() }

    // ---- lock options -----------------------------------------------------------------------------------------------------

    fun setLockDelay(ms: Long) { c.prefs.lockDelayMs = ms; _lock.update { it.copy(delayMs = ms) } }

    fun setLockOnScreenOff(on: Boolean) { c.prefs.lockOnScreenOff = on; _lock.update { it.copy(lockOnScreenOff = on) } }

    /** "Ask to unlock Engram" (D436); the screen checks the person before it turns this off. */
    fun setAskToUnlock(on: Boolean) { c.prefs.askToUnlock = on; _lock.update { it.copy(askToUnlock = on) } }

    /** Settings > Privacy, "Hide Engram in screenshots and recent apps" (D101): applied at once to the open screens. */
    fun setHideInScreenshots(on: Boolean) { c.app.setHideInScreenshots(on); _lock.update { it.copy(hideInScreenshots = on) } }

    fun lockNow() { c.vault.lock() }
}
