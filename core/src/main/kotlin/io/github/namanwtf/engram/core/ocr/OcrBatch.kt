package io.github.namanwtf.engram.core.ocr

import io.github.namanwtf.engram.core.store.MemoryStore

/** How reading the pictures of one item ended. */
sealed interface OcrOutcome {
    data class Read(val characters: Int, val confidence: Float) : OcrOutcome
    data object NothingFound : OcrOutcome
    data object NoPicture : OcrOutcome
    /** OCR cannot run now (models missing, or they could not be opened): the job stays queued, nothing is counted against it. */
    data object NotReady : OcrOutcome
    data object Locked : OcrOutcome
    /** A recogniser and its dictionary do not fit together: nothing is stored, the job stays queued until the files are replaced. */
    data class Mismatch(val script: OcrScript?, val modelClasses: Int? = null) : OcrOutcome
    /**
     * A network failed while it ran (the runtime refused it, or its output had the wrong shape): a problem of the model, not of the
     * picture. [script] is the recogniser's, null for the detector. The run ends and the job stays queued.
     */
    data class ModelFailed(val script: OcrScript?, val why: String) : OcrOutcome
    /** The picture did not fit in the memory free right now: tried again later, a few times. */
    data class TooLarge(val why: String) : OcrOutcome
    /** This item's picture could not be read (a missing or damaged file): counted as a try, failed after a few. */
    data class Failed(val why: String) : OcrOutcome
}

/**
 * The order of work of one OCR run, apart from Android so it is tested on the JVM: each queued item once, stop at the first outcome that
 * says nothing more can be read now (models missing or failing), count a too-large or unreadable picture as a try (failed after
 * [MAX_ATTEMPTS]), so one bad item can neither stop the queue behind it nor loop for ever.
 */
object OcrBatch {
    const val MAX_ATTEMPTS = 3

    interface Jobs {
        /** Item ids with a queued OCR job, oldest first; null when the memory locked. */
        fun pending(): List<String>?
        /** False when the job is no longer waiting (read on demand while this run was going). */
        fun stillPending(itemId: String): Boolean = true
        /** Counts one try; returns false when the job has now used its tries and was marked failed. */
        fun retry(itemId: String, why: String, maxAttempts: Int): Boolean
    }

    data class Summary(val read: Int, val retried: Int, val failed: Int, val stoppedBy: OcrOutcome?)

    fun run(jobs: Jobs, shouldStop: () -> Boolean, read: (String) -> OcrOutcome): Summary {
        val pending = jobs.pending() ?: return Summary(0, 0, 0, OcrOutcome.Locked)
        val seen = HashSet<String>()
        var done = 0; var retried = 0; var failed = 0
        for (id in pending) {
            if (!seen.add(id)) continue // read once per run, even if it was queued twice
            if (shouldStop()) return Summary(done, retried, failed, OcrOutcome.Locked)
            if (!jobs.stillPending(id)) continue // read on demand meanwhile
            when (val o = read(id)) {
                is OcrOutcome.Read, OcrOutcome.NothingFound, OcrOutcome.NoPicture -> done++
                OcrOutcome.Locked, OcrOutcome.NotReady, is OcrOutcome.Mismatch, is OcrOutcome.ModelFailed -> return Summary(done, retried, failed, o)
                is OcrOutcome.TooLarge -> { retried++; if (!jobs.retry(id, o.why, MAX_ATTEMPTS)) failed++ }
                is OcrOutcome.Failed -> { retried++; if (!jobs.retry(id, o.why, MAX_ATTEMPTS)) failed++ }
            }
        }
        return Summary(done, retried, failed, null)
    }
}

/** What opening a model file showed, kept per installed file (its stored name). */
data class ModelProbe(
    /** False when ONNX Runtime refused the file. */
    val opened: Boolean,
    /** Tokens of the character list inside the model (its `character` metadata), null when it has none. */
    val embeddedTokens: Int? = null,
    /** The recogniser's number of output classes when the model states it, null when it is only known at the first run. */
    val classes: Int? = null,
)

/** What is known about one chosen script's recogniser. */
data class RecognizerFacts(
    val script: OcrScript,
    val installed: Boolean,
    /** Tokens of the imported dictionary file, null when there is none (or it cannot be read). */
    val dictionaryTokens: Int?,
    /** Null until the model has been opened once. */
    val probe: ModelProbe?,
)

sealed interface OcrReadiness {
    /** [scripts] can be read. [unusable] were chosen and installed but cannot be used (a mismatch, no dictionary, a broken file). */
    data class Ready(val scripts: List<OcrScript>, val unusable: List<OcrScript> = emptyList()) : OcrReadiness
    /** Files to import (model ids: the detector, recognisers, or the dictionary of a recogniser that carries none). */
    data class Missing(val ids: List<String>) : OcrReadiness
    /** Every installed recogniser has a dictionary that does not match it. */
    data class Mismatch(val scripts: List<OcrScript>) : OcrReadiness
    /** ONNX Runtime could not open these files: they must be imported again. */
    data class Broken(val ids: List<String>) : OcrReadiness

