package io.github.namanwtf.engram

import android.content.Context
import androidx.core.content.edit

/** Settings that are not secrets (plain SharedPreferences): lock behaviour and which onboarding steps are done. */
class AppPrefs(context: Context) {
    private val p = context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE)

    /** How long Engram may stay in the background before it locks; 0 = lock as soon as it is left. */
    var lockDelayMs: Long
        get() = p.getLong("lock_delay_ms", 60_000L)
        set(v) { p.edit().putLong("lock_delay_ms", v).apply() }

    /**
     * "Ask to unlock Engram" (D436): whether opening Engram asks for the fingerprint or the screen lock. Off unless the person turns
     * it on; it governs only that gate (see [io.github.namanwtf.engram.ui.lock.lockStart]).
     */
    var askToUnlock: Boolean
        get() = p.getBoolean(KEY_ASK_TO_UNLOCK, ASK_TO_UNLOCK_DEFAULT)
        set(v) { p.edit { putBoolean(KEY_ASK_TO_UNLOCK, v) } }

    var lockOnScreenOff: Boolean
        get() = p.getBoolean("lock_on_screen_off", true)
        set(v) { p.edit().putBoolean("lock_on_screen_off", v).apply() }

    /**
     * "Translucent bars" (D446): whether the frosted/blurred glass look is allowed on the app's bars. On by default. Turning it off keeps
     * the bars as a plain translucent tint. The blur also turns itself off on its own in battery saver, on Android 11 and older, and on a
     * low-RAM phone, whatever this says; this is the person's own switch over the top.
     */
    var translucentBlur: Boolean
        get() = p.getBoolean("translucent_blur", true)
        set(v) { p.edit { putBoolean("translucent_blur", v) } }

    /** 0.1.0's first run: the person checked three words of the recovery phrase. Read only to hide the backup card for them. */
    var phraseConfirmed: Boolean
        get() = p.getBoolean("phrase_confirmed", false)
        set(v) { p.edit().putBoolean("phrase_confirmed", v).apply() }

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) { p.edit().putBoolean("onboarding_done", v).apply() }

    /**
     * The card "Save your backup words" (on Memory, D420) is gone for good: the person said they saved them (D100). A person who checked the phrase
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

    /**
     * Hide Engram in screenshots and in the recent apps screen (FLAG_SECURE). Off unless the person switches it on (D261, which
     * supersedes D101's "on"; confirmed by the owner in D435, where FLAG_SECURE is kept whatever this says only for the backup words).
     * The value is written only when the switch is used, so an install that never touched it reads the default, and a choice the
     * person made, on or off, is kept.
     */
    var hideInScreenshots: Boolean
        get() = hideFrom(if (p.contains(KEY_HIDE)) p.getBoolean(KEY_HIDE, HIDE_DEFAULT) else null)
        set(v) { p.edit().putBoolean(KEY_HIDE, v).apply() }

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
     * "Use Atom's AI" in Settings > AI and reading (D370): on for a new install and after the vault is deleted (the file is cleared); it
     * only does something once Atom is ready on this phone. A yes or no, nothing from the memory. The first read after an update from
     * the three-way choice moves the old answer over once ([aiUseFrom]) and removes the old keys.
     */
    var aiUseAtom: Boolean
        get() {
            if (p.contains(KEY_AI_USE)) return p.getBoolean(KEY_AI_USE, AI_USE_DEFAULT)
            val old = p.getString(OLD_AI_MODE, null)
            val v = aiUseFrom(null, old)
            if (old != null || p.contains(OLD_AI_PERSONAL) || p.contains(OLD_AI_WORK)) aiUseAtom = v
            return v
        }
        set(v) { p.edit().putBoolean(KEY_AI_USE, v).remove(OLD_AI_MODE).remove(OLD_AI_PERSONAL).remove(OLD_AI_WORK).apply() }

    /**
     * "Let Atom use a cloud model" under "Use Atom's AI" (D418): off for a new install, after an update and after the vault is deleted.
     * Off, every request asks for Atom's on-device model only (`on_device_only`); on, `allow_cloud`, and Atom may answer with the model
     * the person chose in Atom, cloud included. Sensitive items, calls and places are never sent either way.
     */
    var aiAllowCloud: Boolean
        get() = p.getBoolean(KEY_AI_CLOUD, AI_CLOUD_DEFAULT)
        set(v) { p.edit().putBoolean(KEY_AI_CLOUD, v).apply() }

    /** The one-time note before the first "Open in Atom" (Atom may use a cloud model, by its own settings) has been seen. */
    var openInAtomNoteSeen: Boolean
        get() = p.getBoolean("open_in_atom_note_seen", false)
        set(v) { p.edit().putBoolean("open_in_atom_note_seen", v).apply() }

    /** How many waiting notifications the inbox dropped to make room (a count, shown in Settings). */
    val droppedNotifications: Long get() = p.getLong("dropped_notifications", 0L)
    fun addDroppedNotifications(n: Int) { if (n > 0) p.edit().putLong("dropped_notifications", droppedNotifications + n).apply() }
    fun resetDroppedNotifications() { p.edit().remove("dropped_notifications").apply() }

    // ---- one-step setup (D417) --------------------------------------------------------------------------------------------------

    /** "Start" made a new memory: Android's photo access is asked once Memory is up (no explain step, the first screen said why). */
    var photosAtStart: Boolean
        get() = p.getBoolean("photos_at_start", false)
        set(v) { p.edit().putBoolean("photos_at_start", v).apply() }

    /**
     * The offer to bring in the screenshots already on the phone is still to be made: set only when "Start" made a new memory (never
     * for a restore or an update, whose memory may hold them already), cleared when the offer is answered, whatever the answer.
     */
    var pastShotsOffer: Boolean
        get() = p.getBoolean("past_shots_offer", false)
        set(v) { p.edit().putBoolean("past_shots_offer", v).apply() }

    /** When the screenshots source was last switched on (seconds): the watcher reads what comes after, the past ones end before it. */
    var screenshotsFrom: Long
        get() = p.getLong("screenshots_from", 0L)
        set(v) { p.edit().putLong("screenshots_from", v).apply() }

    /**
     * The bringing-in of past screenshots, newest first, so it goes on after Engram's process was stopped: how many are still to come
     * (0 when none runs), the oldest date it reaches back to (seconds), and the last one done (its date and media id).
     */
    var pastShotsLeft: Int
        get() = p.getInt("past_shots_left", 0)
        set(v) { p.edit().putInt("past_shots_left", v).apply() }
    var pastShotsSince: Long
        get() = p.getLong("past_shots_since", 0L)
        set(v) { p.edit().putLong("past_shots_since", v).apply() }
    var pastShotsBefore: Long
        get() = p.getLong("past_shots_before", 0L)
        set(v) { p.edit().putLong("past_shots_before", v).apply() }
    var pastShotsBeforeId: Long
        get() = p.getLong("past_shots_before_id", Long.MAX_VALUE)
        set(v) { p.edit().putLong("past_shots_before_id", v).apply() }

    // ---- setup and health (D120 to D125): times and flags only, nothing from the memory; cleared with the rest when the vault is deleted

    /**
     * The maker (an id of the maker table, "honor") whose app-launch and battery settings the person said they changed. Engram cannot
     * read those settings, so this is their word; a phone of another maker (a restore) asks again.
     */
    var makerStepDone: String
        get() = p.getString("maker_step_done", "").orEmpty()
        set(v) { p.edit().putString("maker_step_done", v).apply() }

    /** Android's "ignore battery optimisations" request has been shown once (after that, its settings list is opened instead). */
    var batteryAsked: Boolean
        get() = p.getBoolean("battery_asked", false)
        set(v) { p.edit().putBoolean("battery_asked", v).apply() }

    /** When the screenshot watcher's job was last found missing while its source was on (dropped by the phone) and armed again; 0 for never. */
    var screenshotJobLostAt: Long
        get() = p.getLong("screenshot_job_lost_at", 0L)
        set(v) { p.edit().putLong("screenshot_job_lost_at", v).apply() }

    /** When the screenshot watcher's job last ran (Android woke it for a change in the photos); 0 for never. */
    var screenshotJobRanAt: Long
        get() = p.getLong("screenshot_job_ran_at", 0L)
        set(v) { p.edit().putLong("screenshot_job_ran_at", v).apply() }

    /** Android's boot count when the screenshot job was last armed: a job missing after a restart was not dropped by the phone's cleaner. */
    var screenshotJobBoot: Int
        get() = p.getInt("screenshot_job_boot", -1)
        set(v) { p.edit().putInt("screenshot_job_boot", v).apply() }

    /**
     * Android's boot count that Engram knows it was started for: set by the boot receiver, or when the screenshot source is switched on;
     * -1 while that source is off. A higher count than this a while after a restart means the phone did not deliver the boot broadcast.
     */
    var bootSeen: Int
        get() = p.getInt("boot_seen", -1)
        set(v) { p.edit().putInt("boot_seen", v).apply() }

    /** Battery optimisation was off for Engram when last looked at (to notice the moment the person turns it off). */
    var batteryIgnoredSeen: Boolean
        get() = p.getBoolean("battery_ignored_seen", false)
        set(v) { p.edit().putBoolean("battery_ignored_seen", v).apply() }

    /** What an older version left of its briefs and reminders was cleared once ([LegacyCleanup], D420). */
    var legacyCleaned: Boolean
        get() = p.getBoolean("legacy_briefs_reminders_cleaned", false)
        set(v) { p.edit().putBoolean("legacy_briefs_reminders_cleaned", v).apply() }

    fun clear() { p.edit().clear().apply() }

    /**
     * The values of what D416, D417 and D420 removed (the offer after a screenshot, "Not now" on old screenshots, "Not now" on the setup
     * card; "Not now" on "What matters to you?" and the extras): nothing reads them any more.
     */
    fun dropRemoved() {
        if (REMOVED.any(p::contains)) p.edit().apply { REMOVED.forEach { remove(it) } }.apply()
    }

    companion object {
        private const val KEY_HIDE = "hide_in_screenshots"
        private val REMOVED = listOf(
            "shot_follow_up", "old_shots_card_snoozed_until", "setup_card_snoozed_until",
            "matters_card_snoozed_until", "extra_briefs", "extra_matters", "extras_decided",
        )

        /** "Hide Engram in screenshots and recent apps" for a person who never used the switch: off (D261, D435). */
        const val HIDE_DEFAULT = false

        /** "Ask to unlock Engram" for a person who never used the switch: off, easy by default (D436). */
        const val ASK_TO_UNLOCK_DEFAULT = false
        private const val KEY_ASK_TO_UNLOCK = "ask_to_unlock"

        /** The switch from what is stored: the person's own choice when there is one (null: never used), else [HIDE_DEFAULT]. */
        fun hideFrom(stored: Boolean?): Boolean = stored ?: HIDE_DEFAULT

        const val KEY_AI_USE = "ai_use_atom"
        const val KEY_AI_CLOUD = "ai_allow_cloud"
        /** "Let Atom use a cloud model" for a person who never chose: off (D418). */
        const val AI_CLOUD_DEFAULT = false
        /** The keys of the three-way choice before D370: the mode, "Include personal items" and "work in cloud AI". */
        const val OLD_AI_MODE = "ai_mode"
        const val OLD_AI_PERSONAL = "ai_include_personal"
        const val OLD_AI_WORK = "ai_work_in_cloud"
        /** "Use Atom's AI" for a person who never chose: on (D370). */
        const val AI_USE_DEFAULT = true

        /**
         * "Use Atom's AI" from what is stored (D372): the new switch when it was ever set; else the old mode, where "on_device" and
         * "cloud" both mean on (the cloud is gone, every request is on-device) and an "off" the person chose stays off; else on. The old
         * "Include personal items" and "work in cloud AI" answers are not read: one switch governs personal items now, as the owner allowed.
         */
        fun aiUseFrom(stored: Boolean?, oldMode: String?): Boolean = stored ?: when (oldMode) {
            "off" -> false
            else -> AI_USE_DEFAULT
        }

        /** The stored keys to remove and the keys to set (to true) so the flags under [prefix] are exactly [enabled]. */
        fun scopedPlan(stored: Set<String>, prefix: String, enabled: Set<String>): Pair<Set<String>, Set<String>> {
            val wanted = enabled.filter { it.startsWith(prefix) }.map { "src_$it" }.toSet()
            return stored.filter { it.startsWith("src_$prefix") && it !in wanted }.toSet() to wanted
        }
    }
}
