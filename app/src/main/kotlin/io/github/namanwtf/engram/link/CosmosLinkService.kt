package io.github.namanwtf.engram.link

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import io.github.namanwtf.cosmos.ICosmosProvider
import io.github.namanwtf.engram.BuildConfig
import io.github.namanwtf.engram.core.link.LinkHandler
import io.github.namanwtf.engram.core.link.LinkHost
import io.github.namanwtf.engram.core.link.PacedOutput
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.engram
import java.io.IOException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * The Cosmos Link v1 provider (spec/cosmos-link-v1.md). Anyone can bind; every call is checked on its own: the caller's UID, its
 * packages and their signing certificates, against the pinned allowlist, then against what the user approved. The service does no
 * work between calls: no timer, no wake lock, and the threads that feed files to clients exist only while a file is being sent.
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
            tokens = app.linkTokens, // the one-time file-reading tokens the picture reader mints (D448)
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
                LinkHandler.FileResult.TooLarge -> throw IllegalArgumentException("too_large")
                is LinkHandler.FileResult.Denied -> throw SecurityException(if (r.approvable) "approval_required:${r.dataClass}" else "not_allowed:${r.dataClass}")
                is LinkHandler.FileResult.Ok -> serve(r)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    companion object {
        const val APPROVE_ACTION = "io.github.namanwtf.engram.action.APPROVE_LINK"

        /** At most this many files are being sent at once; another `open` meanwhile is refused (`busy`). */
        const val MAX_OPENS = 4
        /** A client that has not read for this long is cut off. */
        const val WRITE_TIMEOUT_MS = 30_000
        private const val SLICE = 4096 // what a pipe accepts without blocking once it reports room

        /** Threads exist only while a file is being sent (no core threads; an idle one goes after 5 seconds). */
        private val senders = ThreadPoolExecutor(0, MAX_OPENS, 5, TimeUnit.SECONDS, SynchronousQueue()) { r -> Thread(r, "engram-open").apply { isDaemon = true } }

        /**
         * Sends the decrypted file through a pipe, chunk by chunk, so nothing is held in memory but a couple of chunks and nothing
         * touches the disk. Every way out closes both ends of the pipe and the file: a failure to make the pipe, a refused thread, a
         * reader that closes its end (the next write fails), a reader that stops reading (the write times out), a lock (the copy stops).
         */
        private fun serve(file: LinkHandler.FileResult.Ok): ParcelFileDescriptor {
            val pipe = try { ParcelFileDescriptor.createPipe() } catch (e: IOException) { file.close(); throw IllegalStateException("busy") }
            val read = pipe[0]; val write = pipe[1]
            try {
                senders.execute {
                    try {
                        ParcelFileDescriptor.AutoCloseOutputStream(write).use { out -> file.copyTo(PacedOutput(out, SLICE) { waitUntilWritable(write, WRITE_TIMEOUT_MS) }) }
                    } catch (_: Exception) { /* the reader went away, did not read, or Engram locked: nothing more to send */
                    } finally {
                        file.close()
                        runCatching { write.close() }
                    }
                }
            } catch (e: Throwable) { // refused (all senders busy) or anything else: nothing was started
                file.close()
                runCatching { read.close() }; runCatching { write.close() }
                throw if (e is RejectedExecutionException) IllegalStateException("busy") else e
            }
            return read
        }

        /** Waits until the pipe has room for a slice; throws if the reader does not read for [timeoutMs] or has closed its end. */
        private fun waitUntilWritable(pipe: ParcelFileDescriptor, timeoutMs: Int) {
            val p = StructPollfd().apply { fd = pipe.fileDescriptor; events = OsConstants.POLLOUT.toShort() }
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (true) {
                p.revents = 0
                val left = ((deadline - System.nanoTime()) / 1_000_000L).toInt()
                if (left <= 0) throw IOException("the reader is not reading")
                val n = try { Os.poll(arrayOf(p), left) } catch (e: ErrnoException) { if (e.errno == OsConstants.EINTR) continue else throw IOException(e) }
                if (n == 0) throw IOException("the reader is not reading")
                val bad = (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL).toShort().toInt()
                if (p.revents.toInt() and bad != 0) throw IOException("the reader has gone")
                if (p.revents.toInt() and OsConstants.POLLOUT != 0) return
            }
        }
    }
}
