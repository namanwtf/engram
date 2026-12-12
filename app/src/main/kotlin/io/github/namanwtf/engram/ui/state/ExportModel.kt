package io.github.namanwtf.engram.ui.state

import android.net.Uri
import android.provider.DocumentsContract
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.crypto.Recovery
import io.github.namanwtf.engram.core.export.ExportException
import io.github.namanwtf.engram.core.export.Exporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.time.LocalDate

/** Where an export is. Each step waits for the person or for Android; nothing is written before [Writing]. */
sealed interface ExportStage {
    data object Idle : ExportStage
    /** Asking Android who is holding the phone (biometric or screen lock). */
    data object Authenticating : ExportStage
    /** Typing the 17 words. [problem] says why the last try was not accepted. */
    data class Phrase(val problem: PhraseProblem? = null, val checking: Boolean = false) : ExportStage
    /** The system file picker is (about to be) open: the person chooses where the file goes. */
    data object ChooseFile : ExportStage
    /** Writing the file; then ([checking]) reading it back from its place and authenticating every byte of it. */
    data class Writing(val fraction: Float, val checking: Boolean = false) : ExportStage
    /** Written, closed, read back and checked. */
    data class Done(val items: Long, val files: Long) : ExportStage
    data class Failed(val message: Int) : ExportStage
}

enum class PhraseProblem { NOT_A_PHRASE, NOT_THIS_MEMORY }

/**
 * Export, step by step: the person proves who they are with the screen lock; the file is keyed by the backup words the memory keeps
 * (D106, which replaces typing them, D91; a memory that keeps none has them typed and checked against the recovery copy of the key);
 * then they choose a place with the system file
 * picker (no storage permission), and the file is written by a coroutine in the open session with progress and cancel. Locking cancels
 * it. Once the document is closed it is read back from its place and authenticated from end to end; only then is the export logged
 * and shown as done. A cancelled, failed or unreadable export deletes the document. The export root lives only in this object, from
 * the phrase check to the end of the export, and is zeroed then.
 */
class ExportModel(private val c: AppController, private val scope: CoroutineScope) {
    private val _stage = MutableStateFlow<ExportStage>(ExportStage.Idle)
    val stage: StateFlow<ExportStage> = _stage

    private var exportRoot: ByteArray? = null
    private var job: Job? = null
    private var authClaimed = false
    private var pickerClaimed = false

    init {
        // the session's scope ends when the memory locks: the key goes with it
        scope.coroutineContext[Job]?.invokeOnCompletion { wipe() }
    }

    fun start() {
        if (_stage.value !is ExportStage.Idle && _stage.value !is ExportStage.Done && _stage.value !is ExportStage.Failed) return
        authClaimed = false; pickerClaimed = false
        _stage.value = ExportStage.Authenticating
    }

    /** True once per authentication step: the screen asks Android exactly once, even after a rotation or a fold. */
    fun claimAuth(): Boolean = (_stage.value == ExportStage.Authenticating && !authClaimed).also { if (it) authClaimed = true }

    /**
     * The screen lock said yes. The export is keyed by the backup words this memory keeps (D106), so nothing is typed; a memory that
     * keeps none (made by 0.1.0) asks for them to be typed, as before.
     */
    fun onAuthenticated() {
        if (_stage.value != ExportStage.Authenticating) return
        scope.launch {
            val key = withContext(Dispatchers.IO) { c.vault.storedExportRoot() }
            if (_stage.value != ExportStage.Authenticating) { key?.fill(0); return@launch }
            if (key == null) { _stage.value = ExportStage.Phrase(); return@launch }
            wipe(); exportRoot = key
            pickerClaimed = false
            _stage.value = ExportStage.ChooseFile
        }
    }

    fun onAuthFailed(problem: AuthProblem?) {
        if (_stage.value != ExportStage.Authenticating) return
        _stage.value = if (problem == null) ExportStage.Idle else ExportStage.Failed(R.string.export_failed_auth)
    }

