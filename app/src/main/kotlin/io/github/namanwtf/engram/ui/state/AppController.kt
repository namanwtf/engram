package io.github.namanwtf.engram.ui.state

import androidx.annotation.StringRes
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.Capturer
import io.github.namanwtf.engram.voice.VoiceNotes
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.MemoryStore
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

/** One-off things the screens react to: a short message, a jump to an item, a draft to show, a calendar entry to hand to the calendar app. */
sealed interface UiEvent {
    data class Message(@StringRes val res: Int, val arg: String? = null) : UiEvent
    data class OpenItem(val itemId: String) : UiEvent
    data class CalendarInsert(val title: String, val startMs: Long?) : UiEvent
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

    /** A message drafted for the person to edit and send from the app they choose. Held here, not in saved state. */
    val draft = MutableStateFlow<String?>(null)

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

/** Setup's view of the app: the real vault, the plain preferences and the source switches. */
class AppOnboarding(private val c: AppController) : OnboardingBackend {
    override val vaultState get() = c.vaultState
    override var phraseConfirmed: Boolean
        get() = c.prefs.phraseConfirmed
        set(v) { c.prefs.phraseConfirmed = v }
    override var onboardingDone: Boolean
        get() = c.prefs.onboardingDone
        set(v) { c.prefs.onboardingDone = v }

    override fun createVault(): String = c.vault.create()

    override fun destroyVault() { c.prefs.clear(); c.vault.destroy() }

    override suspend fun readConsents(sources: List<CaptureSource>): Map<CaptureSource, Boolean>? = c.store { sources.associateWith { consents.isEnabled(it.wire) } }

    override suspend fun setConsent(source: CaptureSource, on: Boolean, detail: String) = c.sources.set(source, on, detail)

    override fun changed() = c.changed()

    override val consentChanges: Flow<Any?> get() = c.version
}
