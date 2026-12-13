package io.github.namanwtf.engram.core.ai

import io.github.namanwtf.engram.core.model.LocalOnly
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Packs the items chosen for a request into the `data` block, within a byte budget measured on the serialised JSON (escapes included).
 * At most [MAX_ITEMS] items, in the order given (best match first). When they do not all fit, the budget is shared out so short items
 * stay whole and long ones are cut evenly ("water filling"); an item is cut only between characters a reader sees as one (never inside
 * a UTF-8 sequence, a surrogate pair, a Devanagari conjunct or an emoji sequence), preferably at a space, and ends in "…".
 */
object AiPacker {
    const val MAX_ITEMS = 8
    /** The whole `data` block, as UTF-8 JSON. Small on purpose: an on-device model has a short context, and the message limit is 256 KB. */
    const val BUDGET_BYTES = 24_000
    /** No single item takes more than this, so one long note does not crowd the others out. */
    const val PER_ITEM_MAX_BYTES = 6_000
    /** An item that would get less than this is left out rather than sent as a stub. */
    const val MIN_ITEM_BYTES = 160

    private const val ELLIPSIS = "…"

    data class Packed(val items: List<AiDataItem>, val bytes: Int) {
        val chars: Int get() = items.sumOf { it.text.length }
        val ids: List<String> get() = items.map { it.id }
    }

    fun pack(sources: List<AiDataItem>, budget: Int = BUDGET_BYTES, maxItems: Int = MAX_ITEMS, perItemMax: Int = PER_ITEM_MAX_BYTES): Packed {
        // a call or a stay never goes into ai.generate data, even if a caller let one through (D142)
        var chosen = sources.filter { it.text.isNotBlank() && !LocalOnly.isLocalOnlyKind(it.kind) }.distinctBy { it.id }.take(maxItems).map { it.copy(text = it.text.trim()) }
        while (chosen.isNotEmpty()) {
            // the fields around each text, counted as if every item were cut (an upper bound: "truncated" adds a few bytes)
            val overhead = encodedSize(chosen.map { it.copy(text = "", truncated = true) })
            val available = budget - overhead
            if (available < MIN_ITEM_BYTES * chosen.size) { chosen = chosen.dropLast(1); continue }
            val costs = chosen.map { minOf(escapedSize(it.text), perItemMax) }
            val cap = waterLevel(costs, available)
            var packed = chosen.mapIndexed { i, it -> fit(it, minOf(costs[i], cap)) }
            var size = encodedSize(packed)
            // the estimate is exact for what this encoder escapes; this only guards a surprise
            var shrink = cap
            while (size > budget && shrink > MIN_ITEM_BYTES) {
                shrink = shrink * 9 / 10
                packed = chosen.mapIndexed { i, it -> fit(it, minOf(costs[i], shrink)) }
                size = encodedSize(packed)
            }
            if (size <= budget) return Packed(packed, size)
            chosen = chosen.dropLast(1)
        }
        return Packed(emptyList(), encodedSize(emptyList()))
    }

    /** The largest per-item share such that every item gets min(its cost, share) and the total stays within [available]. */
    internal fun waterLevel(costs: List<Int>, available: Int): Int {
        if (costs.sum() <= available) return costs.maxOrNull() ?: 0
        val sorted = costs.sorted()
        var left = available
        for ((i, c) in sorted.withIndex()) {
            val share = left / (sorted.size - i)
            if (c > share) return share
            left -= c
        }
        return sorted.last()
    }

    /** [item] with its text cut so it costs at most [maxBytes] escaped; unchanged when it already fits. */
    private fun fit(item: AiDataItem, maxBytes: Int): AiDataItem {
        if (escapedSize(item.text) <= maxBytes) return item
        val cut = cutToBytes(item.text, maxBytes - escapedSize(ELLIPSIS))
        return item.copy(text = cut + ELLIPSIS, truncated = true)
    }

