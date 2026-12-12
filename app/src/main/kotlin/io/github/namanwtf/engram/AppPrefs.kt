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

    /** The user has confirmed they wrote the recovery phrase down. */
    var phraseConfirmed: Boolean
        get() = p.getBoolean("phrase_confirmed", false)
        set(v) { p.edit().putBoolean("phrase_confirmed", v).apply() }

    var onboardingDone: Boolean
        get() = p.getBoolean("onboarding_done", false)
        set(v) { p.edit().putBoolean("onboarding_done", v).apply() }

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

    /**
     * A plain copy of which capture sources are on, so a share, a tile tap or the screenshot watcher can refuse a capture while the vault is
     * locked (the real consent lives in the encrypted database and is checked again when the inbox is opened). It holds on/off flags only.
     */
    fun sourceOn(key: String, default: Boolean): Boolean = p.getBoolean("src_$key", default)
    fun setSourceOn(key: String, on: Boolean) { p.edit().putBoolean("src_$key", on).apply() }

    /** Replaces every flag whose key starts with [prefix] (one app's notifications) with [flags], so a removed one does not linger. */
    fun replaceScoped(prefix: String, flags: Map<String, Boolean>) {
        val e = p.edit()
        p.all.keys.filter { it.startsWith("src_$prefix") }.forEach { e.remove(it) }
        flags.forEach { (k, v) -> e.putBoolean("src_$k", v) }
        e.apply()
    }

    /** The system photo or calendar request has been shown at least once, by permission name. */
    fun asked(permission: String): Boolean = p.getBoolean("asked_$permission", false)
    fun markAsked(permission: String) { p.edit().putBoolean("asked_$permission", true).apply() }

    /** Android blocked an access as a restricted setting the last time it was tried (shown on the Privacy screen until it is granted). */
    fun restrictedSeen(source: String): Boolean = p.getBoolean("restricted_$source", false)
    fun setRestrictedSeen(source: String, seen: Boolean) { p.edit().putBoolean("restricted_$source", seen).apply() }

    fun clear() { p.edit().clear().apply() }
}
