package io.github.namanwtf.engram.ui.state

import androidx.annotation.StringRes
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.EngramApp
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
class AppController(app: EngramApp, val scope: CoroutineScope) {
    val vault: Vault = app.vault
    val prefs: AppPrefs = app.prefs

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
    }

    fun changed() { _version.update { it + 1 } }

    fun emit(event: UiEvent) { eventChannel.trySend(event) }

    fun message(@StringRes res: Int, arg: String? = null) = emit(UiEvent.Message(res, arg))

    /** Runs [block] on the open memory, off the main thread. Null when locked or when the memory closed under the call. */
    suspend fun <T> store(block: MemoryStore.() -> T): T? = withContext(Dispatchers.IO) {
        val s = vault.session?.store ?: return@withContext null
        try {
            synchronized(s.lock) { s.block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Runs [block] and tells the models the memory changed. */
    suspend fun <T> mutate(block: MemoryStore.() -> T): T? = store(block).also { if (it != null) changed() }
}
