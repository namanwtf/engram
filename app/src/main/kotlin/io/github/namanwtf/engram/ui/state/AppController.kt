package io.github.namanwtf.engram.ui.state

import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.core.net.toUri
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.Capturer
import io.github.namanwtf.engram.voice.VoiceNotes
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.ExportFormat
import io.github.namanwtf.engram.core.export.RestorePhase
import io.github.namanwtf.engram.core.export.Restorer
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.vault.Vault
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.InputStream

/** One-off things the screens react to: a short message, a jump to an item, a draft to show, a calendar entry to hand to the calendar app. */
sealed interface UiEvent {
    data class Message(@StringRes val res: Int, val arg: String? = null) : UiEvent
    /** A short message that counts something ("12 earlier screenshots kept"): [res] is a plurals resource with the count as its argument. */
    data class MessageCount(@PluralsRes val res: Int, val count: Int) : UiEvent
    /** A short message with Undo (a tap of feedback on For you, D173); [undo] runs only when Undo is tapped. */
    class Undoable(@StringRes val res: Int, val undo: () -> Unit) : UiEvent
    data class OpenItem(val itemId: String) : UiEvent
    data class CalendarInsert(val title: String, val startMs: Long?) : UiEvent
    /** A web address written in an item, opened in the app the person uses for links (Engram itself has no network). */
    data class OpenUrl(val url: String) : UiEvent
    /** The item's words, handed to the share sheet; the person picks where they go. */
    data class Share(val text: String) : UiEvent
    /** Text handed to one app's share screen (an explicit intent to [packageName]): "Open in Atom". */
    data class SendToApp(val packageName: String, val text: String) : UiEvent
    /** An activity of another app, by action, started in that app's package only (Atom's approval screen). */
    data class OpenInApp(val packageName: String, val action: String) : UiEvent
    /** Android's notification request, for "Remind me". */
    data object AskNotifications : UiEvent
    data object OpenAppSettings : UiEvent
}

/**
 * The one door from the screens to the memory. Every store call runs on a background thread, under the store's own lock, and returns
 * null when Engram is locked (or the call failed because it locked meanwhile) instead of throwing. Screens never hold the store.
 * [version] goes up whenever the memory changes or the lock state changes, and the models reload from it.
 */
class AppController(val app: EngramApp, val scope: CoroutineScope) {
    val vault: Vault = app.vault
    val prefs: AppPrefs = app.prefs
    val sources = SourceSwitches(this)
    /** Imported model files: not part of the memory, so this lives across lock and unlock. */
    val models = ModelsModel(this, scope)

    /** The microphone of the capture sheet. Outlives a rotation and a lock (a note being recorded is saved through the sealed inbox). */
    val voiceNotes = VoiceNotes(app, app.appScope, actor = "user", say = ::sayVoice)

    val vaultState: StateFlow<VaultState> = vault.state
    val pendingInbox: StateFlow<Int> = vault.pendingInbox

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version

    private val eventChannel = Channel<UiEvent>(Channel.BUFFERED)
    val events: Flow<UiEvent> = eventChannel.receiveAsFlow()

    /** Set by Settings, Backup just before it deletes an empty memory to restore an export in its place. */
    @Volatile var restoreRequested = false

    /** A message drafted for the person to edit and send from the app they choose. Held here, not in saved state. */
    val draft = MutableStateFlow<String?>(null)

    /** An item to open once the memory is open (a reminder's notification was tapped). Only an id. */
    val pendingOpen = MutableStateFlow<String?>(null)

    /** A brief to open once the memory is open (its notification was tapped): its kind's wire name and its date only. */
    val pendingBrief = MutableStateFlow<PendingBrief?>(null)

    /** A picture chosen in the system's photo picker for the capture sheet (Android grants read access to that one picture). */
    val pickedPicture = MutableStateFlow<android.net.Uri?>(null)

    private val _notificationAnswer = Channel<Boolean>(Channel.CONFLATED)
    /** The answer to Android's notification request (D104), for the reminder that asked. */
    val notificationAnswers: Flow<Boolean> = _notificationAnswer.receiveAsFlow()

    fun notificationAnswer(granted: Boolean) { _notificationAnswer.trySend(granted) }

    init {
        // the inbox is drained in the background after unlock and after a capture; its count falling to zero means new items exist
        scope.launch { combine(vault.state, vault.pendingInbox) { s, n -> s to n }.collect { changed() } }
        // a transcript was stored (by the charging job or "Transcribe now")
        scope.launch { app.voice.updates.collect { changed() } }
    }

    private fun sayVoice(o: VoiceNotes.Outcome) {
        when (o) {
            is VoiceNotes.Outcome.Problem -> message(o.res)
            is VoiceNotes.Outcome.Saved -> message(
                when (o.capture) {
                    Capturer.Outcome.Saved -> R.string.voice_saved
                    Capturer.Outcome.NotSetUp -> R.string.capture_not_set_up
                    Capturer.Outcome.SourceOff -> R.string.voice_off
                    is Capturer.Outcome.Failed -> R.string.capture_failed
                },
            )
        }
    }

