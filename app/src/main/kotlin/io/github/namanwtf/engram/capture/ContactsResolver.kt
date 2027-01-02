package io.github.namanwtf.engram.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Event
import android.provider.ContactsContract.CommonDataKinds.Phone
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.contacts.Contact
import io.github.namanwtf.engram.core.contacts.ContactEvent
import io.github.namanwtf.engram.core.contacts.ContactEventKind
import io.github.namanwtf.engram.core.contacts.ContactRules

/**
 * Reads the phone's contacts on the device (D479), only to support the reminder send path: resolving the one person a reminder is for to
 * a number, and finding whose birthday or anniversary is near. Read only; nothing is written, nothing is kept standing, and nothing of a
 * contact leaves the phone here — the send itself is a separate, confirmed step that hands Atom the single chosen recipient (spec 5.3).
 *
 * Every read is guarded by [hasAccess]: with no READ_CONTACTS permission (the default — the permission is declared only once the feature
 * is switched on) every call returns nothing, so this class is inert until the person turns the feature on. The messaging app is left
 * unset; Atom asks the person which app before a send (spec 5.3), rather than Engram guessing one from the contacts app.
 */
class ContactsResolver(private val context: Context) {

    fun hasAccess(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    /**
     * The first contact whose display name matches [name] (compared by [ContactRules.normalizeName]) and has a phone number, or null.
     * Used to resolve the one recipient of a sendable reminder; a name with no number is not sendable and yields null.
     */
    fun resolve(name: String): Contact? {
        if (!hasAccess() || name.isBlank()) return null
        val target = ContactRules.normalizeName(name)
        return runCatching {
            context.contentResolver.query(
                Phone.CONTENT_URI,
                arrayOf(Phone.DISPLAY_NAME_PRIMARY, Phone.NUMBER),
                null, null, null,
            )?.use { c ->
                val nameCol = c.getColumnIndexOrThrow(Phone.DISPLAY_NAME_PRIMARY)
                val numCol = c.getColumnIndexOrThrow(Phone.NUMBER)
                while (c.moveToNext()) {
                    val display = if (c.isNull(nameCol)) "" else c.getString(nameCol).orEmpty()
                    val number = if (c.isNull(numCol)) "" else c.getString(numCol).orEmpty()
                    if (number.isNotBlank() && ContactRules.normalizeName(display) == target) {
                        return@use Contact(display.trim(), number.trim())
                    }
                }
                null
            }
        }.getOrNull()
    }

    /**
     * Every birthday and anniversary the contacts app holds, each with the person's name and (when the contact has one) a phone number,
     * so a reminder built from one can be sendable without a second lookup. The date math — whose event is near — is [ContactRules];
     * this only reads the rows. Returns an empty list without the permission.
     */
    fun events(): List<ContactEvent> {
        if (!hasAccess()) return emptyList()
        return runCatching {
            context.contentResolver.query(
                ContactsContract.Data.CONTENT_URI,
                arrayOf(ContactsContract.Data.DISPLAY_NAME_PRIMARY, Event.START_DATE, Event.TYPE, ContactsContract.Data.CONTACT_ID),
                "${ContactsContract.Data.MIMETYPE} = ?",
                arrayOf(Event.CONTENT_ITEM_TYPE),
                null,
            )?.use { c ->
                val nameCol = c.getColumnIndexOrThrow(ContactsContract.Data.DISPLAY_NAME_PRIMARY)
                val dateCol = c.getColumnIndexOrThrow(Event.START_DATE)
                val typeCol = c.getColumnIndexOrThrow(Event.TYPE)
                val idCol = c.getColumnIndexOrThrow(ContactsContract.Data.CONTACT_ID)
                val out = ArrayList<ContactEvent>()
                val phoneCache = HashMap<Long, String?>()
                while (c.moveToNext()) {
                    val kind = when (if (c.isNull(typeCol)) -1 else c.getInt(typeCol)) {
                        Event.TYPE_BIRTHDAY -> ContactEventKind.BIRTHDAY
                        Event.TYPE_ANNIVERSARY -> ContactEventKind.ANNIVERSARY
                        else -> null
                    } ?: continue
                    val name = (if (c.isNull(nameCol)) "" else c.getString(nameCol).orEmpty()).trim()
                    if (name.isBlank()) continue
                    val date = ContactRules.parseEventDate(if (c.isNull(dateCol)) null else c.getString(dateCol)) ?: continue
                    val contactId = if (c.isNull(idCol)) null else c.getLong(idCol)
                    val phone = contactId?.let { id -> phoneCache.getOrPut(id) { phoneFor(id) } }
                    out += ContactEvent(name, kind, date.month, date.day, date.year, phone)
                }
                out
            } ?: emptyList()
        }.getOrElse { emptyList() }
    }

    /** The first phone number of the contact with this id, or null. */
    private fun phoneFor(contactId: Long): String? = runCatching {
        context.contentResolver.query(
            Phone.CONTENT_URI, arrayOf(Phone.NUMBER),
            "${Phone.CONTACT_ID} = ?", arrayOf(contactId.toString()), null,
        )?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getString(0)?.trim()?.ifBlank { null } else null
        }
    }.getOrNull()
}