    companion object {
        /**
         * A recogniser is usable when its file opens, it has a character list (imported, or inside the model), and when the model states
         * its class count, that count is the list plus blank and space. A recogniser whose model was not opened yet counts only with an
         * imported dictionary (the class count is then checked at the first run).
         */
        fun of(
            detectorInstalled: Boolean, detectorProbe: ModelProbe?, recognizers: List<RecognizerFacts>,
            detectorId: String, recognizerId: (OcrScript) -> String, dictionaryId: (OcrScript) -> String,
        ): OcrReadiness {
            val usable = ArrayList<OcrScript>(); val mismatched = ArrayList<OcrScript>(); val broken = ArrayList<String>(); val missing = ArrayList<String>()
            val noDictionary = ArrayList<OcrScript>()
            if (!detectorInstalled) missing += detectorId else if (detectorProbe?.opened == false) broken += detectorId
            for (r in recognizers) {
                if (!r.installed) { missing += recognizerId(r.script); continue }
                if (r.probe?.opened == false) { broken += recognizerId(r.script); continue }
                val tokens = r.dictionaryTokens ?: r.probe?.embeddedTokens
                if (tokens == null) { missing += dictionaryId(r.script); noDictionary += r.script; continue }
                val classes = r.probe?.classes
                if (classes != null && classes != tokens + 2) { mismatched += r.script; continue }
                usable += r.script
            }
            return when {
                detectorId in broken -> Broken(broken)
                usable.isEmpty() && broken.isNotEmpty() -> Broken(broken)
                usable.isEmpty() && mismatched.isNotEmpty() && missing.none { it == detectorId } -> Mismatch(mismatched)
                usable.isEmpty() || detectorId in missing -> Missing(missing.filter { id -> id == detectorId || usable.isEmpty() })
                else -> Ready(usable, mismatched + noDictionary + recognizers.filter { recognizerId(it.script) in broken }.map { it.script })
            }
        }
    }
}

/** A network failed while running (refused by the runtime, or an output of the wrong shape). [script] is null for the detector. */
class ModelRunFailure(val script: OcrScript?, message: String, cause: Throwable? = null) : RuntimeException(message, cause)

/**
 * Reads the pictures of one item and files the text through [MemoryStore.setImageText]. Apart from Android so the handling of what can
 * go wrong is tested on the JVM: a missing or damaged picture file, too little memory, a model that fails, a dictionary that does
 * not fit. Store calls go through [StoreAccess.on], which returns null when the memory locked meanwhile (and holds the store's lock only for that
 * call, never while the networks run).
 */
object OcrItem {
    /** The open store, or null from [on] when the memory locked. */
    interface StoreAccess {
        fun <T> on(block: MemoryStore.() -> T): T?
    }

    fun read(
        access: StoreAccess,
        itemId: String,
        modelId: String,
        stop: () -> Boolean,
        recognise: (ByteArray, () -> Boolean) -> OcrResult?,
    ): OcrOutcome {
        fun <T> store(block: MemoryStore.() -> T): T? = access.on(block)
        val item = try { store { getItem(itemId) } } catch (_: OutOfMemoryError) { return OcrOutcome.TooLarge("OutOfMemoryError") }
            catch (e: Exception) { return OcrOutcome.Failed("unreadable: " + e.javaClass.simpleName) }
            ?: return if (stop()) OcrOutcome.Locked else OcrOutcome.NoPicture
        val pictures = item.attachments.filter { it.kind == "image" }
        if (pictures.isEmpty()) {
            // nothing to read: the job is done. A screenshot whose image was removed (D193) keeps the reading it had.
            store { if (recognizedText(itemId).isEmpty()) setImageText(itemId, null, "", 0f, "none") else closeJob(itemId, MemoryStore.JOB_OCR) }
            return OcrOutcome.NoPicture
        }
        val results = ArrayList<Triple<String, String, Float>>()
        for (a in pictures) {
            if (stop()) return OcrOutcome.Locked
            val bytes = try { store { readAttachment(a.id) } } catch (_: OutOfMemoryError) { return OcrOutcome.TooLarge("OutOfMemoryError") }
                catch (e: Exception) { return OcrOutcome.Failed("unreadable: " + e.javaClass.simpleName) } // a missing or damaged file
                ?: return if (stop()) OcrOutcome.Locked else OcrOutcome.Failed("unreadable: no such picture")
            val r = try {
                recognise(bytes, stop)
            } catch (m: DictionaryMismatch) {
                return OcrOutcome.Mismatch(m.script, m.modelClasses)
            } catch (f: ModelRunFailure) {
                return if (outOfMemory(f)) OcrOutcome.TooLarge("native: " + f.message.orEmpty().take(80)) else OcrOutcome.ModelFailed(f.script, f.message.orEmpty().take(200))
            } catch (_: OutOfMemoryError) {
                return OcrOutcome.TooLarge("OutOfMemoryError")
            } catch (e: Exception) {
                return OcrOutcome.Failed(e.javaClass.simpleName)
            } finally {
                bytes.fill(0)
            }
            if (r == null) { results += Triple(a.id, "", 0f); continue } // not a picture Android can decode: read as holding no text
            if (r.stopped) return OcrOutcome.Locked
            results += Triple(a.id, r.text, r.confidence)
        }
        store { results.forEach { (att, text, conf) -> setImageText(itemId, att, text, conf, modelId) } } ?: return OcrOutcome.Locked
        val chars = results.sumOf { it.second.length }
        if (chars == 0) return OcrOutcome.NothingFound
        val conf = results.filter { it.second.isNotEmpty() }.let { rs -> rs.sumOf { (it.third * it.second.length).toDouble() } / rs.sumOf { it.second.length } }
        return OcrOutcome.Read(chars, conf.toFloat())
    }

    /** The runtime reports running out of native memory as an ordinary error; its message says so. */
    fun outOfMemory(t: Throwable): Boolean {
        var c: Throwable? = t
        while (c != null) {
            if (c is OutOfMemoryError) return true
            val m = c.message.orEmpty().lowercase()
            if ("bad_alloc" in m || "failed to allocate" in m || "out of memory" in m) return true
            c = c.cause
        }
        return false
    }
}
