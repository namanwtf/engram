package io.github.namanwtf.engram.core.contacts

/**
 * A person's contact as Engram reads it on the device for a reminder (D479): a display name and, when the contacts app holds them, a
 * phone number and a messaging-app handle. Engram keeps no standing copy — a contact is read for one reminder and let go, and only the
 * single chosen recipient's detail is ever handed to Atom, after the person reads the draft and taps Send (spec 5.3). [app] is the
 * messaging app a draft should go through; it is null when the contacts app does not say, and Atom then asks the person which app.
 */
data class Contact(val name: String, val phone: String? = null, val app: String? = null) {
    /** A contact Engram could actually send to has at least a phone (or a messaging-app handle). A name alone is not sendable. */
    val sendable: Boolean get() = !phone.isNullOrBlank() || !app.isNullOrBlank()
}

/** Whether a dated contact event is a birthday or an anniversary (spec 2.4 nudge kinds; D479). */
enum class ContactEventKind(val wire: String) { BIRTHDAY("birthday"), ANNIVERSARY("anniversary") }

/**
 * A birthday or anniversary read from the contacts app (D479): whose it is and how to reach them, and the month/day it falls on. [year]
 * is null when the contacts app stored only a month and day (common for a birthday with no year). The recipient detail rides along so a
 * reminder built from this can be a sendable one (spec 5.3) without a second lookup; it is still only sent after a Send tap.
 */
data class ContactEvent(
    val name: String,
    val kind: ContactEventKind,
    val month: Int,
    val day: Int,
    val year: Int? = null,
    val phone: String? = null,
    val app: String? = null,
) {
    fun contact(): Contact = Contact(name, phone, app)
}

/** A contact event with the exact date of its next occurrence worked out (see [ContactRules.upcoming]). */
data class UpcomingContactEvent(val event: ContactEvent, val occurrenceYear: Int, val occurrenceMonth: Int, val occurrenceDay: Int)
