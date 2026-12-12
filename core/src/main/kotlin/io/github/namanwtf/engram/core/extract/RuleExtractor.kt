package io.github.namanwtf.engram.core.extract

/** Placeholder: the real rules arrive with the extraction pull request. */
object RuleExtractor : Extractor {
    override val id = "rules"
    override val version = 1
    override fun extract(text: String, ctx: ExtractionContext): List<Extraction> = emptyList()
}
