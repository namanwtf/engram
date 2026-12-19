package io.github.namanwtf.engram.core.extract

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No regex in the app's own code uses `\b` (D410): the JVM and the phone's engine (ICU) put its edge in different places next to
 * Hindi, so a rule could pass here and read differently on the phone. Use [WordEdge] instead. A regex `\b` is written `\\b` in a
 * plain string or `\b` in a raw one; a `\b` in a comment, or `'\b'` (a backspace), is not a regex and is not counted.
 */
class NoAsciiWordBoundaryTest {
    /** DigestParser's edges are replaced by plan PR 59; take it off this list when that lands. */
    private val notYet = setOf("DigestParser.kt")

    private val raw = Regex("\"\"\"[\\s\\S]*?\"\"\"")
    private val rawBoundary = Regex("""(?<!\\)\\b""")

    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").isFile) d = d.parentFile
        return checkNotNull(d) { "the project's root, with settings.gradle.kts" }
    }

    private fun offences(file: File): List<String> {
        val src = file.readText()
        val out = ArrayList<String>()
        fun line(at: Int) = src.substring(0, at).count { it == '\n' } + 1
        // `\\b` outside a raw string: a plain string's escaped backslash, then b
        var i = src.indexOf("\\\\b")
        while (i >= 0) {
            if (raw.findAll(src).none { i in it.range }) out += "${file.name}:${line(i)}"
            i = src.indexOf("\\\\b", i + 1)
        }
        for (m in raw.findAll(src)) for (b in rawBoundary.findAll(m.value)) out += "${file.name}:${line(m.range.first + b.range.first)}"
        return out
    }

    @Test fun noRegexInTheAppUsesBackslashB() {
        val root = root()
        val files = listOf("core/src/main", "app/src/main").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" && it.name !in notYet }.toList()
        }
        assertTrue(files.size > 50, "the sources were found under $root")
        assertEquals(emptyList(), files.flatMap(::offences), "use WordEdge, not \\b (D410)")
    }

    @Test fun theGuardSeesBothSpellings() {
        val f = File.createTempFile("edge", ".kt")
        try {
            f.writeText("val a = Regex(\"\\\\bx\")\nval b = Regex(\"\"\"\\by\"\"\")\nval c = '\\b'\n// a comment: \\b\nval d = Regex(\"\"\"\\\\b\"\"\")\n")
            assertEquals(listOf("${f.name}:1", "${f.name}:2"), offences(f))
        } finally {
            f.delete()
        }
    }
}
