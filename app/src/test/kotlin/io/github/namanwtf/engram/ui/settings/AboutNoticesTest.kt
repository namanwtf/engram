package io.github.namanwtf.engram.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * About's open-source parts (D423) are exactly the rows `docs/licenses.md` marks `app` in its Ships column, each with the licence
 * that row's Licence cell starts with. Rows marked `imported`, `test` or `later` must not be needed on About.
 */
class AboutNoticesTest {
    private class Row(val component: String, val licence: String, val ships: String)

    private fun array(name: String): List<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/strings_about.xml"))
        val arrays = doc.getElementsByTagName("string-array")
        for (i in 0 until arrays.length) {
            val a = arrays.item(i) as org.w3c.dom.Element
            if (a.getAttribute("name") == name) {
                val items = a.getElementsByTagName("item")
                return (0 until items.length).map { items.item(it).textContent.trim() }
            }
        }
        error("no array $name")
    }

    /** The licence table: every `| Component | Use | Licence | Ships |` row after the header and its separator. */
    private fun rows(markdown: String): List<Row> {
        val lines = markdown.lines()
        val header = lines.indexOf("| Component | Use | Licence | Ships |")
        assertTrue(header >= 0, "docs/licenses.md has the licence table with its Ships column")
        return lines.drop(header + 2).takeWhile { it.startsWith("| ") }.map { line ->
            val cells = line.removePrefix("|").removeSuffix("|").split(" | ").map { it.trim() }
            assertEquals(4, cells.size, "four cells in: $line")
            Row(cells[0], cells[2], cells[3])
        }
    }

    /** True when [cell] starts with [text] as a whole word: "miuix" names "miuix 0.9.4 (...)" but not "miuix-preference 0.9.4". */
    private fun startsWithWord(cell: String, text: String, ignoreCase: Boolean = false): Boolean =
        cell.startsWith(text, ignoreCase) && (cell.length == text.length || cell[text.length] in " (,;")

    /** Everything wrong between About's two lists and the table; empty when they agree. */
    private fun problems(names: List<String>, licences: List<String>, rows: List<Row>): List<String> {
        val out = mutableListOf<String>()
        if (names.size != licences.size) out += "About has ${names.size} names but ${licences.size} licences"
        rows.filter { it.ships !in SHIPS }.forEach { out += "${it.component}: unknown Ships value '${it.ships}'" }
        val covered = mutableSetOf<Row>()
        for ((name, licence) in names.zip(licences)) {
            // one About line names one table row, or joins several rows of one project ("miuix, miuix-preference")
            val whole = rows.filter { startsWithWord(it.component, name) }
            val matched = whole.ifEmpty { name.split(", ").flatMap { part -> rows.filter { startsWithWord(it.component, part) } } }
            if (matched.isEmpty()) out += "$name is on About but not in docs/licenses.md"
            for (row in matched) {
                covered += row
                if (row.ships != "app") out += "$name is on About but its row ships '${row.ships}', not 'app'"
                if (licence.isBlank() || !startsWithWord(row.licence, licence, ignoreCase = true)) {
                    out += "$name shows '$licence' but docs/licenses.md says '${row.licence}'"
                }
            }
        }
        rows.filter { it.ships == "app" && it !in covered }.forEach { out += "${it.component} ships in the app but is not on About" }
        return out
    }

    private fun realProblems(names: List<String> = array("about_notice_names"), licences: List<String> = array("about_notice_licences")) =
        problems(names, licences, rows(File("../docs/licenses.md").readText()))

    @Test fun aboutListsEveryPartTheAppShipsWithTheLicenceTheDocumentGives() {
        assertEquals(emptyList(), realProblems())
    }

    // The check itself: each way About could drift from the document must be caught.

    @Test fun aWrongLicenceIsCaught() {
        val names = array("about_notice_names")
        val licences = array("about_notice_licences").toMutableList()
        licences[names.indexOf("SQLCipher for Android")] = "MIT" // the document says BSD-style
        assertTrue(realProblems(names, licences).any { "SQLCipher" in it && "MIT" in it })
    }

    @Test fun aShippedPartLeftOffAboutIsCaught() {
        val names = array("about_notice_names")
        val licences = array("about_notice_licences")
        val i = names.indexOf("ONNX Runtime for Android")
        val problems = realProblems(names.filterIndexed { j, _ -> j != i }, licences.filterIndexed { j, _ -> j != i })
        assertTrue(problems.any { it.startsWith("ONNX Runtime") && "not on About" in it }, problems.toString())
    }

    @Test fun halfOfAJoinedLineLeftOffIsCaught() {
        val names = array("about_notice_names").map { if (it == "miuix, miuix-preference") "miuix" else it }
        assertTrue(realProblems(names).any { it.startsWith("miuix-preference") && "not on About" in it })
    }

    @Test fun aPartThatDoesNotShipOnAboutIsCaught() {
        val names = array("about_notice_names") + "Robolectric"
        val licences = array("about_notice_licences") + "MIT"
        assertTrue(realProblems(names, licences).any { "Robolectric" in it && "'test'" in it })
    }

    @Test fun aPartNotInTheDocumentIsCaught() {
        val names = array("about_notice_names") + "OkHttp"
        val licences = array("about_notice_licences") + "Apache-2.0"
        assertTrue(realProblems(names, licences).any { "OkHttp" in it && "not in docs/licenses.md" in it })
    }

    private companion object {
        /** The Ships column: inside the app (on About), imported by the person, tests only, not in this version. */
        val SHIPS = setOf("app", "imported", "test", "later")
    }
}
