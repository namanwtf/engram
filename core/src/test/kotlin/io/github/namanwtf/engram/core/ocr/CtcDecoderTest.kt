package io.github.namanwtf.engram.core.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CtcDecoderTest {
    /** One row per step: [p] for class [c], the rest spread evenly. */
    private fun probs(dict: CtcDictionary, vararg steps: Pair<Int, Float>): FloatArray {
        val n = dict.size
        val out = FloatArray(steps.size * n)
        steps.forEachIndexed { t, (c, p) ->
            val rest = (1f - p) / (n - 1)
            for (k in 0 until n) out[t * n + k] = if (k == c) p else rest
        }
        return out
    }

    private fun cls(d: CtcDictionary, s: String) = d.classes.indexOf(s).also { require(it > 0) { s } }

    @Test fun greedyDecodeMergesRepeatsAndDropsBlanks() {
        val d = CtcDictionary("abcdefghijklmnopqrstuvwxyz".map { it.toString() })
        val h = cls(d, "h"); val e = cls(d, "e"); val l = cls(d, "l"); val o = cls(d, "o")
        // h h _ e l l _ l o _ : the blank between the two l's keeps both
        val s = probs(d, h to 0.9f, h to 0.8f, 0 to 0.9f, e to 0.7f, l to 0.9f, l to 0.9f, 0 to 0.95f, l to 0.6f, o to 0.8f, 0 to 0.9f)
        val r = CtcDecoder.decode(s, 10, d.size, d)
        assertEquals("hello", r.text)
        assertEquals(5, r.kept)
        // the first step of each run counts: (0.9 + 0.7 + 0.9 + 0.6 + 0.8) / 5
        assertEquals(0.78f, r.confidence, 1e-4f)
    }

    @Test fun spaceIsTheLastClass() {
        val d = CtcDictionary(listOf("a", "b"))
        assertEquals(" ", d.classes.last())
        val r = CtcDecoder.decode(probs(d, 1 to 0.9f, 3 to 0.9f, 2 to 0.9f), 3, d.size, d)
        assertEquals("a b", r.text)
    }

    @Test fun devanagariWithVowelSignsAndAnusvaraDecodesInLogicalOrder() {
        // a slice of a Devanagari dictionary: consonants, vowel signs (combining marks), anusvara and virama are tokens of their own
        val d = CtcDictionary(listOf("क", "द", "ह", "न", "ि", "ी", "ं", "्", "ा"))
        val ha = cls(d, "ह"); val i = cls(d, "ि"); val an = cls(d, "ं"); val da = cls(d, "द"); val ii = cls(d, "ी")
        // "हिंदी" = ह + ि + ं + द + ी
        val s = probs(d, ha to 0.9f, 0 to 0.9f, i to 0.85f, an to 0.8f, an to 0.7f, da to 0.9f, 0 to 0.9f, ii to 0.95f)
        val r = CtcDecoder.decode(s, 8, d.size, d)
        assertEquals("हिंदी", r.text)
        assertEquals("हिंदी", r.text)
        assertEquals(5, r.text.length)
    }

    @Test fun conjunctWithViramaSurvives() {
        val d = CtcDictionary(listOf("क", "द", "ह", "न", "ि", "ी", "ं", "्", "ा"))
        // "हिन्दी" = ह ि न ् द ी
        val seq = listOf("ह", "ि", "न", "्", "द", "ी").map { cls(d, it) to 0.9f }.toTypedArray()
        assertEquals("हिन्दी", CtcDecoder.decode(probs(d, *seq), seq.size, d.size, d).text)
    }

    @Test fun logitsAreTurnedIntoProbabilities() {
        val d = CtcDictionary(listOf("x", "y"))
        // raw scores (no softmax): class 1 wins by a margin of 2 over three others
        val row = floatArrayOf(0f, 2f, 0f, 0f)
        val r = CtcDecoder.decode(row, 1, 4, d)
        assertEquals("x", r.text)
        val e2 = kotlin.math.exp(2.0); assertEquals((e2 / (e2 + 3)).toFloat(), r.confidence, 1e-5f)
    }

    @Test fun nothingButBlanksIsEmptyWithZeroConfidence() {
        val d = CtcDictionary(listOf("a"))
        val r = CtcDecoder.decode(probs(d, 0 to 0.99f, 0 to 0.99f), 2, d.size, d)
        assertEquals("", r.text); assertEquals(0f, r.confidence)
    }

    @Test fun aModelWithADifferentClassCountIsRefusedNotShifted() {
        val d = CtcDictionary(listOf("a", "b")) // blank, a, b, space: 4 classes
        assertTrue(d.matches(4)); assertFalse(d.matches(3)); assertFalse(d.matches(5))
        // one class more (a dictionary that lost a line): every class after it would be read as its neighbour, so nothing is decoded
        val e = assertFailsWith<DictionaryMismatch> { CtcDecoder.decode(FloatArray(10) { if (it % 5 == 2) 1f else 0f }, 2, 5, d) }
        assertEquals(5, e.modelClasses); assertEquals(4, e.dictionaryClasses)
        assertFailsWith<DictionaryMismatch> { CtcDecoder.decode(FloatArray(6), 2, 3, d) }
    }

    @Test fun dictionaryParsing() {
        val d = CtcDictionary.parse("﻿a\r\nb\n\nc\n\n")
        assertEquals(listOf("", "a", "b", "", "c", " "), d.classes) // an empty line inside stays a class, trailing ones go
        assertFailsWith<IllegalArgumentException> { CtcDictionary.parse("\n\n") }
        assertFailsWith<IllegalArgumentException> { CtcDictionary.parse("x".repeat(40)) }
        assertTrue(CtcDictionary.parse("ह\nि\n").classes.contains("ि"))
    }
}
