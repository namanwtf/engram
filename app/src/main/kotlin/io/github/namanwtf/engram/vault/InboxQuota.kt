package io.github.namanwtf.engram.vault

import io.github.namanwtf.engram.core.inbox.SealedInbox
import java.io.File

/** One sealed envelope waiting in the inbox: its file name and size (nothing else is known about it while locked). */
data class InboxFile(val name: String, val size: Long)

/**
 * How full the sealed inbox may get. Everything together is capped (count and bytes) so another app cannot fill the disk through a
 * share. Notifications arrive on their own and can be many, so they have a smaller share of their own and are the first to go: when a
 * new capture does not fit, the oldest notification envelopes are dropped to make room, so a notification storm can never block the
 * person's own share or tile capture. Notification envelopes are told apart by their file name (see [NOTIFICATION_SUFFIX]).
 */
object InboxQuota {
    const val MAX_FILES = 500
    const val MAX_BYTES = 256L * 1024 * 1024
    const val MAX_NOTIFICATION_FILES = 300
    const val MAX_NOTIFICATION_BYTES = 32L * 1024 * 1024
    const val SUFFIX = ".env"
    const val NOTIFICATION_SUFFIX = ".n.env"

    fun isNotification(name: String) = name.endsWith(NOTIFICATION_SUFFIX)

    /**
     * The envelopes to delete so a new one of [newSize] bytes fits, oldest notification first; null when it cannot fit even then (the
     * inbox is full of other captures). File names start with a time-ordered id, so the smallest name is the oldest.
     */
    fun admit(files: List<InboxFile>, newSize: Long, notification: Boolean): List<String>? {
        val notifications = files.filter { isNotification(it.name) }.sortedBy { it.name }
        var count = files.size; var bytes = files.sumOf { it.size }
        var nCount = notifications.size; var nBytes = notifications.sumOf { it.size }
        val drop = ArrayList<String>()
        fun over() = count + 1 > MAX_FILES || bytes + newSize > MAX_BYTES ||
            (notification && (nCount + 1 > MAX_NOTIFICATION_FILES || nBytes + newSize > MAX_NOTIFICATION_BYTES))
        for (f in notifications) {
            if (!over()) break
            drop += f.name
            count--; bytes -= f.size; nCount--; nBytes -= f.size
        }
        return if (over()) null else drop
    }

    /**
     * Makes room in [dir] for a new envelope of [newSize] bytes: deletes the oldest waiting notification envelopes that [admit] names,
     * with their try counts, and returns how many were dropped; null when it cannot fit. Only waiting envelopes (`.env`, `.n.env`) are
     * counted; a voice note or any other capture is never dropped, and envelopes set aside (`.failed`) are not waiting. The caller holds
     * the inbox lock.
     */
    fun makeRoom(dir: File, newSize: Long, notification: Boolean): Int? {
        val files = dir.listFiles { x -> x.name.endsWith(SUFFIX) }.orEmpty().map { InboxFile(it.name, it.length()) }
        val drop = admit(files, newSize, notification) ?: return null
        for (name in drop) {
            File(dir, name).delete()
            File(dir, name + SealedInbox.TRIES).delete()
        }
        return drop.size
    }
}
