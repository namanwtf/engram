package io.github.namanwtf.engram.core.model

/**
 * What kind of memory a note is (D425, plan "What Engram becomes"), so an AI can later ask for exactly one kind (step 6). Kept small:
 * the things you see and save, files, the knowledge kinds, skills, code and work with AIs, and the four kinds a source makes on its
 * own. Anything that fits none of them is a [NOTE]. The wire values are stored and exported: never rename one.
 *
 * - Seen and saved: [SCREENSHOT], [PHOTO], [VIDEO], [VOICE] (a voice note or any recording), [LINK] (a post or page shared from an app).
 * - Files: [DOCUMENT] (PDF, Word, a spreadsheet, slides, text).
 * - Knowledge: [NOTE], [JOURNAL] (a day's entry; the day pages of step 5 gather them), [TOPIC], [LEARNED], [HIGHLIGHT].
 * - [SKILL] (how-to steps, prompts, checklists, recipes for tasks), [CODE] (snippets, commands, projects), [AI_SESSION] (what a session
 *   with an AI decided, learned or left to do).
 * - Made by a source: [MESSAGE] (a notification), [EVENT] (a calendar event), [CALL] and [PLACE] (a stay), the last two local only.
 */
enum class NoteType(val wire: String) {
    NOTE("note"), JOURNAL("journal"), TOPIC("topic"), LEARNED("learned"), HIGHLIGHT("highlight"),
    SKILL("skill"), CODE("code"), AI_SESSION("ai_session"),
    SCREENSHOT("screenshot"), PHOTO("photo"), VIDEO("video"), VOICE("voice"), LINK("link"), DOCUMENT("document"),
    MESSAGE("message"), EVENT("event"), CALL("call"), PLACE("place");

    companion object {
        /** The type of a stored value; an unknown one (never written by this build) reads as a [NOTE]. */
        fun parse(s: String?): NoteType = entries.firstOrNull { it.wire == s } ?: NOTE
        fun known(s: String?): Boolean = entries.any { it.wire == s }

        /** The types the person may give a note on the Note screen: all but the two only a call log or location makes. */
        val choosable: List<NoteType> = entries.filter { it != CALL && it != PLACE }

        /**
         * The type a note gets when it is kept, from what it is (D425): the first rule that holds, in this order, so the same note always
         * gets the same type. Takes the stored strings, so a kind or source this build does not know (an old row, a damaged one) still
         * gets a type: the [NOTE] at the end.
         * 1. a source that makes one kind: a screenshot, a call, a stay, a calendar event, a notification, a note typed on a day page;
         * 2. a kind that says it: screenshot, voice, call, stay, event, message, web (a link);
         * 3. its files, whatever their order (thumbnails, a screenshot's preview, do not count): a video, else a picture, else a
         *    recording, else any other file is a document;
         * 4. a photo without a file (another app may say "photo"), else a note.
         * The migration to schema 13 (`Schema.MIGRATIONS`) does the same in SQL for the notes kept before; a test runs both over every
         * combination and fails if they ever differ.
         */
        fun derive(kind: String, source: String, mimes: List<String>): NoteType {
            when (source) {
                "screenshot" -> return SCREENSHOT
                "call_log" -> return CALL
                "places" -> return PLACE
                "calendar" -> return EVENT
                "notification" -> return MESSAGE
                "day_page" -> return JOURNAL
            }
            when (kind) {
                "screenshot" -> return SCREENSHOT
                "voice" -> return VOICE
                "call" -> return CALL
                "stay" -> return PLACE
                "event" -> return EVENT
                "message" -> return MESSAGE
                "web" -> return LINK
            }
            // spaces trimmed and ASCII letters lowered, exactly as SQLite's trim() and lower() do in the migration
            val types = mimes.map { m -> m.trim(' ').map { if (it in 'A'..'Z') it + 32 else it }.joinToString("") }
            return when {
                types.any { it.startsWith("video/") } -> VIDEO
                types.any { it.startsWith("image/") } -> PHOTO
                types.any { it.startsWith("audio/") } -> VOICE
                types.isNotEmpty() -> DOCUMENT
                kind == "photo" -> PHOTO
                else -> NOTE
            }
        }
    }
}

/** Who gave a note its type (D425): the capture that kept it, or the person. [AI] is reserved for step 6 and is never written yet. */
enum class TypeBy(val wire: String) {
    CAPTURE("capture"), PERSON("person"), AI("ai");

    companion object { fun parse(s: String?): TypeBy = entries.firstOrNull { it.wire == s } ?: CAPTURE }
}
