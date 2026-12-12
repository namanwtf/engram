package io.github.namanwtf.engram.core.ocr

/** How reading the pictures of one item ended. */
sealed interface OcrOutcome {
    data class Read(val characters: Int, val confidence: Float) : OcrOutcome
    data object NothingFound : OcrOutcome
    data object NoPicture : OcrOutcome
    /** OCR cannot run now (models missing, or they could not be opened): the job stays queued, nothing is counted against it. */
    data object NotReady : OcrOutcome
    data object Locked : OcrOutcome
    /** A recogniser and its dictionary do not fit together: nothing is stored, the job stays queued until the files are replaced. */
    data class Mismatch(val script: OcrScript?) : OcrOutcome
    /** The picture did not fit in the memory free right now: tried again later, a few times. */
    data class TooLarge(val why: String) : OcrOutcome
    /** This item cannot be read (a broken picture): the job is marked failed. */
    data class Failed(val why: String) : OcrOutcome
}

/**
 * The order of work of one OCR run, apart from Android so it is tested on the JVM: each queued item once, stop at the first outcome that
 * says nothing more can be read now, count a too-large picture as a try, fail only what is broken in itself.
 */
object OcrBatch {
    const val MAX_ATTEMPTS = 3

    interface Jobs {
        /** Item ids with a queued OCR job, oldest first; null when the memory locked. */
        fun pending(): List<String>?
        fun fail(itemId: String, why: String)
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
            when (val o = read(id)) {
                is OcrOutcome.Read, OcrOutcome.NothingFound, OcrOutcome.NoPicture -> done++
                OcrOutcome.Locked, OcrOutcome.NotReady, is OcrOutcome.Mismatch -> return Summary(done, retried, failed, o)
                is OcrOutcome.TooLarge -> { retried++; if (!jobs.retry(id, o.why, MAX_ATTEMPTS)) failed++ }
                is OcrOutcome.Failed -> { failed++; jobs.fail(id, o.why) }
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
