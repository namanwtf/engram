package io.github.namanwtf.engram.core.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A tiny vocabulary in Whisper's layout (ordinary tokens first, `<|endoftext|>` and the other special tokens after them). */
object TestVocab {
    val t = WhisperTokenizer::tokenString
    // "नमस्ते" is 18 UTF-8 bytes; split it in the middle of a letter, as the model does
    private val namaste = "नमस्ते".toByteArray(Charsets.UTF_8)
    private fun bytesToken(b: ByteArray) = b.joinToString("") { WhisperTokenizer.byteChar(it.toInt() and 0xff).toString() }

    val vocab: Map<String, Int> = linkedMapOf(
        t(" ") to 0,          // "Ġ": the lone space
        t(" call") to 1,
        t(" mom") to 2,
        t(" at") to 3,
        t(" 5") to 4,
        t("pm") to 5,
        bytesToken(namaste.copyOfRange(0, 4)) to 6, // न and the first byte of म
        bytesToken(namaste.copyOfRange(4, 18)) to 7,
        t(" kal") to 8,
        t(".") to 9,
    )
    val added: Map<String, Int> = linkedMapOf(
        "<|endoftext|>" to 10, "<|startoftranscript|>" to 11, "<|en|>" to 12, "<|hi|>" to 13, "<|translate|>" to 14,
        "<|transcribe|>" to 15, "<|nospeech|>" to 16, "<|notimestamps|>" to 17, "<|0.00|>" to 18,
    )
    val tokenizer = WhisperTokenizer(vocab, added)
    const val VOCAB = 19
}

class WhisperTokenizerTest {
    private val tok = TestVocab.tokenizer

    @Test fun decodesByteLevelTokens() {
        assertEquals(" call mom at 5pm.", tok.decode(listOf(1, 2, 3, 4, 5, 9)))
    }

    @Test fun joinsTheBytesOfALetterSplitAcrossTokens() {
        assertEquals("नमस्ते kal", tok.decode(listOf(6, 7, 8)))
        // a cut-off letter becomes the replacement character instead of failing
        assertTrue(tok.decode(listOf(6)).endsWith("�"))
    }

    @Test fun leavesOutSpecialTokens() {
        assertEquals(" call mom", tok.decode(listOf(11, 12, 15, 17, 1, 2, 18, 10)))
        for (id in 10..18) assertTrue(tok.isSpecial(id), "$id")
        for (id in 0..9) assertFalse(tok.isSpecial(id), "$id")
        assertEquals("", tok.decode(listOf(999))) // unknown id
    }

    @Test fun findsTheControlTokensByName() {
        assertEquals(10, tok.endOfText); assertEquals(11, tok.startOfTranscript); assertEquals(15, tok.transcribe)
        assertEquals(17, tok.noTimestamps); assertEquals(16, tok.noSpeech); assertEquals(0, tok.blank)
        assertEquals(12, tok.language("en")); assertEquals(13, tok.language("hi")); assertNull(tok.language("fr"))
    }

    @Test fun gpt2ByteTableCoversEveryByteOnce() {
        val chars = (0 until 256).map { WhisperTokenizer.byteChar(it) }
        assertEquals(256, chars.toSet().size)
        assertEquals('A', WhisperTokenizer.byteChar('A'.code))
        assertEquals('Ġ', WhisperTokenizer.byteChar(' '.code)) // "Ġ"
        assertEquals('Ċ', WhisperTokenizer.byteChar('\n'.code)) // "Ċ"
    }

    @Test fun readsTokenizerJson() {
        val vocab = TestVocab.vocab.entries.joinToString(",") { "\"" + it.key.replace("\\", "\\\\").replace("\"", "\\\"") + "\":" + it.value }
        val added = TestVocab.added.entries.joinToString(",") { "{\"id\":${it.value},\"content\":\"${it.key}\",\"special\":true}" }
        val json = """{"version":"1.0","added_tokens":[$added],"model":{"type":"BPE","vocab":{$vocab},"merges":["Ġ c","Ġc all"]}}"""
        val t = WhisperTokenizer.fromJson(json)
        assertEquals(" call mom at 5pm.", t.decode(listOf(1, 2, 3, 4, 5, 9)))
        assertEquals(17, t.noTimestamps)
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":{"a":0}}}""") } // no special tokens
    }

    @Test fun aHostileTokenizerIsRefused() {
        val special = "\"<|endoftext|>\":10,\"<|startoftranscript|>\":11,\"<|transcribe|>\":12,\"<|notimestamps|>\":13"
        // an id that would make the table gigabytes, a negative id, a token that is not a number
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":{$special,"a":2000000000}}}""") }
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":{$special,"a":-1}}}""") }
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":{$special,"a":"x"}}}""") }
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":{$special}},"added_tokens":[{"id":5}]}""") }
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("""{"model":{"vocab":[1,2]}}""") }
        assertFailsWith<IllegalArgumentException> { WhisperTokenizer.fromJson("not json") }
        // characters outside GPT-2's byte table (here Devanagari written as itself) are kept as UTF-8, not an index error
        val t = WhisperTokenizer.fromJson("""{"model":{"vocab":{$special,"नम":3,"\uffff":4}}}""")
        assertEquals("नम\uffff", t.decode(listOf(3, 4)))
    }

    @Test fun timestampsAreFoundByName() {
        assertEquals(setOf(18), tok.timestamps())
    }
}

