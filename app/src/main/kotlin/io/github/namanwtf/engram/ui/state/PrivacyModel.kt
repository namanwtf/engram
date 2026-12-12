package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.AuditEntry
import io.github.namanwtf.engram.core.model.CaptureSource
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

data class PrivacyState(
    val loaded: Boolean = false,
    val consents: Map<CaptureSource, Boolean> = emptyMap(),
    val notificationApps: List<String> = emptyList(),
    val audit: List<AuditEntry> = emptyList(),
    val callers: List<AppCaller> = emptyList(),
    val metrics: MetricsSummary = MetricsSummary(),
    val itemCount: Long = 0,
    val keyProtection: String = "",
)

/** The lock options kept in plain preferences. */
data class LockSettings(val delayMs: Long, val lockOnScreenOff: Boolean, val phraseConfirmed: Boolean)

class PrivacyModel(private val c: AppController, private val scope: CoroutineScope) {

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<PrivacyState> = c.version.mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PrivacyState())

    private val _lock = MutableStateFlow(LockSettings(c.prefs.lockDelayMs, c.prefs.lockOnScreenOff, c.prefs.phraseConfirmed))
    val lockSettings: StateFlow<LockSettings> = _lock

    private suspend fun load(): PrivacyState {
        val protection = withContext(Dispatchers.IO) { runCatching { c.vault.keyProtection() }.getOrDefault("") }
        val since = LocalDate.now(ZoneOffset.UTC).minusDays(6).toString()
        return c.store {
            PrivacyState(
                loaded = true,
                consents = ToggleableSources.associateWith { consents.isEnabled(it.wire) },
                notificationApps = consents.notificationApps(),
                audit = audit.list(200),
                callers = audit.readsByActor().map { AppCaller(it.first, it.second, it.third) },
                metrics = MetricsSummary(
                    shown = metrics.total(Metrics.CARD_SHOWN, since), acted = metrics.total(Metrics.CARD_ACTED, since),
                    dismissed = metrics.total(Metrics.CARD_DISMISSED, since), waited = metrics.total(Metrics.QUIET, since),
                ),
                itemCount = itemCount(),
                keyProtection = protection,
            )
        } ?: PrivacyState()
    }

    // ---- consents ---------------------------------------------------------------------------------------------------------

    fun setConsent(source: CaptureSource, enabled: Boolean) {
        scope.launch { c.mutate { consents.set(source.wire, enabled, "set on the Privacy screen") } }
    }

    fun setNotificationApp(pkg: String, enabled: Boolean) {
        scope.launch { c.mutate { consents.set("notification:$pkg", enabled, "set on the Privacy screen") } }
    }

    // ---- forgetting -------------------------------------------------------------------------------------------------------

    fun forgetSource(source: CaptureSource) {
        scope.launch { if (c.mutate { forgetter.forgetSource(source) } != null) c.message(R.string.msg_forgotten) }
    }

    fun forgetEverything() {
        scope.launch { if (c.mutate { forgetter.forgetAll() } != null) c.message(R.string.msg_forgotten_all) }
    }

    /** Deletes the vault, its database, files and device key. Engram goes back to its first screen. */
    fun deleteVault() {
        scope.launch {
            withContext(Dispatchers.IO) { c.prefs.clear(); c.vault.destroy() }
        }
    }

    // ---- lock options -----------------------------------------------------------------------------------------------------

    fun setLockDelay(ms: Long) { c.prefs.lockDelayMs = ms; _lock.update { it.copy(delayMs = ms) } }

    fun setLockOnScreenOff(on: Boolean) { c.prefs.lockOnScreenOff = on; _lock.update { it.copy(lockOnScreenOff = on) } }

    fun lockNow() { c.vault.lock() }
}
