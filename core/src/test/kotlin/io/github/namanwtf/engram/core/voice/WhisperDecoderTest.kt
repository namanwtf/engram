package io.github.namanwtf.engram.core.voice

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A model that plays back scripted logits. [script] gets the window (one per encode), the 0-based step within that window (counted
 * across the window's decoder runs: step 0 is the language step, step 1 the prompt) and the tokens fed so far in that window, and returns
 * the logits; every encode, run and step is recorded.
 */
class FakeWhisper(private val script: (window: Int, step: Int, fed: List<Int>) -> FloatArray) : WhisperModel {
    val fed = ArrayList<MutableList<Int>>()   // per window: every token fed, in order
    val steps = ArrayList<MutableList<IntArray>>() // per window: every step call, across its runs
    val runs = ArrayList<MutableList<List<IntArray>>>() // per window: the calls of each run
    var encodes = 0
    var closedRuns = 0

    override fun encode(mel: FloatArray): EncodedAudio {
        check(mel.size == 80 * 3000)
        encodes++
        fed += ArrayList<Int>(); steps += ArrayList<IntArray>(); runs += ArrayList<List<IntArray>>()
        return object : EncodedAudio { override fun close() = Unit }
    }

    override fun decoder(audio: EncodedAudio): DecoderRun {
        val window = encodes - 1
        val all = fed[window]; val calls = steps[window]
        val mine = ArrayList<IntArray>(); runs[window] += mine
        return object : DecoderRun {
            override fun step(tokens: IntArray): FloatArray {
                check(mine.isEmpty() || tokens.size == 1) { "a cached step gets one token" }
                calls += tokens; mine += tokens; all += tokens.toList(); return script(window, calls.size - 1, all)
            }
            override fun close() { closedRuns++ }
        }
    }

    override fun close() = Unit

    companion object {
        /** Logits that prefer [id] by [margin] over everything else (and give [also] a second place). */
        fun prefer(id: Int, margin: Float = 10f, also: Map<Int, Float> = emptyMap()): FloatArray =
            FloatArray(TestVocab.VOCAB).also { l -> also.forEach { (k, v) -> l[k] = v }; l[id] = margin }
    }
}

class WhisperDecoderTest {
    private val tok = TestVocab.tokenizer
    private val sot = 11; private val en = 12; private val hi = 13; private val transcribe = 15; private val noTs = 17; private val eot = 10
    private val mel = FloatArray(80 * 3000)

    /** A script: language logits at step 0, then the given text tokens and `<|endoftext|>`. */
    private fun says(vararg text: Int, lang: Int = en, langMargin: Float = 5f) = FakeWhisper { _, step, _ ->
        if (step == 0) FloatArray(TestVocab.VOCAB).also { it[lang] = langMargin }
        else FakeWhisper.prefer(if (step - 1 < text.size) text[step - 1] else eot)
    }

    @Test fun feedsTheForcedPromptThenOneTokenAtATime() {
        val m = says(1, 2)
        val r = WhisperDecoder(tok).decode(m, mel)!!
        assertEquals(" call mom", tok.decode(r.tokens)); assertEquals("call mom", r.text)
        // a throwaway run for the language, then a fresh run (no cache) with the full four-token prompt, then one token per step
        val runs = m.runs.single().map { run -> run.map { it.toList() } }
        assertEquals(listOf(listOf(listOf(sot)), listOf(listOf(sot, en, transcribe, noTs), listOf(1), listOf(2))), runs)
        assertFalse(r.truncated); assertFalse(r.hitTokenLimit)
        assertEquals(2, m.closedRuns)
        assertEquals(1, m.encodes, "the encoder runs once per window")
    }

    @Test fun detectsHindiFromTheLanguageLogits() {
        val r = WhisperDecoder(tok).decode(says(6, 7, 8, lang = hi, langMargin = ln(3f)), mel)!!
        assertEquals("hi", r.language)
        assertEquals(0.75f, r.languageProbability, 1e-5f) // e^ln3 / (e^ln3 + e^0)
        assertEquals("नमस्ते kal", r.text)
    }

    @Test fun onlyTheConfiguredLanguagesCompete() {
        // a third language token (here <|translate|>, id 14, standing in for <|fr|>) with the highest logit is ignored
        val m = FakeWhisper { _, step, _ -> if (step == 0) FloatArray(TestVocab.VOCAB).also { it[14] = 50f; it[en] = 1f; it[hi] = 2f } else FakeWhisper.prefer(eot) }
        assertEquals("hi", WhisperDecoder(tok).decode(m, mel)!!.language)
        val forced = FakeWhisper { _, _, _ -> FakeWhisper.prefer(eot) }
        val r = WhisperDecoder(tok, DecodeOptions(forcedLanguage = "en")).decode(forced, mel)!!
        assertEquals("en", r.language); assertEquals(listOf(sot, en, transcribe, noTs), forced.steps.single()[1].toList())
    }

    @Test fun specialTokensAreNeverChosen() {
        // the timestamp and <|startoftranscript|> have the highest logits; the best ordinary token wins instead
        val m = FakeWhisper { _, step, fed ->
            when {
                step == 0 -> FakeWhisper.prefer(en)
                fed.last() == 2 -> FakeWhisper.prefer(eot)
                else -> FakeWhisper.prefer(18, 30f, mapOf(sot to 25f, 2 to 3f))
            }
        }
        val r = WhisperDecoder(tok).decode(m, mel)!!
        assertEquals(listOf(2), r.tokens)
    }

    @Test fun theFirstTokenIsNeitherEndOfTextNorABlank() {
        val m = FakeWhisper { _, step, _ ->
            when (step) {
                0 -> FakeWhisper.prefer(en)
                1 -> FakeWhisper.prefer(eot, 20f, mapOf(0 to 15f, 3 to 1f)) // eot, then the lone space, then " at"
                else -> FakeWhisper.prefer(eot)
            }
        }
        assertEquals(listOf(3), WhisperDecoder(tok).decode(m, mel)!!.tokens)
    }

    @Test fun stopsAtTheTokenLimit() {
        var n = 0
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(en) else FakeWhisper.prefer(1 + (n++ % 5)) }
        val r = WhisperDecoder(tok, DecodeOptions(maxTokens = 7)).decode(m, mel)!!
        assertEquals(7, r.tokens.size)
        assertTrue(r.truncated); assertTrue(r.hitTokenLimit)
        assertEquals(1 + 1 + 6, m.steps.single().size) // sot, prompt, then a step for every token but the last
    }

    @Test fun aRepetitionLoopIsCutToOneCopy() {
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(en) else FakeWhisper.prefer(if ((step - 1) % 2 == 0) 1 else 2) }
        val r = WhisperDecoder(tok, DecodeOptions(maxTokens = 100)).decode(m, mel)!!
        assertEquals(listOf(1, 2), r.tokens)
        assertEquals("call mom", r.text)
        assertTrue(r.truncated); assertFalse(r.hitTokenLimit, "a loop is not more speech")
    }

    @Test fun confidenceIsTheMeanProbabilityOfTheChosenTokens() {
        // two tokens, each with probability p = e^2 / (e^2 + (allowed - 1)) among the allowed tokens
        val r = WhisperDecoder(tok).decode(says(1, 2), mel)!!
        val allowedAfterFirst = 10 + 1 // ten ordinary tokens and <|endoftext|>
        val allowedFirst = 9 // no blank, no <|endoftext|>
        val p1 = exp(10.0) / (exp(10.0) + (allowedFirst - 1))
        val p2 = exp(10.0) / (exp(10.0) + (allowedAfterFirst - 1))
        assertEquals(((p1 + p2) / 2).toFloat(), r.meanProbability, 1e-6f)
        assertEquals((ln(p1) + ln(p2)) / 2, r.avgLogProb, 1e-9)
    }

    @Test fun aWindowWithoutSpeechIsDropped() {
        // P(no speech) high at the first step, and the text that follows is unlikely
        val m = FakeWhisper { _, step, _ ->
            when (step) {
                0 -> FloatArray(TestVocab.VOCAB).also { it[16] = 12f; it[en] = 1f }
                1 -> FloatArray(TestVocab.VOCAB).also { it[9] = 0.1f } // "." barely ahead of everything
                else -> FakeWhisper.prefer(eot)
            }
        }
        val r = WhisperDecoder(tok).decode(m, mel)!!
        assertTrue(r.noSpeechProbability > 0.6f)
        assertTrue(r.skipped); assertEquals("", r.text)
    }

    @Test fun stopsWhenAsked() {
        var stop = false
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(en) else { if (step == 3) stop = true; FakeWhisper.prefer(1) } }
        assertNull(WhisperDecoder(tok, DecodeOptions(maxTokens = 50)).decode(m, mel) { stop })
        assertEquals(2, m.closedRuns, "both decoder runs are closed when stopped")
    }

    @Test fun theSuppressListsAreApplied() {
        // " call" (1) is the best token but suppressed; " mom" (2) is best on the first step but begin-suppressed
        val m = FakeWhisper { _, step, _ ->
            when (step) {
                0 -> FakeWhisper.prefer(en)
                1 -> FakeWhisper.prefer(1, 20f, mapOf(2 to 15f, 3 to 10f))
                2 -> FakeWhisper.prefer(1, 20f, mapOf(2 to 15f))
                else -> FakeWhisper.prefer(eot)
            }
        }
        assertEquals(listOf(3, 2), WhisperDecoder(tok, DecodeOptions(suppress = setOf(1), beginSuppress = setOf(2))).decode(m, mel)!!.tokens)
        // <|endoftext|> can never be suppressed for good, or decoding would never end
        val e = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(en) else if (step == 1) FakeWhisper.prefer(1) else FakeWhisper.prefer(eot) }
        assertEquals(listOf(1), WhisperDecoder(tok, DecodeOptions(suppress = setOf(eot))).decode(e, mel)!!.tokens)
    }

    @Test fun theTokenLimitFitsWhispersContext() {
        assertEquals(440, DecodeOptions().maxTokens)
        var n = 0
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(en) else FakeWhisper.prefer(1 + (n++ % 7)) }
        val r = WhisperDecoder(tok, DecodeOptions(maxTokens = 10_000, maxRepeats = 1_000)).decode(m, mel)!!
        assertEquals(WhisperDecoder.MAX_TEXT_TOKENS, r.tokens.size)
        assertTrue(4 + r.tokens.size - 1 <= 448, "every position fed fits the 448-token context")
    }

    @Test fun repeatTail() {
        val d = WhisperDecoder(tok, DecodeOptions(maxRepeats = 3))
        assertEquals(2, d.repeatTail(listOf(5, 1, 1, 1)))
        assertEquals(4, d.repeatTail(listOf(1, 2, 1, 2, 1, 2)))
        assertEquals(0, d.repeatTail(listOf(1, 2, 1, 2, 1, 3)))
        assertEquals(0, d.repeatTail(listOf(1, 1)))
    }
}

