package io.github.namanwtf.engram.link

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.DeadObjectException
import android.os.IBinder
import android.os.RemoteException
import io.github.namanwtf.cosmos.ICosmosProvider
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.core.ai.AiAnswer
import io.github.namanwtf.engram.core.ai.AiError
import io.github.namanwtf.engram.core.ai.AiErrorKind
import io.github.namanwtf.engram.core.ai.AiFlow
import io.github.namanwtf.engram.core.ai.AiInfo
import io.github.namanwtf.engram.core.ai.AiOutcome
import io.github.namanwtf.engram.core.ai.AiPlan
import io.github.namanwtf.engram.core.ai.AiProtocol
import io.github.namanwtf.engram.core.link.PinnedApp
import io.github.namanwtf.engram.core.link.PinnedStanding
import io.github.namanwtf.engram.core.link.TrustPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.Executors

/** Where the AI provider may live: Atom's package, pinned in config/cosmos-trust.json, and in a debug build Atom's debug build (D112). */
object AiTrust {
    const val ATOM_PACKAGE = "io.github.namanwtf.atom"
    const val ATOM_DEBUG_PACKAGE = "io.github.namanwtf.atom.debug"

    fun providers(context: Context): List<PinnedApp> {
        val out = TrustConfig.pinnedApps(context).filter { it.packageName == ATOM_PACKAGE }.map { it.copy(classes = emptySet()) }.toMutableList()
        // A debug build of Engram also trusts a debug build of Atom signed with the same debug key as itself (one developer's machine).
        // This branch is a constant false in release builds, so neither the name nor the package is in the release app.
        if (BuildConfig.DEBUG_TRUST) {
            val self = CallerIdentity.certs(context.packageManager, context.packageName).orEmpty()
            out += PinnedApp("atom (debug build)", ATOM_DEBUG_PACKAGE, self, emptySet())
        }
        return out
    }
}

/**
 * The client side of the AI provider role (spec/cosmos-link-v1-ai.md). Every use starts from a tap: the provider is found in the package
 * manager, checked (meta-data, package and signing certificate against the pinned entry), bound with its explicit component, asked
 * once, and unbound straight after. Nothing is held between uses, nothing runs in the background, and a binding never lasts more than
 * [AiProtocol.MAX_HOLD_MS]. [candidates] are the places a provider may be ([AiTrust.providers]; tests pass their own). [action] is
 * the Cosmos Link action; only the instrumented tests pass another one, for the debug build's fake provider, which must not be a
 * second Link service of Engram's package (a package has exactly one).
 */
