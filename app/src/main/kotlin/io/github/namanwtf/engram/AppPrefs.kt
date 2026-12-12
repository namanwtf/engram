package io.github.namanwtf.engram

import android.content.Context

/** Settings that are not secrets (plain SharedPreferences): lock behaviour and which onboarding steps are done. */
class AppPrefs(context: Context) {
    private val p = context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)

    /** How long Engram may stay in the background before it locks; 0 = lock as soon as it is left. */
    var lockDelayMs: Long
        get() = p.getLong("lock_delay_ms", 60_000L)
        set(v) { p.edit().putLong("lock_delay_ms", v).apply() }

    var lockOnScreenOff: Boolean
        get() = p.getBoolean("lock_on_screen_off", true)
        set(v) { p.edit().putBoolean("lock_on_screen_off", v).apply() }

    /** 0.1.0's first run: the person checked three words of the recovery phrase. Read only to hide the backup card for them. */
    var phraseConfirmed: Boolean
        get() = p.getBoolean("phrase_confirmed", false)
        set(v) { p.edit().putBoolean("phrase_confirmed", v).apply() }

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) { p.edit().putBoolean("onboarding_done", v).apply() }

    /**
     * The Home card "Save your backup words" is gone for good: the person said they saved them (D100). A person who checked the phrase
     * during 0.1.0's setup never sees it.
     */
    var backupCardGone: Boolean
        get() = p.getBoolean("backup_card_gone", phraseConfirmed)
        set(v) { p.edit().putBoolean("backup_card_gone", v).apply() }

    /** "Not now" on that card: it stays away until this time (milliseconds), then comes back (D100). */
    var backupCardSnoozedUntil: Long
        get() = p.getLong("backup_card_snoozed_until", 0L)
        set(v) { p.edit().putLong("backup_card_snoozed_until", v).apply() }

    /** When the backup words were on screen ([io.github.namanwtf.engram.capture.WordsWindows]): times only, nothing about the words. */
    var wordsShown: String
        get() = p.getString("words_shown", "").orEmpty()
        set(v) { p.edit().putString("words_shown", v).apply() }

    /** Hide Engram in screenshots and in the recent apps screen (FLAG_SECURE). On unless the person switches it off (D101). */
    var hideInScreenshots: Boolean
        get() = p.getBoolean("hide_in_screenshots", true)
        set(v) { p.edit().putBoolean("hide_in_screenshots", v).apply() }

    /** The last MediaStore row of a screenshot that was looked at, so the watcher only reads new ones. */
    var lastScreenshotId: Long
        get() = p.getLong("last_screenshot_id", -1L)
        set(v) { p.edit().putLong("last_screenshot_id", v).apply() }

    var lastScreenshotAdded: Long
        get() = p.getLong("last_screenshot_added", 0L)
        set(v) { p.edit().putLong("last_screenshot_added", v).apply() }

    /** The system photo-access request has been shown at least once (so a "no" that Android no longer asks about can be told from a first time). */
    var photoAccessAsked: Boolean
        get() = p.getBoolean("photo_access_asked", false)
        set(v) { p.edit().putBoolean("photo_access_asked", v).apply() }

    /** The system microphone request has been shown at least once (same reason as [photoAccessAsked]). */
    var micAccessAsked: Boolean
        get() = p.getBoolean("mic_access_asked", false)
        set(v) { p.edit().putBoolean("mic_access_asked", v).apply() }

    /** Read Devanagari (Hindi) text in pictures as well as Latin, on a phone whose language is not written in Devanagari. */
    var ocrAlsoHindi: Boolean
        get() = p.getBoolean("ocr_also_hindi", false)
        set(v) { p.edit().putBoolean("ocr_also_hindi", v).apply() }

    /** The set of installed model files for which failed OCR jobs were last put back in the queue (stored file names, no content). */
    var ocrRequeuedFor: String
        get() = p.getString("ocr_requeued_for", "").orEmpty()
        set(v) { p.edit().putString("ocr_requeued_for", v).apply() }

    /**
     * A plain copy of which capture sources are on, so a share, a tile tap or the screenshot watcher can refuse a capture while the vault is
     * locked (the real consent lives in the encrypted database and is checked again when the inbox is opened). It holds on/off flags only.
     */
    fun sourceOn(key: String, default: Boolean): Boolean = p.getBoolean("src_$key", default)
    fun setSourceOn(key: String, on: Boolean) { p.edit().putBoolean("src_$key", on).apply() }

    /**
     * Makes the flags whose key starts with [prefix] ("notification:") exactly [enabled]: only switched-on entries are written, and any
     * other one is removed, so the plain file never keeps the package name of an app that was switched off or forgotten.
     */
    fun replaceScoped(prefix: String, enabled: Set<String>) {
        val (remove, put) = scopedPlan(p.all.keys, prefix, enabled)
        val e = p.edit()
        remove.forEach { e.remove(it) }
        put.forEach { e.putBoolean(it, true) }
        e.apply()
    }

    /** The system photo or calendar request has been shown at least once, by permission name. */
    fun asked(permission: String): Boolean = p.getBoolean("asked_$permission", false)
    fun markAsked(permission: String) { p.edit().putBoolean("asked_$permission", true).apply() }

    /**
     * The source (its wire name) whose access flow sent the person to Android's settings and has not finished, so a grant made while
     * Engram's process was gone is still applied, and an abandoned one is cleaned up. Holds the name of a source, nothing else.
     */
    var pendingFlow: String?
        get() = p.getString("pending_flow", null)
        set(v) { p.edit().apply { if (v == null) remove("pending_flow") else putString("pending_flow", v) }.apply() }

    /**
     * "AI from Atom" in Settings > Privacy (D110): "off", "on_device" or "cloud". Off for a new install and after the vault is deleted
     * (the file is cleared). A word, nothing from the memory.
     */
    var aiMode: String
        get() = p.getString("ai_mode", "off").orEmpty()
        set(v) { p.edit().putString("ai_mode", v).apply() }

    /** "Include personal items (notifications, messages)" for AI from Atom; off by default. */
    var aiIncludePersonal: Boolean
        get() = p.getBoolean("ai_include_personal", false)
        set(v) { p.edit().putBoolean("ai_include_personal", v).apply() }

    /** The one-time note before the first "Open in Atom" (Atom may use a cloud model, by its own settings) has been seen. */
    var openInAtomNoteSeen: Boolean
        get() = p.getBoolean("open_in_atom_note_seen", false)
        set(v) { p.edit().putBoolean("open_in_atom_note_seen", v).apply() }

    /** How many waiting notifications the inbox dropped to make room (a count, shown in Settings). */
    val droppedNotifications: Long get() = p.getLong("dropped_notifications", 0L)
    fun addDroppedNotifications(n: Int) { if (n > 0) p.edit().putLong("dropped_notifications", droppedNotifications + n).apply() }
    fun resetDroppedNotifications() { p.edit().remove("dropped_notifications").apply() }

    fun clear() { p.edit().clear().apply() }

    companion object {
        /** The stored keys to remove and the keys to set (to true) so the flags under [prefix] are exactly [enabled]. */
        fun scopedPlan(stored: Set<String>, prefix: String, enabled: Set<String>): Pair<Set<String>, Set<String>> {
            val wanted = enabled.filter { it.startsWith(prefix) }.map { "src_$it" }.toSet()
            return stored.filter { it.startsWith("src_$prefix") && it !in wanted }.toSet() to wanted
        }
    }
}