    fun changed() { _version.update { it + 1 } }

    fun emit(event: UiEvent) { eventChannel.trySend(event) }

    fun message(@StringRes res: Int, arg: String? = null) = emit(UiEvent.Message(res, arg))

    fun messagePlural(@PluralsRes res: Int, count: Int) = emit(UiEvent.MessageCount(res, count))

    /**
     * Runs [block] on the open memory, off the main thread, under the store's lock, and says what happened: it worked, Engram was locked
     * (or locked while the call waited: the memory is closed and must not be used), or the call failed.
     */
    suspend fun <T> attempt(block: MemoryStore.() -> T): Outcome<T> = withContext(Dispatchers.IO) {
        val s = vault.session ?: return@withContext Outcome.Locked
        try {
            synchronized(s.store.lock) {
                // locking waits for this lock before it closes the database; if it came first, the session is already gone
                if (vault.session !== s) Outcome.Locked else Outcome.Ok(s.store.block())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (vault.session !== s) Outcome.Locked else Outcome.Failed(e)
        }
    }

    /** Like [attempt], when the screen only needs the value: null when locked or failed. */
    suspend fun <T> store(block: MemoryStore.() -> T): T? = (attempt(block) as? Outcome.Ok)?.value

    /** Runs [block] and tells the models the memory changed (also after a failure: the call may have got part of the way). */
    suspend fun <T> change(block: MemoryStore.() -> T): Outcome<T> = attempt(block).also { if (it !is Outcome.Locked) changed() }

    /** [change] for callers that only need the value: null when locked or failed. */
    suspend fun <T> mutate(block: MemoryStore.() -> T): T? = (change(block) as? Outcome.Ok)?.value

    /**
     * [change] that also tells the person how it went: [ok] when it worked (none if null), [failed] when it did not. When Engram was
     * locked meanwhile nothing is said: the lock screen is what they see.
     */
    suspend fun <T> changeAndSay(@StringRes ok: Int?, @StringRes failed: Int, block: MemoryStore.() -> T): Outcome<T> =
        change(block).also {
            when (it) {
                is Outcome.Ok -> if (ok != null) message(ok)
                is Outcome.Failed -> message(failed)
                Outcome.Locked -> Unit
            }
        }
}

/** What a call on the memory came to. */
sealed interface Outcome<out T> {
    data class Ok<T>(val value: T) : Outcome<T>
    /** Engram is locked (or locked while the call was waiting). */
    data object Locked : Outcome<Nothing>
    data class Failed(val cause: Throwable) : Outcome<Nothing>
}

/** The first run's view of the app: the real vault and the plain preferences. */
class AppOnboarding(private val c: AppController) : OnboardingBackend {
    override val vaultState get() = c.vaultState
    override var onboardingDone: Boolean
        get() = c.prefs.onboardingDone
        set(v) { c.prefs.onboardingDone = v }

    override fun createVault() = c.vault.create()
    override var photosAtStart: Boolean
        get() = c.prefs.photosAtStart
        set(v) { c.prefs.photosAtStart = v }
    override fun startedFresh() {
        c.prefs.pastShotsOffer = true
        c.prefs.backupCardSnoozedUntil = System.currentTimeMillis() + BACKUP_CARD_FIRST_DELAY_MS
    }

    override fun changed() = c.changed()


    override fun fileName(file: String): String? = c.app.contentResolver.query(file.toUri(), arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }

    private fun fileSize(uri: Uri): Long? = runCatching {
        c.app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }.getOrNull()