class TranscriberTest {
    private val tok = TestVocab.tokenizer

    @Test fun windowsAreThirtySecondsWithoutOverlap() {
        assertEquals(emptyList(), Transcriber.windows(0))
        assertEquals(listOf(0 until 100), Transcriber.windows(100)) // a very short note is still decoded
        assertEquals(listOf(0 until 480_000), Transcriber.windows(480_000))
        assertEquals(listOf(0 until 480_000, 480_000 until 960_000, 960_000 until 1_040_000), Transcriber.windows(16_000 * 65))
        // a tail under 0.3 s after a full window is dropped
        assertEquals(listOf(0 until 480_000), Transcriber.windows(480_000 + 4_000))
        assertEquals(20, Transcriber.windows(VoiceFormat.MAX_SAMPLES).size)
    }

    private fun tone(seconds: Int, silentFrom: Int = Int.MAX_VALUE, silentTo: Int = -1) = FloatArray(16_000 * seconds) {
        val sec = it / 16_000
        if (sec in silentFrom until silentTo) 0f else (0.3 * sin(2 * PI * 300 * it / 16_000)).toFloat()
    }

    @Test fun longAudioIsDecodedWindowByWindowAndJoined() {
        // window 0 says "call mom" in English, window 1 is silent (skipped without the model), window 2 says "नमस्ते kal" in Hindi
        val m = FakeWhisper { window, step, _ ->
            val hindi = window == 1 // the second decoded window is the third audio window
            when {
                step == 0 -> FakeWhisper.prefer(if (hindi) 13 else 12)
                hindi -> FakeWhisper.prefer(listOf(6, 7, 8).getOrElse(step - 1) { 10 })
                else -> FakeWhisper.prefer(listOf(1, 2).getOrElse(step - 1) { 10 })
            }
        }
        val progress = ArrayList<Pair<Int, Int>>()
        val r = Transcriber(m, tok).transcribe(tone(75, silentFrom = 30, silentTo = 60), onWindow = { d, t -> progress += d to t })!!
        assertEquals("call mom नमस्ते kal", r.text)
        assertEquals(2, m.encodes)
        assertEquals(3, r.windows); assertEquals(1, r.skippedWindows)
        assertEquals(listOf("hi", "en"), r.languages) // three Hindi tokens, two English
        assertEquals(listOf(1 to 3, 2 to 3, 3 to 3), progress)
        assertTrue(r.confidence in 0.99f..1f)
    }