    /**
     * The longest start of [text] whose escaped JSON size is at most [maxBytes], ending on a safe boundary ([safeCut]) and, when one is
     * close, just before a space.
     */
    fun cutToBytes(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        var used = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val c = escapedSize(cp)
            if (used + c > maxBytes) break
            used += c
            i += Character.charCount(cp)
        }
        if (i >= text.length) return text
        var end = safeCut(text, i)
        val space = text.lastIndexOf(' ', end - 1).takeIf { it > 0 && end - it <= WORD_LOOKBACK }
            ?: text.lastIndexOf('\n', end - 1).takeIf { it > 0 && end - it <= WORD_LOOKBACK }
        if (space != null) end = space
        return text.substring(0, end).trimEnd()
    }

    private const val WORD_LOOKBACK = 32

    /**
     * Moves the cut at char index [at] back until the text before it ends a whole user-perceived character: not between the halves of a
     * surrogate pair, not before a combining mark, a variation selector, a skin-tone modifier, a tag or a joiner, not after a virama
     * (which would break a Devanagari conjunct such as "क्ष") or a zero-width joiner (an emoji sequence), and not inside a flag.
     */
    fun safeCut(text: String, at: Int): Int {
        var i = at.coerceIn(0, text.length)
        while (i in 1 until text.length) {
            if (Character.isLowSurrogate(text[i]) && Character.isHighSurrogate(text[i - 1])) { i--; continue }
            val next = text.codePointAt(i)
            val prev = text.codePointBefore(i)
            when {
                extendsPrevious(next) -> i -= Character.charCount(prev)
                joinsNext(prev) -> i -= Character.charCount(prev)
                isRegional(next) && isRegional(prev) && regionalRunBefore(text, i) % 2 == 1 -> i -= Character.charCount(prev)
                else -> return i
            }
        }
        return i
    }

    private fun extendsPrevious(cp: Int): Boolean {
        val t = Character.getType(cp)
        return t == Character.NON_SPACING_MARK.toInt() || t == Character.COMBINING_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() ||
            cp == 0x200D || cp == 0x200C || cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F || cp in 0xE0100..0xE01EF
    }

    /** A virama of any Indic script, or a zero-width joiner: the character after it belongs with the one before. */
    private fun joinsNext(cp: Int): Boolean = cp == 0x200D || VIRAMAS.contains(cp)

    private val VIRAMAS = setOf(0x094D, 0x09CD, 0x0A4D, 0x0ACD, 0x0B4D, 0x0BCD, 0x0C4D, 0x0CCD, 0x0D4D, 0x0DCA)

    private fun isRegional(cp: Int) = cp in 0x1F1E6..0x1F1FF

    private fun regionalRunBefore(text: String, end: Int): Int {
        var n = 0
        var j = end
        while (j > 0) {
            val cp = text.codePointBefore(j)
            if (!isRegional(cp)) break
            n++; j -= Character.charCount(cp)
        }
        return n
    }

    /** UTF-8 bytes of [s] inside a JSON string, with the escapes kotlinx.serialization writes. */
    fun escapedSize(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) { val cp = s.codePointAt(i); n += escapedSize(cp); i += Character.charCount(cp) }
        return n
    }

    private fun escapedSize(cp: Int): Int = when {
        cp == '"'.code || cp == '\\'.code -> 2
        cp == '\n'.code || cp == '\r'.code || cp == '\t'.code || cp == '\b'.code || cp == 0x0C -> 2
        cp < 0x20 -> 6
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }

    fun toJson(items: List<AiDataItem>): JsonArray = JsonArray(items.map { d ->
        JsonObject(buildMap {
            put("id", JsonPrimitive(d.id))
            put("kind", JsonPrimitive(d.kind))
            put("text", JsonPrimitive(d.text))
            d.time?.let { put("time", JsonPrimitive(it)) }
            if (d.truncated) put("truncated", JsonPrimitive(true))
        })
    })

    fun encodedSize(items: List<AiDataItem>): Int = Json.encodeToString(JsonArray.serializer(), toJson(items)).toByteArray(Charsets.UTF_8).size
}
