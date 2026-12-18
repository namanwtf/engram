package io.github.namanwtf.engram.core.extract

/**
 * The rules-only extractor: dates and times, promises, questions, bookings, people, places, organisations and money
 * amounts in English, Hindi (Devanagari) and Hinglish. Pure and deterministic: the result depends only on
 * (text, ctx), never on the clock, a locale or randomness.
 *
 * Rule files: [DateParser] (dates and times), [PromiseRules], [QuestionRules], [AskRules] (what the owner asked someone, in
 * their own notes), [BookingRules], [EntityRules] (people, places, organisations), [AmountRules]. Word tables for the three languages are in [Lexicon].
 *
 * Contract:
 *  - offsets point into the text passed in; only the first [MAX_CHARS] characters are analysed;
 *  - the result is sorted by start offset, and findings of one kind never overlap (the longer, then the more
 *    confident one wins);
 *  - never throws: empty or garbled text, emoji and mixed scripts just yield fewer findings;
 *  - bounded in time: every regex runs under a deadline of about 300 ms for the whole extraction ([Deadline]); a text
 *    that is still being worked on after that returns the findings of the stages that finished.
 */
object RuleExtractor : Extractor {
    const val ID = "rules"
    const val MAX_CHARS = 20_000

    /** 2: the ask rules (D182). Recorded with every link the rules make; the owner's recent notes are analysed again once for it. */
    const val VERSION = 2

    override val id = ID
    override val version = VERSION

    override fun extract(text: String, ctx: ExtractionContext): List<Extraction> {
        if (text.isBlank()) return emptyList()
        val t = if (text.length > MAX_CHARS) text.substring(0, MAX_CHARS) else text
        val out = ArrayList<Extraction>()
        val owner = Deadline.begin()
        try {
            val masked = Masking.mask(t)
            val sentences = Sentences.split(masked)
            val dates = guarded { DateParser.parse(t, ctx) } ?: emptyList()
            for (d in dates) {
                val attrs = LinkedHashMap<String, String>()
                attrs[DateAttrs.PRECISION] = d.precision.attr
                if (d.ambiguous) attrs[DateAttrs.AMBIGUOUS] = "true"
                out.add(Extraction(ExtractionKind.DATE, t.substring(d.start, d.end), d.start, d.end, d.confidence, ID, d.epochMs, attrs))
            }
            guarded { PromiseRules.extract(t, masked, sentences, dates, ctx) }?.let { out += it }
            guarded { QuestionRules.extract(t, masked, sentences, ctx) }?.let { out += it }
            guarded { AskRules.extract(t, masked, sentences, ctx) }?.let { out += it }
            guarded { BookingRules.extract(t, masked, sentences, dates, ctx) }?.let { out += it }
            guarded { EntityRules.extract(masked, sentences) }?.let { out += it }
            guarded { AmountRules.extract(masked) }?.let { out += it }
        } catch (e: DeadlineExceeded) {
            // out of time: keep what the earlier stages collected
            Deadline.recordTrip()
        } catch (e: Exception) {
            // fall through with whatever was collected
        } catch (e: StackOverflowError) {
            // a pathological text must not take the app down
        } finally {
            if (owner) Deadline.end()
        }
        return resolveOverlaps(out).map { it.copy(confidence = Math.round(it.confidence * 100f) / 100f) }
    }

    /**
     * The rules' digest of [text] (D310): its findings, then [CaptureDigestRules] over them. Calls and places ([localOnly]) get an
     * empty one. What the store keeps is made the same way from the facts it kept, so a fact the person rejected is left out there.
     */
    fun digest(text: String, ctx: ExtractionContext, ownTitle: String = "", localOnly: Boolean = false): CaptureDigest =
        if (localOnly) CaptureDigest.EMPTY else CaptureDigestRules.of(text, extract(text, ctx).map(GistFact::of), ctx, ownTitle)

    /** A stage that fails on its own is skipped; one that runs out of time ends the whole extraction. */
    private inline fun <T> guarded(block: () -> T): T? =
        try {
            block()
        } catch (e: DeadlineExceeded) {
            throw e
        } catch (e: Exception) {
            null
        } catch (e: StackOverflowError) {
            null
        }

    /** Within one kind: longer spans first, then higher confidence; anything overlapping an accepted span is dropped. */
    private fun resolveOverlaps(all: List<Extraction>): List<Extraction> {
        val kept = ArrayList<Extraction>(all.size)
        for ((_, group) in all.groupBy { it.kind }) {
            val accepted = ArrayList<Extraction>()
            val ordered = group.sortedWith(
                compareByDescending<Extraction> { it.end - it.start }.thenByDescending { it.confidence }.thenBy { it.start },
            )
            for (e in ordered) {
                if (e.end <= e.start) continue
                if (accepted.none { it.start < e.end && e.start < it.end }) accepted.add(e)
            }
            kept += accepted
        }
        return kept.sortedWith(compareBy<Extraction>({ it.start }, { it.end }, { it.kind.ordinal }))
    }
}
