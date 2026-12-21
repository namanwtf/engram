package io.github.namanwtf.engram.ui.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** About's open-source parts (D423) are the ones `docs/licenses.md` lists for the app, one licence each. */
class AboutNoticesTest {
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

    @Test fun everyPartHasALicenceAndIsInTheLicencesDocument() {
        val names = array("about_notice_names")
        val licences = array("about_notice_licences")
        assertEquals(names.size, licences.size, "one licence per part")
        assertTrue(licences.all { it.isNotBlank() })
        val doc = File("../docs/licenses.md").readText()
        for (n in names) {
            // a row may join several components of one table row ("miuix, miuix-preference"): each must be in the document
            for (part in n.split(", ")) assertTrue(part in doc, "$part is listed in docs/licenses.md")
        }
    }
}