    override suspend fun restore(file: String, phrase: String, progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean): RestoreError? = withContext(Dispatchers.IO) {
        val uri = file.toUri()
        val size = fileSize(uri)?.takeIf { it > 0 }
        try {
            val raw = c.app.contentResolver.openInputStream(uri) ?: return@withContext RestoreError.UNREADABLE
            val buffered = BufferedInputStream(raw, 1 shl 16)
            // an automatic backup made while locked is a vault snapshot (snapshot format 1), anything else is read as an export
            val head = ByteArray(4)
            buffered.mark(head.size)
            var got = 0
            while (got < head.size) { val n = buffered.read(head, got, head.size - got); if (n < 0) break; got += n }
            buffered.reset()
            if (got == head.size && SnapshotFormat.isSnapshot(head)) return@withContext restoreSnapshot(CountingInput(buffered), size, phrase, progress, cancelled)
            CountingInput(buffered).use { input ->
                // the phrase is checked against the file before anything is made on this phone
                val header = ExportFormat.readHeader(input)
                val key = header.unlock(phrase)
                val entropy = Recovery.fromPhrase(phrase)!!
                try {
                    c.vault.createForRestore(entropy)
                    val s = try {
                        val s = c.vault.session ?: throw ExportException(ExportException.Reason.CANCELLED, "locked")
                        var shown = -1
                        Restorer(s.store).restore(
                            header, key, input,
                            progress = { phase, done, total ->
                                val f = if (phase == RestorePhase.REBUILDING) (if (total > 0) done.toFloat() / total else null) else size?.let { input.count.toFloat() / it }
                                val pct = ((f ?: 0f) * 100).toInt() + if (phase == RestorePhase.REBUILDING) 1000 else 0
                                if (pct != shown) { shown = pct; progress(RestoreProgress(phase == RestorePhase.REBUILDING, f?.coerceIn(0f, 1f))) }
                            },
                            cancelled = { cancelled() || c.vault.session !== s },
                        )
                        // the restore is committed: the phrase was just typed in full and opened the export, so it counts as checked
                        // now, before anything else can go wrong (a later failure must not send the person to the phrase check again)
                        c.prefs.phraseConfirmed = true; c.prefs.backupCardGone = true
                        s
                    } catch (e: Throwable) {
                        // nothing of a restore that did not finish stays on the phone, not even the empty vault
                        runCatching { c.prefs.clear(); c.vault.destroy() }
                        throw e
                    }
                    // committed: nothing from here on may destroy the restored memory. If the copy of the switches the outside doors read
                    // cannot be made, a door may still take a capture into the sealed inbox, but the store reads the switches themselves
                    // and refuses it; the copy is made again at the next unlock. So the failure only goes in the log.
                    // the memory was opened empty first, so What matters was decided off; it comes back on when the export shows it in use
                    runCatching { io.github.namanwtf.engram.extras.ExtrasMigration.afterRestore(c.app, s.store) }
                    runCatching { c.vault.mirrorConsents(s.store) }.onFailure {
                        runCatching { s.store.audit.log("engram", "restore_mirror_failed", "none", "the switches could not be copied after a restore") }
                    }
                    c.vault.endRestore()
                } finally { key.fill(0); entropy.fill(0) }
            }
            c.changed()
            null
        } catch (e: ExportException) {
            when (e.reason) {
                ExportException.Reason.BAD_PHRASE -> RestoreError.BAD_PHRASE
                ExportException.Reason.WRONG_PHRASE -> RestoreError.WRONG_PHRASE
                ExportException.Reason.NOT_AN_EXPORT -> RestoreError.NOT_AN_EXPORT
                ExportException.Reason.UNSUPPORTED_VERSION -> if (e.older) RestoreError.OLDER else RestoreError.UNSUPPORTED
                ExportException.Reason.DAMAGED -> RestoreError.DAMAGED
                ExportException.Reason.TOO_LARGE -> RestoreError.TOO_LARGE
                ExportException.Reason.CANCELLED -> RestoreError.CANCELLED
                ExportException.Reason.UNREADABLE -> RestoreError.UNREADABLE
                ExportException.Reason.NO_ROOM -> RestoreError.NO_ROOM
                ExportException.Reason.NOT_EMPTY, ExportException.Reason.STORED_DAMAGED -> RestoreError.FAILED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            // only the export is read outside the restorer (which reports its own writes as NO_ROOM): this is the file
            RestoreError.UNREADABLE
        } catch (e: SecurityException) {
            RestoreError.UNREADABLE
        } catch (e: Exception) {
            RestoreError.FAILED
        }
    }

    /**
     * A vault snapshot (D131): the words open its recovery wrap, the vault's own files are put in place and open with the master key
     * it gives; the envelopes that waited are filed and then every source is off and no other app is approved, as after an export.
     */
    private fun restoreSnapshot(input: CountingInput, size: Long?, phrase: String, progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean): RestoreError? {
        val entropy = Recovery.fromPhrase(phrase) ?: run { input.close(); return RestoreError.BAD_PHRASE }
        input.use {
            var shown = -1
            try {
                c.vault.restoreSnapshot(input, entropy, progress = { _ ->
                    val f = size?.let { input.count.toFloat() / it }
                    val pct = ((f ?: 0f) * 100).toInt()
                    if (pct != shown) { shown = pct; progress(RestoreProgress(false, f?.coerceIn(0f, 1f))) }
                }, cancelled = cancelled)
            } catch (e: Throwable) {
                runCatching { c.prefs.clear() } // the vault itself was deleted by the failed restore
                throw e
            } finally { entropy.fill(0) }
        }
        // the words were just typed in full and opened the snapshot: they count as checked
        c.prefs.phraseConfirmed = true; c.prefs.backupCardGone = true
        c.vault.endRestore()
        c.changed()
        return null
    }

    override fun takeRestoreRequest(): Boolean = c.restoreRequested.also { c.restoreRequested = false }
}

/** Counts the bytes read, for the progress of a restore. */
private class CountingInput(input: InputStream) : FilterInputStream(input) {
    @Volatile var count = 0L
        private set
    override fun read(): Int = super.read().also { if (it >= 0) count++ }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) count += it }
    override fun skip(n: Long): Long = super.skip(n).also { count += it }
}

/** The brief a tapped notification asks for: its kind's wire name and the date it was for (null: the current one). */
data class PendingBrief(val kind: String, val date: java.time.LocalDate?)