    fun submitPhrase(phrase: String) {
        val st = _stage.value
        if (st !is ExportStage.Phrase || st.checking) return
        _stage.value = ExportStage.Phrase(checking = true)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                val wellFormed = Recovery.fromPhrase(phrase)?.let { it.fill(0); true } ?: false
                if (!wellFormed) PhraseProblem.NOT_A_PHRASE to null
                else c.vault.exportRootFor(phrase)?.let { null to it } ?: (PhraseProblem.NOT_THIS_MEMORY to null)
            }
            if (_stage.value !is ExportStage.Phrase) { result.second?.fill(0); return@launch }
            val key = result.second
            if (key == null) { _stage.value = ExportStage.Phrase(problem = result.first); return@launch }
            wipe(); exportRoot = key
            pickerClaimed = false
            _stage.value = ExportStage.ChooseFile
        }
    }

    /** True once per file choice: the screen opens the picker exactly once. */
    fun claimPicker(): Boolean = (_stage.value == ExportStage.ChooseFile && !pickerClaimed).also { if (it) pickerClaimed = true }

    /** No app on this phone opens the system file picker: nothing can be exported, and the person is told why. */
    fun pickerUnavailable() {
        if (_stage.value != ExportStage.ChooseFile) return
        wipe()
        _stage.value = ExportStage.Failed(R.string.export_no_picker)
    }

    /** A name for the file, offered in the picker. */
    fun suggestedName(): String = "engram-" + LocalDate.now() + ".engram"

    /** The picker answered: a document to write into, or null when the person backed out. */
    fun onTarget(uri: Uri?) {
        if (_stage.value != ExportStage.ChooseFile) return
        val key = exportRoot
        if (uri == null || key == null) { cancel(); return }
        _stage.value = ExportStage.Writing(0f)
        job = scope.launch(Dispatchers.IO) {
            val s = c.vault.session
            var outcome: ExportStage = ExportStage.Failed(R.string.export_failed)
            try {
                if (s == null) throw ExportException(ExportException.Reason.CANCELLED, "locked")
                val resolver = c.app.contentResolver
                val stillMine = { !isActive || c.vault.session !== s }
                var shown = -1
                fun show(fraction: Float, checking: Boolean) {
                    val pct = (fraction.coerceIn(0f, 1f) * 100).toInt() + if (checking) 1000 else 0
                    if (pct != shown) { shown = pct; _stage.value = ExportStage.Writing((pct % 1000) / 100f, checking) }
                }
                // 1. write, and close the document: only a closed document has reached its place
                val raw = runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull() ?: resolver.openOutputStream(uri, "w") ?: error("no stream")
                val counted = CountingOutput(raw)
                val summary = BufferedOutputStream(counted, 1 shl 16).use { out ->
                    Exporter(s.store).export(
                        key, out,
                        progress = { done, total -> show(if (total <= 0) 1f else done.toFloat() / total, false) },
                        cancelled = stillMine,
                    )
                }
                // 2. read it back from where it went and authenticate all of it: what the provider kept is a whole export
                val length = counted.count
                try {
                    (resolver.openInputStream(uri) ?: error("no stream")).use { input ->
                        Exporter.verify(BufferedInputStream(input, 1 shl 16), key, summary.exportId, progress = { n -> show(if (length <= 0) 1f else n.toFloat() / length, true) }, cancelled = stillMine)
                    }
                } catch (e: ExportException) {
                    throw if (e.reason == ExportException.Reason.CANCELLED) e else ReadBackFailed(e)
                } catch (e: java.io.IOException) {
                    throw ReadBackFailed(e)
                }
                // 3. only now does it count as exported
                synchronized(s.store.lock) { if (c.vault.session === s) Exporter(s.store).logExported(summary) }
                outcome = ExportStage.Done(summary.items, summary.files)
            } catch (e: CancellationException) {
                outcome = ExportStage.Idle
            } catch (e: ReadBackFailed) {
                outcome = ExportStage.Failed(R.string.export_failed_check)
            } catch (e: ExportException) {
                outcome = when (e.reason) {
                    ExportException.Reason.CANCELLED -> ExportStage.Idle
                    ExportException.Reason.STORED_DAMAGED -> ExportStage.Failed(R.string.export_failed_stored)
                    else -> ExportStage.Failed(R.string.export_failed)
                }
            } catch (e: Exception) {
                outcome = ExportStage.Failed(if (e is java.io.IOException || e is SecurityException) R.string.export_failed_write else R.string.export_failed)
            } finally {
                wipe()
                // a file that is not complete and checked is of no use to anyone: take it away again
                if (outcome !is ExportStage.Done) runCatching { DocumentsContract.deleteDocument(c.app.contentResolver, uri) }
            }
            _stage.value = outcome
            if (outcome is ExportStage.Done) c.changed() // the audit log has a new row
            if (outcome == ExportStage.Idle) c.message(R.string.export_cancelled)
        }
    }

    /** Stops whatever step this is; a running export stops at its next record and its file is deleted. */
    fun cancel() {
        val j = job
        if (_stage.value is ExportStage.Writing && j != null) { j.cancel(); return }
        wipe()
        _stage.value = ExportStage.Idle
    }

    fun dismiss() { if (_stage.value is ExportStage.Done || _stage.value is ExportStage.Failed) _stage.value = ExportStage.Idle }

    private fun wipe() { exportRoot?.fill(0); exportRoot = null }

    /** The written file did not read back as a whole export. */
    private class ReadBackFailed(cause: Throwable) : Exception(cause)

    /** Counts the bytes that went to the document, for the progress of the read-back. */
    private class CountingOutput(out: java.io.OutputStream) : java.io.FilterOutputStream(out) {
        var count = 0L
            private set
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
    }
}
