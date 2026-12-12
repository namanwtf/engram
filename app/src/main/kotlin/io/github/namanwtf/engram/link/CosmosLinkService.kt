package io.github.namanwtf.engram.link

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import io.github.namanwtf.cosmos.ICosmosProvider
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.core.link.LinkHandler
import io.github.namanwtf.engram.core.link.LinkHost
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.engram

/**
 * The Cosmos Link v1 provider (spec/cosmos-link-v1.md). Anyone can bind; every call is checked on its own: the caller's UID, its
 * packages and their signing certificates, against the pinned allowlist, then against what the user approved. The service does no
 * work between calls: no thread, no timer, no wake lock. Clients bind when they need it and unbind after 60 seconds idle.
 */
class CosmosLinkService : Service() {
    private val handler by lazy {
        val app = engram
        LinkHandler(
            host = object : LinkHost {
                override fun store(): MemoryStore? = app.vault.session?.store
                override fun enqueue(capture: NewCapture) = app.vault.enqueue(capture)
            },
            trust = TrustConfig.policy(this),
            serverVersion = BuildConfig.VERSION_NAME,
            approveAction = APPROVE_ACTION,
        )
    }

    private val binder = object : ICosmosProvider.Stub() {
        override fun call(request: String?): String {
            if (request == null) throw IllegalArgumentException("request")
            return handler.handle(request, CallerIdentity.of(this@CosmosLinkService, Binder.getCallingUid()))
        }

        override fun open(uri: String?): ParcelFileDescriptor? {
            if (uri == null) throw IllegalArgumentException("uri")
            val caller = CallerIdentity.of(this@CosmosLinkService, Binder.getCallingUid())
            return when (val r = handler.openFile(uri, caller)) {
                LinkHandler.FileResult.NotFound -> null
                LinkHandler.FileResult.Locked -> throw IllegalStateException("locked")
                is LinkHandler.FileResult.Denied -> throw SecurityException(if (r.approvable) "approval_required:${r.dataClass}" else "not_allowed:${r.dataClass}")
                is LinkHandler.FileResult.Ok -> {
                    // a pipe fed from memory: the decrypted bytes never touch the disk
                    val pipe = ParcelFileDescriptor.createPipe()
                    Thread {
                        ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out -> try { out.write(r.bytes) } catch (_: Exception) { /* the reader went away */ } }
                    }.start()
                    pipe[0]
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    companion object { const val APPROVE_ACTION = "io.github.namanwtf.engram.action.APPROVE_LINK" }
}