    @Test fun silenceGivesAnEmptyTranscriptWithoutRunningTheModel() {
        val m = FakeWhisper { _, _, _ -> error("not called") }
        val r = Transcriber(m, tok).transcribe(FloatArray(16_000 * 5))!!
        assertEquals("", r.text); assertEquals(0f, r.confidence); assertEquals(0, m.encodes)
    }

    @Test fun stopBetweenWindowsReturnsNull() {
        var windows = 0
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(12) else FakeWhisper.prefer(10) }
        assertNull(Transcriber(m, tok).transcribe(tone(65), shouldStop = { windows >= 1 }, onWindow = { d, _ -> windows = d }))
        assertEquals(1, m.encodes)
    }

    @Test fun aWindowThatHitsTheTokenLimitIsDecodedAgainInHalves() {
        // the full window runs out of tokens; each half then says "call mom" and ends
        var n = 0
        val m = FakeWhisper { window, step, _ ->
            when {
                step == 0 -> FakeWhisper.prefer(12)
                window == 0 -> FakeWhisper.prefer(1 + (n++ % 5))
                else -> FakeWhisper.prefer(listOf(1, 2).getOrElse(step - 1) { 10 })
            }
        }
        val r = Transcriber(m, tok, DecodeOptions(maxTokens = 20, maxRepeats = 100)).transcribe(tone(30))!!
        assertEquals(3, m.encodes)
        assertEquals("call mom call mom", r.text)
    }

    @Test fun textThatStillDoesNotFitIsMarkedNotDropped() {
        var n = 0
        val m = FakeWhisper { _, step, _ -> if (step == 0) FakeWhisper.prefer(12) else FakeWhisper.prefer(1 + (n++ % 5)) }
        val r = Transcriber(m, tok, DecodeOptions(maxTokens = 10, maxRepeats = 100)).transcribe(tone(30))!!
        assertEquals(1 + 2 + 4, m.encodes) // the window, its halves, their quarters
        assertEquals(4, Regex(" …").findAll(r.text).count(), r.text)
        assertTrue(r.text.endsWith(" …"))
    }
}

