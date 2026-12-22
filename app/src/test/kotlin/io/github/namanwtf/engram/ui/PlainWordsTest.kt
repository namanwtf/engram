package io.github.namanwtf.engram.ui

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Plain words (D434): what Engram says uses words a ten-year-old knows. No word of the code ("capture", "vault", "transcript", "audit
 * log", "on-device model", "cloud model", "package", "provenance", "ingest", "OCR", "metadata", "Cosmos Link") in the English strings,
 * and no screen named the old way ("Settings, Sources"). No string is exempt. The Reading files page still names the files a person
 * downloads (encoder, tokenizer, SHA-256): none of those words is on the list.
 */
class PlainWordsTest {
    private val banned = listOf(
        "captur", "vault", "transcri", "audit log", "on-device", "cloud model", "package", "provenance", "ingest", "ocr", "metadata",
        "cosmos link", "settings, sources", "sensitivity class",
    )

    /** Every English string and plural, by name. */
    private fun strings(): Map<String, String> {
        val dir = File("src/main/res/values")
        val files = dir.listFiles { f -> f.name.startsWith("strings") && f.name.endsWith(".xml") }.orEmpty()
        assertTrue(files.size > 10, "the strings are found")
        val out = LinkedHashMap<String, String>()
        for (f in files) {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f)
            for (tag in listOf("string", "plurals")) {
                val nodes = doc.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val e = nodes.item(i) as Element
                    out[e.getAttribute("name")] = e.textContent
                }
            }
        }
        return out
    }

    @Test fun noWordOfTheCode() {
        val found = strings().flatMap { (name, text) ->
            val lower = text.lowercase()
            banned.filter { it in lower }.map { "$name: $it" }
        }
        assertEquals(emptyList(), found)
    }

    @Test fun emptyListsSayWhatToDoNext() {
        val s = strings()
        // each of these said only "nothing" before D434
        for (name in listOf("audit_none", "audit_callers_none", "privacy_apps_none", "access_recent_none", "forget_dates_none", "search_nothing", "calendar_none")) {
            val text = s.getValue(name)
            assertTrue(text.trimEnd('.').contains('.'), "$name says more than that it is empty: $text")
        }
    }
}
