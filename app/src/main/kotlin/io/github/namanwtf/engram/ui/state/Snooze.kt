package io.github.namanwtf.engram.ui.state

/**
 * Whether a "Not now" that put a card away for [length] still holds at [now]: until [until] has come, and never longer than [length]
 * from now. A clock moved back (by hand, or a phone that lost the time) makes `until - now` larger than the snooze ever was; the snooze
 * is then over at once, so a card can never be hidden for longer than intended (D277).
 */
fun snoozeHolds(until: Long, now: Long, length: Long): Boolean = now < until && until - now <= length
