package io.github.namanwtf.engram.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.engram
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** The rows of the phone's call log from a time on, oldest first. An interface so the reader is tested without a phone. */
fun interface CallLogRows {
    fun since(from: Long, limit: Int): List<CallLogRow>
}

/** The provider's columns, mapped to [CallLogRow] (checked with a MatrixCursor on a device). */
object CallLogColumns {
    val PROJECTION = arrayOf(CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME, CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION)

    fun rows(c: Cursor, limit: Int): List<CallLogRow> {
        val out = ArrayList<CallLogRow>()
        val id = c.getColumnIndexOrThrow(CallLog.Calls._ID); val number = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
        val name = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME); val type = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
        val date = c.getColumnIndexOrThrow(CallLog.Calls.DATE); val duration = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
        while (out.size < limit && c.moveToNext()) {
            out += CallLogRow(
                c.getLong(id), if (c.isNull(number)) "" else c.getString(number).orEmpty(), if (c.isNull(name)) null else c.getString(name),
                c.getInt(type), c.getLong(date), if (c.isNull(duration)) 0 else c.getLong(duration),
            )
        }
        return out
    }
}

/** The Android call log, read only: number, cached name, type, time and duration. Never anything else. */
class AndroidCallLog(private val context: Context) : CallLogRows {
    override fun since(from: Long, limit: Int): List<CallLogRow> =
        context.contentResolver.query(CallLog.Calls.CONTENT_URI, CallLogColumns.PROJECTION, "${CallLog.Calls.DATE} >= ?", arrayOf(from.toString()), "${CallLog.Calls.DATE} ASC")
            ?.use { CallLogColumns.rows(it, limit) } ?: emptyList()
}

/**
 * One read of the call log (D140), with no Android types: the rows since the cursor (the first read goes 30 days back), each one that is
 * not in a pause becomes a capture through the normal path, and the cursor moves to the newest call seen. A call the person forgot stays
 * forgotten (its key is remembered by the store); a call already kept and unchanged is skipped by the store.
 */
object CallLogReader {
    /** The most rows one read takes; the rest is read next time (the cursor moved). */
    const val MAX_ROWS = 2_000

    data class Result(val stored: Int, val cursor: Long?)

    fun read(rows: CallLogRows, cursor: Long?, now: Long, paused: (Long) -> Boolean, capture: (NewCapture) -> CaptureResult): Result {
        val from = CallRules.readFrom(cursor, now)
        val list = rows.since(from, MAX_ROWS).sortedBy { it.date }
        var stored = 0
        var newest = cursor
        for (row in list) {
            if (row.date > now + FUTURE_SLACK_MS) continue // a clock gone wrong must not push the cursor into the future
            newest = maxOf(newest ?: row.date, row.date)
            if (paused(row.date)) continue
            val c = CallRules.capture(row) ?: continue
            when (val r = capture(c)) {
                is CaptureResult.Stored -> if (r.change != CaptureResult.Change.UNCHANGED) stored++
                is CaptureResult.Refused -> if (r.reason != io.github.namanwtf.engram.core.store.MemoryStore.FORGOTTEN) return Result(stored, cursor) // switched off meanwhile
            }
        }
        return Result(stored, newest)
    }

    private const val FUTURE_SLACK_MS = 60_000L
}

/**
 * Calls (D140): read while Engram is open and unlocked, never in the background. A read happens when the memory opens, when the person
 * comes back to Engram, when the source is switched on, and while the process is alive and the memory is open, when the call log
 * changes (a ContentObserver: Android calls it, nothing polls). Each read goes through [CallLogReader] and the store.
 */
object CallLogSource {
    private val running = AtomicBoolean(false)
    private val again = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "engram-calls").apply { isDaemon = true } }
    @Volatile private var observer: ContentObserver? = null

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) == PackageManager.PERMISSION_GRANTED

    /** Reads the new calls now (the open memory is needed; a source that is off reads nothing). Returns how many were kept, or null. */
    fun readNow(context: Context, rows: CallLogRows = AndroidCallLog(context.applicationContext)): Int? {
        if (!hasAccess(context)) return null
        if (!running.compareAndSet(false, true)) { again.set(true); return null }
        try {
            var total = 0
            do {
                again.set(false)
                total += readOnce(context, rows) ?: return null
            } while (again.get())
            return total
        } finally { running.set(false) }
    }

    private fun readOnce(context: Context, rows: CallLogRows): Int? {
        val app = context.engram
        val s = app.vault.session ?: return null
        val cursor = synchronized(s.store.lock) {
            if (app.vault.session !== s || !s.store.consents.isEnabled(CallRules.CONSENT)) return null
            s.store.local.callCursor()
        }
        val pauses = SourcePauses(context).book(CaptureSource.CALL_LOG.wire)
        val r = runCatching {
            CallLogReader.read(rows, cursor, System.currentTimeMillis(), pauses::pausedAt) { c -> s.store.capture(c) }
        }.getOrNull() ?: return null
        if (r.cursor != null && r.cursor != cursor && app.vault.session === s) runCatching { s.store.local.setCallCursor(r.cursor) }
        return r.stored
    }

    fun readAsync(context: Context, done: (Int?) -> Unit = {}) { worker.execute { done(runCatching { readNow(context) }.getOrNull()) } }

    /**
     * Watches the call log while the process lives and the source is on (and stops when it is off). A change is read only while the memory
     * is open; otherwise it waits for the next unlock.
     */
    fun observe(context: Context, on: Boolean) {
        val app = context.applicationContext
        synchronized(this) {
            val current = observer
            if (on && current == null && hasAccess(app)) {
                val o = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) { if (app.engram.vault.session != null) readAsync(app) }
                }
                runCatching { app.contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, o) }.onSuccess { observer = o }
            } else if (!on && current != null) {
                runCatching { app.contentResolver.unregisterContentObserver(current) }
                observer = null
            }
        }
    }
}
