package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.store.SensitivityRules

/** Atom's digest of one capture, as [DigestParser] read it from the answer: a title, a summary, and up to five to-dos. */
data class ParsedDigest(val title: String, val summary: String, val todos: List<String>)

/**
 * Reads the answer to an [AiTask.DIGEST] request (D390). Strict: the answer is the provider's text, made from captured text that may
 * hold anything, so only the exact shape the template asks for is accepted, and anything else gives null, which keeps the rules'
 * title, summary and to-dos as they are. Nothing in the answer is ever followed: it is only words to show.
 *
 * Accepted: one "Title:" line, then one "Summary:" line, then at most [MAX_TODOS] "To-do:" lines, blank lines aside, and nothing else
 * (no line before, between or after, no second title or summary). Each part has a length limit and must say something. The answer
 * is refused whole when it is longer than [MAX_CHARS], when a part holds a label word again ("Summary: ... Title: ..."), a web address,
 * or the words of a secret, or looks like one ([SensitivityRules]): a capture that held one is never sent, so a digest that holds one
 * was made up or planted.
 */
object DigestParser {
    /** The longest answer read; the request asks for [AiTask.DIGEST]'s 900 characters, a little over is a model counting loosely. */
    const val MAX_CHARS = 1_200
    const val MAX_TITLE_CHARS = 120
    const val MAX_SUMMARY_CHARS = 600
    const val MAX_TODO_CHARS = 200
    const val MAX_TODOS = 5

    private enum class Label { TITLE, SUMMARY, TODO }

    /** The label words a line may start with, any case, with the colon (ASCII or full-width). */
    private val LABEL = Regex("""^(title|summary|to-?\s?do)\s*[:：]\s*(.*)$""", RegexOption.IGNORE_CASE)
    /** A label word with its colon inside a part: a line of the data copied into the answer, or one planted to look like a part. */
    private val LABEL_INSIDE = Regex("""(?i)\b(title|summary|to-?\s?do)\s*[:：]""")
    /** The words of a secret anywhere, even glued to other letters: a digest has no business naming one. */
    private val SECRET = Regex("""(?i)otp(?![a-z])|one[- ]?time (?:password|code)|passcode|password|passwd|cvv|ओटीपी|पासवर्ड""")
    private val LINK = Regex("""(?i)\b(?:https?://|www\.)|\b[a-z0-9-]+\.(?:com|in|org|net|io|me|ly|link|xyz)(?:/|\b)""")
    /** "To-do: none": the model saying there is nothing to do. */
    private val NOTHING = setOf("none", "nothing", "-", "—", "n/a", "na", "no", "कुछ नहीं", "kuch nahi", "kuch nahin")

    fun parse(answer: String): ParsedDigest? {
        if (answer.length > MAX_CHARS) return null
        val text = AiProtocol.clean(answer)
        var title: String? = null
        var summary: String? = null
        val todos = ArrayList<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            val m = LABEL.matchEntire(line) ?: return null
            val label = when (m.groupValues[1].lowercase().replace(Regex("""[\s-]"""), "")) {
                "title" -> Label.TITLE
                "summary" -> Label.SUMMARY
                else -> Label.TODO
            }
            val value = m.groupValues[2].trim()
            when (label) {
                Label.TITLE -> {
                    if (title != null || summary != null || todos.isNotEmpty()) return null
                    title = value.takeIf { it.isNotEmpty() && it.length <= MAX_TITLE_CHARS } ?: return null
                }
                Label.SUMMARY -> {
                    if (title == null || summary != null || todos.isNotEmpty()) return null
                    summary = value.takeIf { it.isNotEmpty() && it.length <= MAX_SUMMARY_CHARS } ?: return null
                }
                Label.TODO -> {
                    if (summary == null) return null
                    if (value.lowercase().trimEnd('.') in NOTHING) continue
                    if (value.isEmpty() || value.length > MAX_TODO_CHARS) return null
                    todos += value
                    if (todos.size > MAX_TODOS) return null
                }
            }
        }
        val t = title ?: return null
        val s = summary ?: return null
        val all = (listOf(t, s) + todos).joinToString("\n")
        if (LINK.containsMatchIn(all) || SECRET.containsMatchIn(all) || LABEL_INSIDE.containsMatchIn(all)) return null
        if (SensitivityRules.classify(all, Sensitivity.GENERAL) == Sensitivity.SENSITIVE) return null
        return ParsedDigest(t, s, todos.distinctBy { it.lowercase() })
    }
}
