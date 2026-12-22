package io.github.namanwtf.engram.ui.lock

import java.lang.ref.WeakReference

/**
 * Whether the memory that is open now was opened through a check of the owner (D436): the prompt or the screen lock, or "continue"
 * on a phone with no screen lock at all (D20). Not what "Ask to unlock Engram" says now: someone holding an Engram that opened without
 * a check can turn the switch on without one, and must not gain anything by it.
 *
 * [current] is the open session (the vault's, one object per opening; null while locked). A check is remembered for that one session,
 * weakly, so it never keeps a locked session in memory, and it is gone when the memory locks: the next opening is a new session.
 */
class CheckedSession<S : Any>(private val current: () -> S?) {
    @Volatile private var checked: WeakReference<S>? = null

    /** The session open now was opened through a check (called right after it opened). */
    fun openedViaCheck() { checked = current()?.let { WeakReference(it) } }

    /** True only while the session that was checked is still the open one. */
    fun covered(): Boolean {
        val s = current() ?: return false
        return checked?.get() === s
    }
}
