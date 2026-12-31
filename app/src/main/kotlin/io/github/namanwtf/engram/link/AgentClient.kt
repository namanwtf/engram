package io.github.namanwtf.engram.link

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import io.github.namanwtf.cosmos.ICosmosProvider
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiPrivacy
import io.github.namanwtf.engram.core.ai.AiProtocol
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.nudge.AgentError
import io.github.namanwtf.engram.core.nudge.AgentErrorKind
import io.github.namanwtf.engram.core.nudge.AgentOutcome
import io.github.namanwtf.engram.core.nudge.AgentProtocol
import io.github.namanwtf.engram.core.nudge.Acted
import io.github.namanwtf.engram.core.nudge.Prepared
import io.github.namanwtf.engram.core.nudge.Preparation
import io.github.namanwtf.engram.core.nudge.TaskState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.Executors

/**
 * The client side of Atom's worker calls (spec/cosmos-link-v1-memory.md, section 5): `agent.prepare`, `agent.prepared`,
 * `agent.act`, `agent.status`. Atom serves these on the same Cosmos Link provider it serves the AI role on, to the suite's
 * pinned certificates only, so Engram finds and checks it exactly as [AiClient] does (Atom's package, the key pinned as
 * `ATOM_CERT_SHA256`, an explicit component — and because Atom's provider is also the AI provider, [AiClient.aiService] finds
 * it). Each call is its own short binding, checked again right before the request goes and let go the moment it is answered,
 * never held longer than [AiProtocol.MAX_HOLD_MS]; nothing runs in the background and it never polls (section 5). The binder
 * calls run on their own threads so a provider that never answers cannot block Engram. [AgentProtocol] builds every request
 * and checks every answer; nothing here trusts Atom's reply.
 *
 * [candidates] are the places a provider may be ([AiTrust.providers]; the instrumented tests pass their own), and [action] is
 * the Cosmos Link action — only the tests pass another, for the debug build's fake provider.
 */
