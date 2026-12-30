package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.ai.AiProtocol

/**
 * Engram's fixed wording for a worker call (spec/cosmos-link-v1-memory.md sections 5.1, 6.8). Every `agent.prepare`/`agent.act` carries a
 * [title] and an [instruction]; both are **fixed per kind and hold no captured text**, so nothing the person wrote travels as an
 * instruction to Atom — the note's own words go only in the signal and the draft (6.8). The one exception the spec allows is that a title
 * may be filled with **at most one display name** of a person or place (≤ 60), cleaned and cut like any untrusted string.
 *
 * The instruction tells Atom what kind of thing to make; Atom builds its task from its own wording and reads the signal as data (Atom's
 * rule). Whether a prepared result is a message to send or a brief to read is Atom's call (`action`, spec 5.2), not inferred here from the
 * kind — so these instructions describe the intent and leave the send-versus-read decision to Atom and to Engram's single-recipient gate.
 *
 * Pure and Android-free: just strings, so it is shared by the worker and testable on the JVM. `place` is never handed to Atom (it stays on
 * the phone, 2.4), so it has no template and [titleFor]/[instructionFor] return null for it; an unknown kind falls back to a general brief.
 */
object NudgeTemplates {
    /** A display name in a title is cut to this (spec 2.4 `name` ≤ 60, 6.8 display name ≤ 60). */
    const val MAX_NAME = 60
    private const val NAME = "{name}"

    /** One kind's wording. [titled] is used when a display name is present (it contains [NAME]); [plain] when there is none. */
    private class T(val takesName: Boolean, val titled: String, val plain: String, val instruction: String)

    private fun read(plain: String, instruction: String) = T(false, plain, plain, instruction)
    private fun named(titled: String, plain: String, instruction: String) = T(true, titled, plain, instruction)

    // Known kinds (spec 2.4). The message-leaning ones take a recipient's name in the title; the rest are briefs to read.
    private val TABLE: Map<String, T> = mapOf(
        "birthday" to named(
            "Wish $NAME a happy birthday", "Wish them a happy birthday",
            "Draft a short, warm happy-birthday message to the single person in the signal. One or two sentences, personal and natural, with no hashtags and no links. Use only the facts the signal provides.",
        ),
        "anniversary" to named(
            "Send $NAME an anniversary note", "Send an anniversary note",
            "Draft a short, warm anniversary message to the single person in the signal. One or two sentences, warm and natural, with no hashtags and no links. Use only the facts the signal provides.",
        ),
        "followup" to named(
            "Follow up with $NAME", "Follow up",
            "Draft a brief, friendly follow-up message to the single person in the signal about the matter it describes. A sentence or two, natural, with no links. Use only the facts the signal provides.",
        ),
        "free" to named(
            "Check in with $NAME", "Check in with someone",
            "Draft a short, friendly check-in message to the single person in the signal. A sentence or two, warm and low-pressure, with no links. Use only the facts the signal provides.",
        ),
        "promise" to named(
            "A promise to $NAME", "A promise to keep",
            "Write a one-line brief of this promise from the signal: what was promised and by when. If the signal names the single person it was made to and it reads as a note to send, you may instead draft a short message to them. Use only the facts the signal provides.",
        ),
        "todo" to read(
            "A task reminder",
            "Write a one-line brief of this to-do from the signal: what it is and when it is due. Do not message anyone unless the signal clearly names one person to remind, in which case draft a short, friendly reminder to them. Use only the facts the signal provides.",
        ),
        "event" to read(
            "Your event is coming up",
            "Write a one-line brief of this upcoming event from the signal: what it is, when, and where if the signal gives it. Do not write a message to anyone.",
        ),
        "trip" to read(
            "Your trip is coming up",
            "Write a short brief of this upcoming trip from the signal: what and when, with any travel details it holds such as the mode, number, times, and where it is from and to. Do not write a message to anyone.",
        ),
        "booking" to read(
            "Your booking is coming up",
            "Write a short brief of this upcoming booking from the signal: what and when, with any details it holds such as the carrier, number, reference, and when check-in opens. Do not write a message to anyone.",
        ),
        "deadline" to read(
            "A deadline is near",
            "Write a one-line brief of this deadline from the signal: what is due and by when. Do not write a message to anyone.",
        ),
        "expiry" to read(
            "Something is expiring",
            "Write a one-line brief of this expiry from the signal: what is expiring and when. Do not write a message to anyone.",
        ),
        "delivery" to read(
            "A delivery is on the way",
            "Write a one-line brief of this delivery from the signal: what is arriving and when. Do not write a message to anyone.",
        ),
        "routine" to read(
            "A routine is due",
            "Write a one-line brief of this routine from the signal: what it is and when it is due. Do not write a message to anyone.",
        ),
        "price" to read(
            "A price to check",
            "Write a one-line brief of this price reminder from the signal: what to check and when. Do not write a message to anyone.",
        ),
    )

    private val GENERAL = read(
        "A reminder",
        "Write a one-line brief of this reminder from the signal: what it is and when. Do not write a message to anyone.",
    )

    /** `place` stays on the phone and is never handed to Atom (2.4); every other kind has a template, unknown ones falling back to a brief. */
    private fun template(kind: String): T? = if (kind == "place") null else TABLE[kind] ?: GENERAL

    /**
     * Engram's fixed `title` for the kind (spec 5.1), with at most one display [name] of a person or place in it (6.8). The name is cleaned
     * and cut to [MAX_NAME] like any untrusted string; a blank name, or a kind whose title takes none, yields the title with no name in it.
     * Null for `place`, which Engram never hands to Atom.
     */
    fun titleFor(kind: String, name: String? = null): String? {
        val t = template(kind) ?: return null
        val clean = name?.let { AiProtocol.cut(AiProtocol.clean(it), MAX_NAME) }?.takeIf { it.isNotBlank() }
        return if (t.takesName && clean != null) t.titled.replace(NAME, clean) else t.plain
    }

    /** Engram's fixed `instruction` template for the kind (spec 5.1), holding no captured text (6.8). Null for `place`. */
    fun instructionFor(kind: String): String? = template(kind)?.instruction

    /** True when the kind's title leaves room for a recipient's display name (6.8); false for a brief that names no one. */
    fun takesName(kind: String): Boolean = template(kind)?.takesName ?: false
}
