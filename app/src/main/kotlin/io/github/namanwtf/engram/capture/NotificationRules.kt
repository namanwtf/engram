package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture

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
)

enum class SkipReason { OWN_APP, SOURCE_OFF, APP_NOT_ALLOWED, ONGOING, FOREGROUND_SERVICE, GROUP_SUMMARY, MEDIA, HIDDEN_BY_SYSTEM, EMPTY, DUPLICATE }

sealed interface NotificationDecision {
    data class Keep(val capture: NewCapture) : NotificationDecision
    data class Skip(val why: SkipReason) : NotificationDecision
}

/**
 * Remembers the last content seen per notification key, so an app that posts the same notification again (a progress tick, a re-sort,
 * a silent refresh) is kept once. Bounded: the oldest keys are dropped. Memory only; it holds a hash, never the text.
 */
class NotificationDedupe(private val capacity: Int = 256) {
    private val last = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > capacity
    }

    /** True when [key] last carried exactly [fingerprint]; otherwise records it and returns false. */
    @Synchronized fun repeated(key: String, fingerprint: Int): Boolean {
        if (last[key] == fingerprint) return true
        last[key] = fingerprint
        return false
    }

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
        if (dedupe.repeated(n.key, (title + "\u0000" + body).hashCode())) return skip(SkipReason.DUPLICATE)
        return NotificationDecision.Keep(
            NewCapture(
                source = CaptureSource.NOTIFICATION,
                kind = ItemKind.MESSAGE,
                text = body,
                title = title,
                createdAt = n.postTime,
                direction = Direction.INCOMING,
                sender = if (n.messaging && title.isNotEmpty()) title else null,
                app = n.pkg,
                thread = n.conversation?.takeIf { it.isNotBlank() }?.let { "${n.pkg}|$it" } ?: if (n.messaging && title.isNotEmpty()) "${n.pkg}|$title" else null,
                actor = "notification",
            ),
        )
    }

    /** Text as the person would read it: no control characters, no runs of blank space. */
    fun clean(s: CharSequence?): String {
        if (s == null) return ""
        val sb = StringBuilder(s.length)
        for (ch in s) sb.append(if (ch == '\n' || !ch.isISOControl()) ch else ' ')
        return sb.toString().lines().joinToString("\n") { it.trim().replace(Regex("\\s+"), " ") }.replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
