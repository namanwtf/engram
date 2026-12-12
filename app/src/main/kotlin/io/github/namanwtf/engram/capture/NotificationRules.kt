package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.NotificationKey

/**
 * What the listener read from one posted notification, as plain values (no Android types, so every rule below is tested on the JVM).
 * Only these fields are ever read: title, text, big text, the app and the time, plus the flags that decide whether it is kept.
 */
data class PostedNotification(
    val key: String,
    val pkg: String,
    val postTime: Long,
    val title: String?,
    val text: String?,
    val bigText: String?,
    val ongoing: Boolean = false,
    val foregroundService: Boolean = false,
    val groupSummary: Boolean = false,
    val media: Boolean = false,
    /** The app marked it secret (`VISIBILITY_SECRET`): it does not want its content shown outside the app. */
    val secret: Boolean = false,
    /** Android replaced its content before handing it to listeners (sensitive-content redaction, Android 15 and newer). */
    val redacted: Boolean = false,
    /** A chat message (messaging style or the message category): its title is the sender. */
    val messaging: Boolean = false,
    /** The conversation it belongs to, when the app says (a shortcut id), so replies can be matched to questions. */
    val conversation: String? = null,
    /** A chat with more than one other person (`EXTRA_IS_GROUP_CONVERSATION`): its title names the group, not a person. */
    val groupConversation: Boolean = false,
    /** Who wrote the newest message, when the app says (messaging style). */
    val lastSender: String? = null,
    /**
     * Posted in the profile Engram runs in. A work profile or a private space is another Android user: its notifications are never
     * kept, whatever app they come from (the person picked apps of this profile).
     */
    val ownProfile: Boolean = true,
)

enum class SkipReason { OTHER_PROFILE, OWN_APP, SOURCE_OFF, APP_NOT_ALLOWED, ONGOING, FOREGROUND_SERVICE, GROUP_SUMMARY, MEDIA, HIDDEN_BY_SYSTEM, EMPTY, DUPLICATE }

sealed interface NotificationDecision {
    /** Keep [capture]; once it is safely in the inbox, [NotificationDedupe.record] its [fingerprint] under [key]. */
    data class Keep(val capture: NewCapture, val key: String, val fingerprint: Int) : NotificationDecision
    data class Skip(val why: SkipReason) : NotificationDecision
}

/**
 * Remembers the last content kept per notification key, so an app that posts the same notification again (a progress tick, a re-sort,
 * a silent refresh) is kept once. Bounded: the oldest keys are dropped. Memory only, in the listener's process: it holds a hash, never
 * the text, and starts empty after the process is restarted (a notification still on screen then may be kept a second time when its
 * app updates it; the memory has no cross-process record of what was seen).
 */
class NotificationDedupe(private val capacity: Int = 256) {
    private val last = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > capacity
    }

    /** True when [key] was last kept with exactly [fingerprint]. Records nothing. */
    @Synchronized fun repeated(key: String, fingerprint: Int): Boolean = last[key] == fingerprint

    /** Called once the capture is in the inbox: a capture that could not be saved is tried again when its app posts it again. */
    @Synchronized fun record(key: String, fingerprint: Int) { last[key] = fingerprint }

    @Synchronized fun clear() = last.clear()
}

object NotificationRules {
    const val MAX_TEXT = 4_000

