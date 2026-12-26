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
import io.github.namanwtf.engram.core.ai.AiReadText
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
 * The client side of the AI provider role (spec/cosmos-link-v1-ai.md). A tap's request ([generate], [info]): the provider is found in
 * the package manager, checked (meta-data, package and signing certificate against the pinned entry), bound with its explicit
 * component, asked once, and unbound straight after; such a binding never lasts more than [AiProtocol.MAX_HOLD_MS]. The digests of
 * captures ([batch], D390) bind once for up to twenty requests while Engram is open, and let go the moment it leaves the foreground or
 * locks. Nothing is held between uses and nothing runs in the background. [candidates] are the places a provider may be ([AiTrust.providers]; tests pass their own). [action] is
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

    /**
     * One binding for many requests (D390): Atom is found and checked, bound with its explicit component, checked again, asked
     * `initialize` and `ai.info` once, and then [block] makes its requests through the [Batch], one at a time. The binding is let go
     * when [block] returns, fails or is cancelled (Engram went to the background, locked, or the switch was turned off), and at the
     * latest after [holdMs]. Every D112 guarantee of a single request holds for each request of the batch: the certificate is checked
     * again right before each, a request that Engram stopped waiting for never sends its data (the abandoned mark), and the binder
     * calls run on the two [CALL_THREADS]. Unless [allowCloud] (D418), an Atom whose `ai.info` lists no model on this phone is not
     * asked at all ([AiErrorKind.CLOUD_REFUSED]: not set up for on-device AI); with it, any model Atom lists will do.
     */
    suspend fun <T> batch(holdMs: Long = BATCH_HOLD_MS, allowCloud: Boolean = false, block: suspend (Batch) -> T): AiOutcome<T> {
        val found = when (val f = locate()) { is AiOutcome.Ok -> f.value; is AiOutcome.Err -> return f }
        val connected = CompletableDeferred<IBinder?>()
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.complete(if (name == found.component) service else null) }
            override fun onServiceDisconnected(name: ComponentName) { connected.complete(null) }
            override fun onBindingDied(name: ComponentName) { connected.complete(null) }
            override fun onNullBinding(name: ComponentName) { connected.complete(null) }
        }
        val bound = try { context.bindService(Intent(action).setComponent(found.component), conn, Context.BIND_AUTO_CREATE) } catch (_: SecurityException) { false }
        if (!bound) { runCatching { context.unbindService(conn) }; return AiOutcome.Err(AiErrorKind.BIND_FAILED) }
        val b = Batch(found)
        try {
            return withTimeoutOrNull(holdMs) {
                val binder = withTimeoutOrNull(INFO_HOLD_MS) { connected.await() } ?: return@withTimeoutOrNull AiOutcome.Err(AiErrorKind.BIND_FAILED)
                verifyAgain(found)?.let { return@withTimeoutOrNull AiOutcome.Err(it) }
                b.binder = ICosmosProvider.Stub.asInterface(binder)
                val init = b.call(AiProtocol.initializeRequest(AiFlow.INIT_ID, BuildConfig.VERSION_NAME), INFO_HOLD_MS)
                when (init) {
                    is AiOutcome.Err -> return@withTimeoutOrNull init
                    is AiOutcome.Ok -> initError(init.value)?.let { return@withTimeoutOrNull AiOutcome.Err(it) }
                }
                val info = when (val r = b.call(AiProtocol.infoRequest(AiFlow.CALL_ID), INFO_HOLD_MS)) {
                    is AiOutcome.Err -> return@withTimeoutOrNull r
                    is AiOutcome.Ok -> withContext(Dispatchers.Default) { AiProtocol.parseInfo(r.value, AiFlow.CALL_ID) }
                }
                when (info) {
                    is AiOutcome.Err -> info
                    is AiOutcome.Ok -> if ((if (allowCloud) info.value.models else info.value.onDevice).isEmpty()) AiOutcome.Err(AiErrorKind.CLOUD_REFUSED) else {
                        b.info = info.value
                        AiOutcome.Ok(block(b))
                    }
                }
            } ?: AiOutcome.Err(AiErrorKind.DEADLINE)
        } finally {
            // first close the batch (a request still in line, or a late answer, sends nothing more), then unbind
            b.close()
            runCatching { context.unbindService(conn) }
        }
    }

    /**
     * The requests of one [batch]. [generate] is the single request's [generate] over the batch's binding: it checks the certificate
     * again, writes the audit row through [beforeSend] before anything goes, asks [mayHandOver] right before the data goes, and gives
     * up at [deadlineMs] (and a little more for the binder), or at [waitMs] when it is given: the digests wait longer than one model
     * call of Atom's (D418). A request given up on is abandoned and never sends its data afterwards.
     */
    inner class Batch internal constructor(private val found: Found) {
        val provider get() = found.packageName
        /** What Atom said it has; set before the batch's block runs. */
        lateinit var info: AiInfo
            internal set
        internal var binder: ICosmosProvider? = null
        private val lock = Any()
        private var closed = false

        internal fun close() = synchronized(lock) { closed = true }

        /** One binder call within [waitMs], or an error; nothing is called once the batch is closed. */
        internal suspend fun call(request: String, waitMs: Long, beforeCall: () -> AiErrorKind? = { null }): AiOutcome<String> {
            val p = binder ?: return AiOutcome.Err(AiErrorKind.BIND_FAILED)
            val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
            val d = calls.async {
                val stop = synchronized(lock) { if (closed || abandoned.get()) AiErrorKind.DEADLINE else beforeCall() }
                if (stop != null) return@async AiOutcome.Err(stop)
                try {
                    p.call(request)?.let { AiOutcome.Ok(it) } ?: AiOutcome.Err(AiErrorKind.BAD_RESPONSE)
                } catch (_: DeadObjectException) {
                    AiOutcome.Err(AiErrorKind.GONE)
                } catch (_: RemoteException) {
                    AiOutcome.Err(AiErrorKind.GONE)
                } catch (_: RuntimeException) {
                    AiOutcome.Err(AiErrorKind.FAILED)
                }
            }
            try {
                return withTimeoutOrNull(waitMs) { d.await() } ?: AiOutcome.Err(AiErrorKind.DEADLINE)
            } finally {
                // under the batch's lock, so a call that has not started yet sees it before it hands anything over
                synchronized(lock) { abandoned.set(true) }
                d.cancel()
            }
        }

        suspend fun generate(
            plan: AiPlan,
            deadlineMs: Long = AiProtocol.DEADLINE_MS,
            beforeSend: suspend (provider: String) -> AiErrorKind? = { null },
            mayHandOver: () -> Boolean = { true },
            onHandedOver: () -> Unit = {},
            waitMs: Long? = null,
        ): Sent<AiAnswer> {
            verifyAgain(found)?.let { return Sent(found.packageName, AiOutcome.Err(it), false) }
            beforeSend(found.packageName)?.let { return Sent(found.packageName, AiOutcome.Err(it), false) }
            var handedOver = false
            val r = call(plan.request, waitMs ?: (deadlineMs + CALL_MARGIN_MS).coerceAtMost(AiProtocol.MAX_HOLD_MS)) {
                if (!mayHandOver()) AiErrorKind.FORGOTTEN else { handedOver = true; onHandedOver(); null }
            }
            val outcome = r.then { raw -> withContext(Dispatchers.Default) { AiFlow.finish(plan, raw) } }
            return Sent(found.packageName, outcome, synchronized(lock) { handedOver })
        }

        /**
         * `ai.read_text` over the batch's binding (D360/D448): the certificate is checked again, then the one-time capability URI in
         * [input] is sent. No picture bytes cross here — the provider fetches them itself through Engram's `open(uri)`, which redeems the
         * token. Only `on_device_only` is ever asked (set by [AiProtocol.readTextRequest]); the answer is checked to have run on-device
         * ([AiProtocol.parseReadText]). [onHandedOver] runs once, just before the request goes.
         */
        suspend fun readText(
            input: String, mime: String, languages: List<String>,
            deadlineMs: Long = AiProtocol.DEADLINE_MS,
            onHandedOver: () -> Unit = {},
        ): Sent<AiReadText> {
            verifyAgain(found)?.let { return Sent(found.packageName, AiOutcome.Err(it), false) }
            val request = AiProtocol.readTextRequest(AiFlow.CALL_ID, input, mime, languages, deadlineMs)
                ?: return Sent(found.packageName, AiOutcome.Err(AiErrorKind.TOO_LARGE), false)
            var handedOver = false
            val r = call(request, (deadlineMs + CALL_MARGIN_MS).coerceAtMost(AiProtocol.MAX_HOLD_MS)) { handedOver = true; onHandedOver(); null }
            val outcome = r.then { raw -> withContext(Dispatchers.Default) { AiProtocol.parseReadText(raw, AiFlow.CALL_ID) } }
            return Sent(found.packageName, outcome, synchronized(lock) { handedOver })
        }
    }

    /** The package checked again now that it is used: it could have been replaced since it was found. Null when it still passes. */
    private suspend fun verifyAgain(found: Found): AiErrorKind? = withContext(Dispatchers.IO) {
        val app = candidates().firstOrNull { it.packageName == found.packageName }
        if (app == null) AiErrorKind.CERT_MISMATCH else verify(context.packageManager, app)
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
        /** What a request of a batch waits beyond the deadline it gave Atom (the answer still has to cross the binder). */
        private const val CALL_MARGIN_MS = 2_000L
        /**
         * The longest a batch keeps Atom bound: twenty digest requests of the longest wait (130 seconds, D418) and the set-up. In
         * practice it ends far sooner: when its requests are done, or the moment Engram goes to the background or locks (D390).
         */
        const val BATCH_HOLD_MS = 45 * 60_000L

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
