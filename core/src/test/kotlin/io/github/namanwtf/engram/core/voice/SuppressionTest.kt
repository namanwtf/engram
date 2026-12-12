package io.github.namanwtf.engram.core.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SuppressionTest {
    private val t = WhisperTokenizer::tokenString
    private val tok = WhisperTokenizer(
        TestVocab.vocab + mapOf(
            t("(") to 30, t(" (") to 31, t(" [") to 32, t("♪") to 33, t(" -") to 34, t("<<") to 35,
            // "♫" is three bytes; only its first byte is a token of its own
            t("♫").substring(0, 1) to 36, t(" hello") to 37,
        ),
        TestVocab.added + mapOf("<|1.00|>" to 40, "<|30.00|>" to 41),
    )

    @Test fun theGenerationConfigListsAreUsedAndTimestampsAdded() {
        val s = Suppression.forModel(tok, """{"suppress_tokens":[1,2,10,-5,99999999],"begin_suppress_tokens":[0,10],"other":true}""")
        assertEquals(setOf(1, 2, 18, 40, 41), s.always) // <|endoftext|> is dropped, bad ids too, timestamps added
        assertEquals(setOf(0, 10), s.atBegin)
    }

    @Test fun withoutAConfigTheNonSpeechListIsBuiltFromTheVocabulary() {
        val s = Suppression.forModel(tok, null)
        for (id in listOf(30, 31, 32, 33, 34, 35, 36)) assertTrue(id in s.always, "$id")
        assertFalse(37 in s.always); assertFalse(1 in s.always) // ordinary words stay
        assertTrue(setOf(18, 40, 41).all { it in s.always })
        assertTrue(s.atBegin.isEmpty())
        // a broken or empty file falls back to the same list
        assertEquals(s, Suppression.forModel(tok, "{ not json"))
        assertEquals(s.always, Suppression.forModel(tok, """{"begin_suppress_tokens":[0]}""").always)
        assertNull(Suppression.fromGenerationConfig("""{"x":1}"""))
    }
}