    /**
     * Keeps a notification only when the source is on, its app is on the person's list, it is an ordinary notification (not ongoing, not
     * a foreground service, not a group summary, not media controls), Android did not hide its content, it says something, and it is not
     * the same content again under the same key. A hidden notification is dropped whole: no marker, no title, and nothing is read
     * another way (no public version, no other extras).
     */
    fun decide(n: PostedNotification, ownPackage: String, sourceOn: Boolean, appAllowed: (String) -> Boolean, dedupe: NotificationDedupe): NotificationDecision {
        fun skip(r: SkipReason) = NotificationDecision.Skip(r)
        if (!n.ownProfile) return skip(SkipReason.OTHER_PROFILE)
        if (n.pkg == ownPackage || n.pkg.startsWith("$ownPackage.")) return skip(SkipReason.OWN_APP)
        if (!sourceOn) return skip(SkipReason.SOURCE_OFF)
        if (!appAllowed(n.pkg)) return skip(SkipReason.APP_NOT_ALLOWED)
        if (n.ongoing) return skip(SkipReason.ONGOING)
        if (n.foregroundService) return skip(SkipReason.FOREGROUND_SERVICE)
        if (n.groupSummary) return skip(SkipReason.GROUP_SUMMARY)
        if (n.media) return skip(SkipReason.MEDIA)
        if (n.secret || n.redacted) return skip(SkipReason.HIDDEN_BY_SYSTEM)
        val title = clean(n.title)
        val text = clean(n.text)
        val big = clean(n.bigText)
        // the expanded text usually contains the short one; keep the longer form once
        val body = when {
            big.isEmpty() -> text
            text.isEmpty() || big.contains(text) -> big
            else -> "$text\n$big"
        }.take(MAX_TEXT)
        if (body.isEmpty() && title.isEmpty()) return skip(SkipReason.EMPTY)
        val fingerprint = (title + "\u0000" + body).hashCode()
        if (dedupe.repeated(n.key, fingerprint)) return skip(SkipReason.DUPLICATE)
        // the person who wrote: the app's own sender name, else the title of a one-to-one chat; a group's title names the group
        val sender = clean(n.lastSender).ifEmpty { null } ?: if (n.messaging && !n.groupConversation && title.isNotEmpty()) title else null
        return NotificationDecision.Keep(
            key = n.key, fingerprint = fingerprint,
            capture = NewCapture(
                source = CaptureSource.NOTIFICATION,
                kind = ItemKind.MESSAGE,
                text = body,
                title = title,
                createdAt = n.postTime,
                direction = Direction.INCOMING,
                sender = sender,
                app = n.pkg,
                thread = n.conversation?.takeIf { it.isNotBlank() }?.let { "${n.pkg}|$it" } ?: if (n.messaging && title.isNotEmpty()) "${n.pkg}|$title" else null,
                actor = "notification",
                // the same notification with the same content always has the same key, in any process: a repeat after a restart is the
                // same item, and one the person forgot is not kept again
                sourceKey = sourceKey(n.pkg, n.key, title, body),
            ),
        )
    }

    /**
     * Whether Android may block notification access as a "restricted setting": Android 13 and newer, for an app the package installer
     * put on the phone from a file on it or a file downloaded by a browser ([PACKAGE_SOURCE_LOCAL_FILE], [PACKAGE_SOURCE_DOWNLOADED_FILE]).
     * Installed by a store, by another installer app, by adb, or below Android 13, a refusal is just a refusal. [packageSource] is null
     * when Android does not say.
     */
    fun restrictedSettingsPossible(sdk: Int, packageSource: Int?): Boolean =
        sdk >= 33 && (packageSource == PACKAGE_SOURCE_LOCAL_FILE || packageSource == PACKAGE_SOURCE_DOWNLOADED_FILE)

    /** The values of `PackageInstaller.PACKAGE_SOURCE_LOCAL_FILE` and `PACKAGE_SOURCE_DOWNLOADED_FILE` (Android 13). */
    const val PACKAGE_SOURCE_LOCAL_FILE = 3
    const val PACKAGE_SOURCE_DOWNLOADED_FILE = 4

    /** See [NotificationKey.of]. */
    fun sourceKey(pkg: String, key: String, title: String, body: String): String = NotificationKey.of(pkg, key, title, body)

    /** Text as the person would read it: no control characters, no runs of blank space. */
    fun clean(s: CharSequence?): String {
        if (s == null) return ""
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(if (ch == '\n' || !ch.isISOControl()) ch else ' ')
        return sb.toString().lines().joinToString("\n") { it.trim().replace(Regex("\\s+"), " ") }.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