class AgentClient(
    private val context: Context,
    private val candidates: () -> List<PinnedApp> = { AiTrust.providers(context) },
    private val action: String = AiProtocol.ACTION,
) {
    /** A provider that passed the checks: the package and the service to bind. */
    data class Found(val packageName: String, val component: ComponentName)

    /** Binder calls run on [CALL_THREADS]: a call that outlives Engram's deadline returns or fails on its own there. */
    private val calls = CoroutineScope(CALL_THREADS + SupervisorJob())

    private var rpcId = 1
    private fun nextId(): Int = synchronized(this) { rpcId++ }

    /**
     * Finds Atom's provider without binding: installed, offering the Cosmos Link provider role, signed with the pinned key.
     * The first candidate that passes wins; otherwise the most telling failure (a wrong key before a missing provider before
     * not installed).
     */
    suspend fun locate(): AgentOutcome<Found> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        var worst = AgentErrorKind.NOT_INSTALLED
        fun note(k: AgentErrorKind) { if (RANK.indexOf(k) > RANK.indexOf(worst)) worst = k }
        for (app in candidates()) {
            val pkg = app.packageName
            if (!installed(pm, pkg)) continue
            val service = AiClient.aiService(pm, pkg, action)
            if (service == null) { note(AgentErrorKind.NO_PROVIDER); continue }
            val why = mapVerify(AiClient.verify(pm, app)) ?: return@withContext AgentOutcome.Ok(Found(pkg, service))
            note(why)
        }
        AgentOutcome.Err(worst)
    }

    /** `agent.prepare` (5.1): bind Atom, check it again, say `initialize`, send the request, unbind. [beforeSend] runs once the provider is found and before anything binds; an error it returns stops the call. */
    suspend fun prepare(
        id: String, kind: String, title: String, instruction: String, signal: JsonObject,
        by: Long? = null, privacy: AiPrivacy = AiPrivacy.ON_DEVICE_ONLY,
        holdMs: Long = AiProtocol.MAX_HOLD_MS,
        beforeSend: (suspend () -> AgentErrorKind?)? = null,
    ): AgentOutcome<Prepared> {
        val n = nextId()
        val req = AgentProtocol.prepareRequest(n, id, kind, title, instruction, signal, by, privacy)
            ?: return AgentOutcome.Err(AgentErrorKind.BAD_ARGUMENTS)
        return perform(req, holdMs, beforeSend) { AgentProtocol.parsePrepare(it, n) }
    }

    /** `agent.prepared` (5.2). */
    suspend fun prepared(preparedId: String, holdMs: Long = AiProtocol.MAX_HOLD_MS): AgentOutcome<Preparation> {
        val n = nextId()
        return perform(AgentProtocol.preparedRequest(n, preparedId), holdMs, null) { AgentProtocol.parsePrepared(it, n) }
    }

    /** `agent.act` (5.3). */
    suspend fun act(
        id: String, kind: String, title: String, instruction: String,
        signal: JsonObject? = null, preparedId: String? = null, draft: String? = null, confirmed: Boolean? = null,
        holdMs: Long = AiProtocol.MAX_HOLD_MS,
        beforeSend: (suspend () -> AgentErrorKind?)? = null,
    ): AgentOutcome<Acted> {
        val n = nextId()
        val req = AgentProtocol.actRequest(n, id, kind, title, instruction, signal, preparedId, draft, confirmed)
            ?: return AgentOutcome.Err(AgentErrorKind.BAD_ARGUMENTS)
        return perform(req, holdMs, beforeSend) { AgentProtocol.parseAct(it, n) }
    }

    /** `agent.status` (5.4). */
    suspend fun status(taskId: String, holdMs: Long = AiProtocol.MAX_HOLD_MS): AgentOutcome<TaskState> {
        val n = nextId()
        return perform(AgentProtocol.statusRequest(n, taskId), holdMs, null) { AgentProtocol.parseStatus(it, n) }
    }

    /** [holdMs] is the longest to wait for one call, always capped at [AiProtocol.MAX_HOLD_MS] (section 5: never longer than 60 s); only the tests shorten it. */
    private suspend fun <T> perform(request: String, holdMs: Long, beforeSend: (suspend () -> AgentErrorKind?)?, parse: (String) -> AgentOutcome<T>): AgentOutcome<T> {
        val found = when (val f = locate()) { is AgentOutcome.Ok -> f.value; is AgentOutcome.Err -> return f }
        beforeSend?.invoke()?.let { return AgentOutcome.Err(it) }
        return exchange(found, request, holdMs, parse)
    }

    /** The package checked again now that it is used: it could have been replaced since it was found. Null when it still passes. */
    private suspend fun verifyAgain(found: Found): AgentErrorKind? = withContext(Dispatchers.IO) {
        val app = candidates().firstOrNull { it.packageName == found.packageName }
        if (app == null) AgentErrorKind.CERT_MISMATCH else mapVerify(AiClient.verify(context.packageManager, app))
    }

    /**
     * Binds [found], says `initialize`, sends [request] and returns the parsed answer, all within [AiProtocol.MAX_HOLD_MS];
     * then unbinds whatever happened. Once Engram stops waiting (deadline, cancellation) the exchange is abandoned under [lock]
     * before the unbind, and an abandoned exchange never sends [request], even if `initialize` returns late.
     */
    private suspend fun <T> exchange(found: Found, request: String, holdMs: Long, parse: (String) -> AgentOutcome<T>): AgentOutcome<T> {
        val connected = CompletableDeferred<IBinder?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.complete(if (name == found.component) service else null) }
            override fun onServiceDisconnected(name: ComponentName) { connected.complete(null) }
            override fun onBindingDied(name: ComponentName) { connected.complete(null) }
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
        }
        val bound = try { context.bindService(Intent(action).setComponent(found.component), conn, Context.BIND_AUTO_CREATE) } catch (_: SecurityException) { false }
        if (!bound) { runCatching { context.unbindService(conn) }; return AgentOutcome.Err(AgentErrorKind.BIND_FAILED) }
        val lock = Any()
        var abandoned = false
        var call: Deferred<AgentOutcome<String>>? = null
        try {
            val raw = withTimeoutOrNull(holdMs.coerceIn(1L, AiProtocol.MAX_HOLD_MS)) {
                val binder = connected.await() ?: return@withTimeoutOrNull AgentOutcome.Err(AgentErrorKind.BIND_FAILED)
                verifyAgain(found)?.let { return@withTimeoutOrNull AgentOutcome.Err(it) }
                val provider = ICosmosProvider.Stub.asInterface(binder)
                call = calls.async {
                    if (synchronized(lock) { abandoned }) return@async AgentOutcome.Err(AgentErrorKind.DEADLINE)
                    try {
                        val init = provider.call(AiProtocol.initializeRequest(INIT_ID, BuildConfig.VERSION_NAME)) ?: return@async AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
                        initError(init)?.let { return@async AgentOutcome.Err(it) }
                        if (synchronized(lock) { abandoned }) return@async AgentOutcome.Err(AgentErrorKind.DEADLINE)
                        val answer = provider.call(request) ?: return@async AgentOutcome.Err(AgentErrorKind.BAD_RESPONSE)
                        AgentOutcome.Ok(answer)
                    } catch (_: DeadObjectException) {
                        AgentOutcome.Err(AgentErrorKind.GONE)
                    } catch (_: RemoteException) {
                        AgentOutcome.Err(AgentErrorKind.GONE)
                    } catch (_: RuntimeException) {
                        AgentOutcome.Err(AgentErrorKind.FAILED)
                    }
                }
                call!!.await()
            } ?: AgentOutcome.Err(AgentErrorKind.DEADLINE)
            val outcome = when (raw) { is AgentOutcome.Ok -> withContext(Dispatchers.Default) { parse(raw.value) }; is AgentOutcome.Err -> raw }
            // Remember which Atom answered, so a one-time-OK is opened in the exact package we bound (debug or release), not a fixed name.
            return if (outcome is AgentOutcome.Err && outcome.error.kind == AgentErrorKind.APPROVAL_REQUIRED)
                AgentOutcome.Err(outcome.error.copy(providerPackage = found.packageName)) else outcome
        } finally {
            synchronized(lock) { abandoned = true }
            call?.cancel()
            runCatching { context.unbindService(conn) }
        }
    }

    /** An `initialize` answer that is a JSON-RPC error (an unidentified or refused caller, for example). */
    private fun initError(response: String): AgentError? {
        val o = runCatching { Json.parseToJsonElement(response) as? JsonObject }.getOrNull() ?: return null
        val e = o["error"] as? JsonObject ?: return null
        return AgentProtocol.mapError(e)
    }

    companion object {
        /** Worst last: a provider with the wrong key is reported before a missing provider before not installed. */
        private val RANK = listOf(AgentErrorKind.NOT_INSTALLED, AgentErrorKind.NO_PROVIDER, AgentErrorKind.UNVERIFIED, AgentErrorKind.CERT_MISMATCH)
        private const val INIT_ID = 0

        /** Two daemon threads for every binder call, in the whole process: a provider that never answers can hold at most two. */
        private val CALL_THREADS = Executors.newFixedThreadPool(2) { r -> Thread(r, "agent-provider-call").apply { isDaemon = true } }.asCoroutineDispatcher()

        private fun installed(pm: PackageManager, pkg: String): Boolean = try { pm.getPackageInfo(pkg, 0); true } catch (_: PackageManager.NameNotFoundException) { false }

        /** The AI role's verify result ([AiErrorKind]) as the matching [AgentErrorKind]; null stays null (it passed). */
        private fun mapVerify(k: AiErrorKind?): AgentErrorKind? = when (k) {
            null -> null
            AiErrorKind.UNVERIFIED -> AgentErrorKind.UNVERIFIED
            else -> AgentErrorKind.CERT_MISMATCH
        }
    }
}
