package io.github.namanwtf.engram.core.extract

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * No regex in the app's own code uses `\b`, `\B`, `\d`, `\D`, `\w` or `\W` (D410, D411): the JVM reads them as ASCII and the phone's
 * engine (ICU) as Unicode (and the JDK's `\b` is odder still), so a rule could pass here and read differently on the phone. Use
 * [WordEdge] and explicit classes (`[0-9]`, `\p{Nd}`, `[A-Za-z0-9_]`) instead.
 *
 * The files are read as Kotlin: comments are skipped (a `"""` in one does not open a string), each string literal is taken as the
 * compiler reads it (a plain string's `"\\d"` is the regex `\d`; its `"\b"` is a backspace, not a regex), templates are read as code,
 * and a regex escape is a backslash that is not itself escaped. No file or line is exempt.
 */
class NoAsciiWordBoundaryTest {
    private fun root(): File {
        var d: File? = File("").absoluteFile
        while (d != null && !File(d, "settings.gradle.kts").isFile) d = d.parentFile
        return checkNotNull(d) { "the project's root, with settings.gradle.kts" }
    }

    @Test fun noRegexInTheAppUsesAnAsciiOnlyClass() {
        val root = root()
        val files = listOf("core/src/main", "app/src/main").flatMap { dir ->
            File(root, dir).walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        }
        assertTrue(files.size > 50, "the sources were found under $root")
        val found = files.flatMap { f -> KotlinStrings.engineDependent(f.readText()).map { "${f.name}:$it" } }
        assertEquals(emptyList(), found, "use WordEdge and explicit classes, not \\b \\B \\d \\D \\w \\W (D410, D411)")
    }

    @Test fun theGuardReadsKotlinAsTheCompilerDoes() {
        val src = listOf(
            "val a = Regex(\"\\\\bx\")", // 1: a plain string's \\b
            "val b = Regex(\"\"\"\\d+\"\"\")", // 2: a raw string's \d
            "val c = '\\b' // a backspace, and a comment: \\w \"\"\" \\d",
            "/* a block comment with \"\"\" and \\D /* nested \\W */ still \\B */",
            "val d = Regex(\"\"\"\\\\b\"\"\") + \"\\b\" + \"\\\\\\\\d\"", // a regex \\b (a backslash, then b), a backspace, a regex \\d
            "val e = \"\${if (x) \"\\\\W\" else \"\"}\"", // 6: a template's own string
            "val f = \"\"\"\${WordEdge.DIGIT}\\B\"\"\"", // 7: after a template
            "val g = \"\\u005cd\"", // 8: \u005c is a backslash
        ).joinToString("\n")
        assertEquals(listOf(1, 2, 6, 7, 8), KotlinStrings.engineDependent(src))
    }
}

/** The lines of Kotlin source [engineDependent] finds a regex escape on that the JVM and ICU read differently. */
internal object KotlinStrings {
    private const val ESCAPES = "bBdDwW"

    fun engineDependent(src: String): List<Int> =
        literals(src).filter { (_, value) -> hasEscape(value) }.map { it.first }.distinct()

    private fun hasEscape(value: String): Boolean {
        var i = 0
        while (i < value.length - 1) {
            if (value[i] == '\\') {
                if (value[i + 1] in ESCAPES) return true
                i += 2
            } else {
                i++
            }
        }
        return false
    }

    /** Every string literal in [src], as (line, value); a template's place in one is a NUL. */
    fun literals(src: String): List<Pair<Int, String>> {
        val out = ArrayList<Pair<Int, String>>()
        Lexer(src, out).code(0, inTemplate = false)
        return out
    }

    private class Lexer(private val s: String, private val out: MutableList<Pair<Int, String>>) {
        private fun line(at: Int): Int {
            var n = 1
            for (k in 0 until at) if (s[k] == '\n') n++
            return n
        }

        /** Code from [start] to the end, or to the brace closing a template when [inTemplate]; returns the index after it. */
        fun code(start: Int, inTemplate: Boolean): Int {
            var i = start
            var depth = 0
            while (i < s.length) {
                when {
                    s.startsWith("//", i) -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    s.startsWith("/*", i) -> i = blockComment(i)
                    s.startsWith("\"\"\"", i) -> i = raw(i)
                    s[i] == '"' -> i = plain(i)
                    s[i] == '\'' -> i = char(i)
                    s[i] == '{' -> { depth++; i++ }
                    s[i] == '}' -> {
                        if (inTemplate && depth == 0) return i + 1
                        depth--; i++
                    }
                    else -> i++
                }
            }
            return i
        }

        private fun blockComment(start: Int): Int {
            var i = start + 2
            var depth = 1
            while (i < s.length && depth > 0) {
                when {
                    s.startsWith("/*", i) -> { depth++; i += 2 }
                    s.startsWith("*/", i) -> { depth--; i += 2 }
                    else -> i++
                }
            }
            return i
        }

        private fun raw(start: Int): Int {
            val sb = StringBuilder()
            var i = start + 3
            while (i < s.length) {
                if (s.startsWith("\"\"\"", i)) {
                    var j = i + 3
                    while (j < s.length && s[j] == '"') j++ // """a"""" ends with a quote in it
                    repeat(j - i - 3) { sb.append('"') }
                    out += line(start) to sb.toString()
                    return j
                }
                if (s.startsWith("\${", i)) { sb.append('\u0000'); i = code(i + 2, inTemplate = true); continue }
                sb.append(s[i]); i++
            }
            return i
        }

        private fun plain(start: Int): Int {
            val sb = StringBuilder()
            var i = start + 1
            while (i < s.length) {
                val c = s[i]
                when {
                    c == '"' -> { out += line(start) to sb.toString(); return i + 1 }
                    c == '\\' && i + 1 < s.length -> {
                        when (val n = s[i + 1]) {
                            'u' -> { sb.append(s.substring(i + 2, minOf(s.length, i + 6)).toIntOrNull(16)?.toChar() ?: '?'); i += 6 }
                            'b' -> { sb.append('\b'); i += 2 }
                            't' -> { sb.append('\t'); i += 2 }
                            'n' -> { sb.append('\n'); i += 2 }
                            'r' -> { sb.append('\r'); i += 2 }
                            else -> { sb.append(n); i += 2 } // \\ \" \' \$
                        }
                    }
                    s.startsWith("\${", i) -> { sb.append('\u0000'); i = code(i + 2, inTemplate = true) }
                    c == '\n' -> return i
                    else -> { sb.append(c); i++ }
                }
            }
            return i
        }

        private fun char(start: Int): Int {
            var i = start + 1
            if (i < s.length && s[i] == '\\') i += if (s.getOrNull(i + 1) == 'u') 6 else 2 else i++
            return if (s.getOrNull(i) == '\'') i + 1 else start + 1
        }
    }
}