class AiClient(
    private val context: Context,
    private val candidates: () -> List<PinnedApp> = { AiTrust.providers(context) },
    private val action: String = AiProtocol.ACTION,
) {
    /** A provider that passed the checks: the package and the service to bind. */
    data class Found(val packageName: String, val component: ComponentName)

    /** What a request came to, and whether its data was handed to the provider (for the audit log). */
    data class Sent<T>(val provider: String, val outcome: AiOutcome<T>, val handedOver: Boolean)

    /** Binder calls run on [CALL_THREADS]: a call that outlives Engram's deadline returns or fails on its own there. */
    private val calls = CoroutineScope(CALL_THREADS + SupervisorJob())

    /**
     * Finds the provider without binding: installed, offering the AI role, signed with the pinned key. The first candidate that passes
     * wins; otherwise the most telling failure (a wrong key before a missing role before not installed).
     */
    suspend fun locate(): AiOutcome<Found> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        var worst = AiErrorKind.NOT_INSTALLED
        fun note(k: AiErrorKind) { if (RANK.indexOf(k) > RANK.indexOf(worst)) worst = k }
        for (app in candidates()) {
            val pkg = app.packageName
            if (!installed(pm, pkg)) continue
            val service = aiService(pm, pkg, action)
            if (service == null) { note(AiErrorKind.NO_AI); continue }
            val why = verify(pm, app) ?: return@withContext AiOutcome.Ok(Found(pkg, service))
            note(why)
        }
        AiOutcome.Err(worst)
    }

    /**
     * "Open in Atom" (D116): Atom's package when it is installed, signed with the pinned key and takes shared text; else null. Works
     * with Atom as released today (its share screen), so it does not need the AI role.
     */
    suspend fun shareTarget(): String? = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        candidates().firstOrNull { app ->
            installed(pm, app.packageName) && verify(pm, app) == null &&
                runCatching { pm.queryIntentActivities(shareIntent(app.packageName, ""), 0).isNotEmpty() }.getOrDefault(false)
        }?.packageName
    }

    /** `ai.info`: bind, ask, unbind. */
    suspend fun info(): Sent<AiInfo> {
        val found = when (val f = locate()) { is AiOutcome.Ok -> f.value; is AiOutcome.Err -> return Sent(AiTrust.ATOM_PACKAGE, f, false) }
        val r = exchange(found, INFO_HOLD_MS, AiProtocol.infoRequest(AiFlow.CALL_ID), { true })
        val outcome = r.first.then { raw -> withContext(Dispatchers.Default) { AiProtocol.parseInfo(raw, AiFlow.CALL_ID) } }
        return Sent(found.packageName, outcome, false)
    }

    /**
     * `ai.generate` for [plan]: bind, ask, check the answer against the plan, unbind. [beforeSend] runs once the provider is found and
     * before anything is bound: it writes the audit row, and when it answers an error (the memory locked, the row could not be written,
     * an item was forgotten) nothing is bound or sent. [mayHandOver] is asked right before the data goes over the binder (an item could
     * have been forgotten meanwhile); [onHandedOver] runs once, just before the data goes, and never after Engram stopped waiting.
     */
    suspend fun generate(
        plan: AiPlan,
        deadlineMs: Long = AiProtocol.DEADLINE_MS,
        beforeSend: suspend (provider: String) -> AiErrorKind? = { null },
        mayHandOver: () -> Boolean = { true },
        onHandedOver: () -> Unit = {},
    ): Sent<AiAnswer> {
        val found = when (val f = locate()) { is AiOutcome.Ok -> f.value; is AiOutcome.Err -> return Sent(AiTrust.ATOM_PACKAGE, f, false) }
        beforeSend(found.packageName)?.let { return Sent(found.packageName, AiOutcome.Err(it), false) }
        val hold = (deadlineMs + BIND_MARGIN_MS).coerceAtMost(AiProtocol.MAX_HOLD_MS)
        val (r, handedOver) = exchange(found, hold, plan.request, mayHandOver, onHandedOver)
        val outcome = r.then { raw -> withContext(Dispatchers.Default) { AiFlow.finish(plan, raw) } }
        return Sent(found.packageName, outcome, handedOver)
    }

    private inline fun <A, B> AiOutcome<A>.then(f: (A) -> AiOutcome<B>): AiOutcome<B> = when (this) { is AiOutcome.Ok -> f(value); is AiOutcome.Err -> this }

    /**
     * Binds [found], says `initialize`, sends [request] and returns the raw answer, all within [holdMs]; then unbinds whatever happened.
     * The second value is true once [request] was handed to the provider. The binder calls run on their own thread (they cannot be
     * interrupted); once Engram stops waiting (deadline, Stop, lock) the exchange is abandoned under [lock] before the unbind, and an
     * abandoned exchange never sends [request], even if `initialize` returns later. [request] is also not sent when [mayHandOver] says no.
     */
    private suspend fun exchange(
        found: Found, holdMs: Long, request: String, mayHandOver: () -> Boolean, onHandedOver: () -> Unit = {},
    ): Pair<AiOutcome<String>, Boolean> {
        val connected = CompletableDeferred<IBinder?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.complete(if (name == found.component) service else null) }
            override fun onServiceDisconnected(name: ComponentName) { connected.complete(null) }
            override fun onBindingDied(name: ComponentName) { connected.complete(null) }
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
        }
        val intent = Intent(action).setComponent(found.component)
        val bound = try { context.bindService(intent, conn, Context.BIND_AUTO_CREATE) } catch (_: SecurityException) { false }
        if (!bound) { runCatching { context.unbindService(conn) }; return AiOutcome.Err(AiErrorKind.BIND_FAILED) to false }
        val lock = Any()
        var abandoned = false
        var handedOver = false
        var r: AiOutcome<String> = AiOutcome.Err(AiErrorKind.DEADLINE)
        var call: Deferred<AiOutcome<String>>? = null
        try {
            r = withTimeoutOrNull(holdMs) {
                val binder = connected.await() ?: return@withTimeoutOrNull AiOutcome.Err(AiErrorKind.BIND_FAILED)
                // checked again now that it runs: the package could have been replaced since it was found
                val again = withContext(Dispatchers.IO) {
                    val app = candidates().firstOrNull { it.packageName == found.packageName }
                    if (app == null) AiErrorKind.CERT_MISMATCH else verify(context.packageManager, app)
                }
                if (again != null) return@withTimeoutOrNull AiOutcome.Err(again)
                val provider = ICosmosProvider.Stub.asInterface(binder)
                call = calls.async {
                    // still in line when Engram gave up (both call threads busy): not even initialize goes
                    if (synchronized(lock) { abandoned }) return@async AiOutcome.Err(AiErrorKind.DEADLINE)
                    try {
                        val init = provider.call(AiProtocol.initializeRequest(AiFlow.INIT_ID, BuildConfig.VERSION_NAME)) ?: return@async AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
                        initError(init)?.let { return@async AiOutcome.Err(it) }
                        val stop = synchronized(lock) {
                            when {
                                abandoned -> AiErrorKind.DEADLINE
                                !mayHandOver() -> AiErrorKind.FORGOTTEN
                                else -> { handedOver = true; onHandedOver(); null }
                            }
                        }
                        if (stop != null) return@async AiOutcome.Err(stop)
                        val answer = provider.call(request) ?: return@async AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
                        AiOutcome.Ok(answer)
                    } catch (_: DeadObjectException) {
                        AiOutcome.Err(AiErrorKind.GONE)
                    } catch (_: RemoteException) {
                        AiOutcome.Err(AiErrorKind.GONE)
                    } catch (_: RuntimeException) {
                        // a provider that throws (SecurityException, IllegalStateException, ...) across the binder
                        AiOutcome.Err(AiErrorKind.FAILED)
                    }
                }
                call!!.await()
            } ?: AiOutcome.Err(AiErrorKind.DEADLINE)
        } finally {
            // first abandon (so a late initialize sends nothing), then drop a call still in line (it never starts), then unbind
            synchronized(lock) { abandoned = true }
            call?.cancel()
            runCatching { context.unbindService(conn) }
        }
        return r to synchronized(lock) { handedOver }
    }

    /** An `initialize` answer that is a JSON-RPC error (an unidentified or refused caller, for example). */
    private fun initError(response: String): AiError? {
        val o = runCatching { Json.parseToJsonElement(response) as? JsonObject }.getOrNull() ?: return null
        val e = o["error"] as? JsonObject ?: return null
        return AiProtocol.mapError(e)
    }

    companion object {
        /** Worst last: a provider with the wrong key is reported before one that is merely missing. */
        private val RANK = listOf(AiErrorKind.NOT_INSTALLED, AiErrorKind.NO_AI, AiErrorKind.UNVERIFIED, AiErrorKind.CERT_MISMATCH)
        const val INFO_HOLD_MS = 10_000L
        private const val BIND_MARGIN_MS = 5_000L

        /**
         * Two daemon threads for every binder call to a provider, in the whole process. A binder call cannot be interrupted, so a
         * provider that never answers holds a thread until its process dies; with two, a hanging provider can hold at most two, and
         * later requests then wait in line and end at their own deadline without sending anything (the exchange is abandoned first).
         */
        private val CALL_THREADS = Executors.newFixedThreadPool(2) { r -> Thread(r, "ai-provider-call").apply { isDaemon = true } }.asCoroutineDispatcher()

        /** An explicit share of plain text to [pkg]: only that app can receive it. */
        fun shareIntent(pkg: String, text: String): Intent = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(pkg).putExtra(Intent.EXTRA_TEXT, text)

        private fun installed(pm: PackageManager, pkg: String): Boolean = try { pm.getPackageInfo(pkg, 0); true } catch (_: PackageManager.NameNotFoundException) { false }

        /**
         * The package's Cosmos Link provider service (meta-data PROVIDER = 1; a package has exactly one) when it also says it is an AI
         * provider (AI = 1); else null. More than one provider service in the package is not trusted: it is not clear which to bind.
         */
        @Suppress("DEPRECATION")
        fun aiService(pm: PackageManager, pkg: String, action: String = AiProtocol.ACTION): ComponentName? {
            val found = runCatching { pm.queryIntentServices(Intent(action).setPackage(pkg), PackageManager.GET_META_DATA) }.getOrDefault(emptyList())
            val providers = found.mapNotNull { it.serviceInfo }.filter { it.packageName == pkg && isOne(it.metaData, AiProtocol.META_PROVIDER) }
            val s = providers.singleOrNull()?.takeIf { isOne(it.metaData, AiProtocol.META_AI) } ?: return null
            return ComponentName(s.packageName, s.name)
        }

        /** Manifest meta-data "1" is read back as the integer 1 by most build tools, sometimes as the string. */
        @Suppress("DEPRECATION")
        private fun isOne(meta: Bundle?, key: String): Boolean {
            val v = meta?.get(key) ?: return false
            return v.toString().trim() == "1"
        }

        /** Null when [app]'s package is signed with one of its pinned keys; else why not. */
        fun verify(pm: PackageManager, app: PinnedApp): AiErrorKind? {
            if (app.certSha256.isEmpty()) return AiErrorKind.UNVERIFIED
            val certs = CallerIdentity.certs(pm, app.packageName) ?: return AiErrorKind.CERT_MISMATCH
            return when (TrustPolicy(listOf(app)).standing(app.packageName, certs)) {
                is PinnedStanding.Genuine -> null
                is PinnedStanding.Impersonator -> AiErrorKind.CERT_MISMATCH
                PinnedStanding.Other -> AiErrorKind.UNVERIFIED
            }
        }
    }
}
