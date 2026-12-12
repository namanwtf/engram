package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.extract.Extraction
import io.github.namanwtf.engram.core.extract.ExtractionContext
import io.github.namanwtf.engram.core.extract.Extractor

/** Returns what the test scripted for a text (by substring), so store behaviour is tested apart from the rules. */
class StubExtractor(private val script: (text: String, ctx: ExtractionContext) -> List<Extraction>) : Extractor {
    override val id = "stub"
    override val version = 1
    override fun extract(text: String, ctx: ExtractionContext) = script(text, ctx)
}
