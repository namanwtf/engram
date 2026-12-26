package io.github.namanwtf.engram.ui.common

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Handyman
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StoredExtraction
import io.github.namanwtf.engram.core.model.UserState

@StringRes fun CaptureSource.labelRes(): Int = when (this) {
    CaptureSource.MANUAL -> R.string.source_manual
    CaptureSource.SHARE -> R.string.source_share
    CaptureSource.TILE -> R.string.source_tile
    CaptureSource.SCREENSHOT -> R.string.source_screenshot
    CaptureSource.CAMERA -> R.string.source_camera
    CaptureSource.VOICE -> R.string.source_voice
    CaptureSource.NOTIFICATION -> R.string.source_notification
    CaptureSource.CALENDAR -> R.string.source_calendar
    CaptureSource.CLIPBOARD -> R.string.source_clipboard
    CaptureSource.LINK -> R.string.source_link
    CaptureSource.IMPORT -> R.string.source_import
    CaptureSource.CALL_LOG -> R.string.source_call_log
    CaptureSource.PLACES -> R.string.source_places
    CaptureSource.DAY_PAGE -> R.string.source_day_page
}

/** One plain line on why a source is useful and what it reads. Shown beside its switch. */
@StringRes fun CaptureSource.whyRes(): Int = when (this) {
    CaptureSource.MANUAL -> R.string.source_manual_why
    CaptureSource.SHARE -> R.string.source_share_why
    CaptureSource.TILE -> R.string.source_tile_why
    CaptureSource.SCREENSHOT -> R.string.source_screenshot_why
    CaptureSource.CAMERA -> R.string.source_camera_why
    CaptureSource.VOICE -> R.string.source_voice_why
    CaptureSource.NOTIFICATION -> R.string.source_notification_why
    CaptureSource.CALENDAR -> R.string.source_calendar_why
    CaptureSource.CLIPBOARD -> R.string.source_clipboard_why
    CaptureSource.LINK -> R.string.source_link_why
    CaptureSource.IMPORT -> R.string.source_import_why
    CaptureSource.CALL_LOG -> R.string.source_call_log_why
    CaptureSource.PLACES -> R.string.source_places_why
    CaptureSource.DAY_PAGE -> R.string.source_day_page_why
}

/** The one line under a source's switch in Settings; [whyRes] is the longer explanation behind "More". */
@StringRes fun CaptureSource.shortRes(): Int = when (this) {
    CaptureSource.SHARE -> R.string.source_share_short
    CaptureSource.TILE -> R.string.source_tile_short
    CaptureSource.SCREENSHOT -> R.string.source_screenshot_short
    CaptureSource.CAMERA -> R.string.source_camera_short
    CaptureSource.VOICE -> R.string.source_voice_short
    CaptureSource.NOTIFICATION -> R.string.source_notification_short
    CaptureSource.CALENDAR -> R.string.source_calendar_short
    CaptureSource.CALL_LOG -> R.string.source_call_log_short
    CaptureSource.PLACES -> R.string.source_places_short
    else -> whyRes()
}

fun CaptureSource.icon(): ImageVector = when (this) {
    CaptureSource.MANUAL -> Icons.Outlined.Draw
    CaptureSource.SHARE -> Icons.Outlined.Share
    CaptureSource.TILE -> Icons.Outlined.Bolt
    CaptureSource.SCREENSHOT -> Icons.Outlined.Screenshot
    CaptureSource.CAMERA -> Icons.Outlined.PhotoCamera
    CaptureSource.VOICE -> Icons.Outlined.Mic
    CaptureSource.NOTIFICATION -> Icons.Outlined.Notifications
    CaptureSource.CALENDAR -> Icons.Outlined.CalendarMonth
    CaptureSource.CLIPBOARD -> Icons.Outlined.ContentPaste
    CaptureSource.LINK -> Icons.Outlined.Hub
    CaptureSource.IMPORT -> Icons.Outlined.Downloading
    CaptureSource.CALL_LOG -> Icons.Outlined.Call
    CaptureSource.PLACES -> Icons.Outlined.Place
    CaptureSource.DAY_PAGE -> Icons.Outlined.Today
}

/**
 * The sources a person can switch on or off: only the ones that exist. The share sheet, the Quick Settings tile, the screenshot watcher,
 * notifications from picked apps, the calendar and voice notes work today. Camera and paste are not built yet, so they are not offered:
 * a switch that does nothing would be a false promise. (Their consent keys, names and icons stay above, because the log, the timeline
 * filter and "Forget a source" talk about every source.) Add a source here in the same change that makes it work.
 */
val ToggleableSources: List<CaptureSource> =
    listOf(CaptureSource.SHARE, CaptureSource.TILE, CaptureSource.VOICE, CaptureSource.CAMERA, CaptureSource.SCREENSHOT, CaptureSource.NOTIFICATION, CaptureSource.CALENDAR,
        CaptureSource.CALL_LOG)

@StringRes fun ItemKind.labelRes(): Int = when (this) {
    ItemKind.NOTE -> R.string.kind_note
    ItemKind.MESSAGE -> R.string.kind_message
    ItemKind.SCREENSHOT -> R.string.kind_screenshot
    ItemKind.PHOTO -> R.string.kind_photo
    ItemKind.VOICE -> R.string.kind_voice
    ItemKind.MEETING -> R.string.kind_meeting
    ItemKind.WEB -> R.string.kind_web
    ItemKind.EVENT -> R.string.kind_event
    ItemKind.OTHER -> R.string.kind_other
    ItemKind.CALL -> R.string.kind_call
    ItemKind.STAY -> R.string.kind_stay
}

fun ItemKind.icon(): ImageVector = when (this) {
    ItemKind.NOTE -> Icons.AutoMirrored.Outlined.Notes
    ItemKind.MESSAGE -> Icons.Outlined.Sms
    ItemKind.SCREENSHOT -> Icons.Outlined.Screenshot
    ItemKind.PHOTO -> Icons.Outlined.Image
    ItemKind.VOICE -> Icons.Outlined.Mic
    ItemKind.MEETING -> Icons.Outlined.Groups
    ItemKind.WEB -> Icons.Outlined.Language
    ItemKind.EVENT -> Icons.Outlined.Event
    ItemKind.OTHER -> Icons.Outlined.MoreHoriz
    ItemKind.CALL -> Icons.Outlined.Call
    ItemKind.STAY -> Icons.Outlined.Place
}

@StringRes fun Sensitivity.labelRes(): Int = when (this) {
    Sensitivity.GENERAL -> R.string.sensitivity_general
    Sensitivity.PERSONAL -> R.string.sensitivity_personal
    Sensitivity.SENSITIVE -> R.string.sensitivity_sensitive
}

@StringRes fun UserState.labelRes(): Int = when (this) {
    UserState.AUTO -> R.string.state_auto
    UserState.CONFIRMED -> R.string.state_confirmed
    UserState.CORRECTED -> R.string.state_corrected
    UserState.REJECTED -> R.string.state_rejected
    UserState.KEPT -> R.string.state_kept
}

@StringRes fun CardKind.labelRes(): Int = when (this) {
    CardKind.REPLY_OWED -> R.string.card_reply_owed
    CardKind.FOLLOW_UP -> R.string.card_follow_up
    CardKind.TRAVEL -> R.string.card_travel
    CardKind.OTHER -> R.string.card_other
}

/** The extraction kinds the rules produce (see core ExtractionKind, stored lower case). Unknown kinds fall back to their own name. */
@StringRes fun extractionKindRes(kind: String): Int? = when (kind) {
    "date" -> R.string.ext_date
    "person" -> R.string.ext_person
    "org" -> R.string.ext_org
    "place" -> R.string.ext_place
    "promise" -> R.string.ext_promise
    "question" -> R.string.ext_question
    "booking" -> R.string.ext_booking
    "amount" -> R.string.ext_amount
    else -> null
}

/** A booking's type (core BookingAttrs.TYPE) in words; an unknown or missing type is a "Booking". */
@StringRes fun bookingTypeRes(type: String?): Int = when (type) {
    "flight" -> R.string.booking_flight
    "train" -> R.string.booking_train
    "bus" -> R.string.booking_bus
    "hotel" -> R.string.booking_hotel
    "cab" -> R.string.booking_cab
    "appointment" -> R.string.booking_appointment
    "event" -> R.string.kind_event
    else -> R.string.ext_booking
}

/**
 * The item screen's top bar: what the thing is. A booking the person has not rejected says its type (Flight, Train, Booking); a
 * picture, a screenshot or a voice note says so; anything else is a "Memory" (a shared message is not a "Note").
 */
@StringRes fun itemTitleRes(kind: ItemKind, extractions: List<StoredExtraction>): Int {
    val booking = extractions.firstOrNull { it.kind == "booking" && it.userState != UserState.REJECTED }
    if (booking != null) return bookingTypeRes(booking.attrs[BookingAttrs.TYPE])
    return when (kind) {
        ItemKind.PHOTO, ItemKind.SCREENSHOT, ItemKind.VOICE, ItemKind.MEETING, ItemKind.CALL, ItemKind.STAY -> kind.labelRes()
        else -> R.string.item_title
    }
}

/** What a few lines of core's search reasons mean in the person's language. "mentions <name>" keeps the name. */
fun searchReasonRes(reason: String): Pair<Int, String?> = when {
    reason == "words match" -> R.string.reason_words to null
    reason == "similar wording" -> R.string.reason_similar to null
    reason == "recent" -> R.string.reason_recent to null
    reason.startsWith("mentions") -> R.string.reason_mentions to reason.removePrefix("mentions").trim().ifEmpty { null }
    else -> R.string.reason_other to reason
}

/** What kind of file an attachment is, in words. The kinds Engram writes are "image", "thumb" (a screenshot's preview), "audio" and "file"; anything else reads as a file. */
@StringRes fun attachmentKindRes(kind: String): Int = when (kind) {
    "image" -> R.string.attachment_image
    "thumb" -> R.string.attachment_preview
    "audio" -> R.string.attachment_audio
    else -> R.string.attachment_file
}

/** The file type in words instead of a MIME string. */
@StringRes fun mimeLabelRes(mime: String): Int {
    val m = mime.lowercase().substringBefore(';').trim()
    return when {
        m.startsWith("image/") -> R.string.mime_image
        m.startsWith("audio/") -> R.string.mime_audio
        m.startsWith("video/") -> R.string.mime_video
        m == "application/pdf" -> R.string.mime_pdf
        m.startsWith("text/") -> R.string.mime_text
        else -> R.string.mime_other
    }
}

/** A note's type (D425), as the Note screen says it. */
@StringRes fun NoteType.labelRes(): Int = when (this) {
    NoteType.NOTE -> R.string.note_type_note
    NoteType.JOURNAL -> R.string.note_type_journal
    NoteType.TOPIC -> R.string.note_type_topic
    NoteType.LEARNED -> R.string.note_type_learned
    NoteType.HIGHLIGHT -> R.string.note_type_highlight
    NoteType.SKILL -> R.string.note_type_skill
    NoteType.CODE -> R.string.note_type_code
    NoteType.AI_SESSION -> R.string.note_type_ai_session
    NoteType.SCREENSHOT -> R.string.note_type_screenshot
    NoteType.PHOTO -> R.string.note_type_photo
    NoteType.VIDEO -> R.string.note_type_video
    NoteType.VOICE -> R.string.note_type_voice
    NoteType.LINK -> R.string.note_type_link
    NoteType.DOCUMENT -> R.string.note_type_document
    NoteType.MESSAGE -> R.string.note_type_message
    NoteType.EVENT -> R.string.note_type_event
    NoteType.CALL -> R.string.note_type_call
    NoteType.PLACE -> R.string.note_type_place
}

/** A line under the types whose name alone does not say what they are for, in the choice of a type; null for the others. */
@StringRes fun NoteType.summaryRes(): Int? = when (this) {
    NoteType.JOURNAL -> R.string.note_type_journal_summary
    NoteType.TOPIC -> R.string.note_type_topic_summary
    NoteType.LEARNED -> R.string.note_type_learned_summary
    NoteType.HIGHLIGHT -> R.string.note_type_highlight_summary
    NoteType.SKILL -> R.string.note_type_skill_summary
    NoteType.AI_SESSION -> R.string.note_type_ai_session_summary
    else -> null
}

fun NoteType.icon(): ImageVector = when (this) {
    NoteType.NOTE -> Icons.AutoMirrored.Outlined.Notes
    NoteType.JOURNAL -> Icons.Outlined.Today
    NoteType.TOPIC -> Icons.Outlined.Tag
    NoteType.LEARNED -> Icons.Outlined.Lightbulb
    NoteType.HIGHLIGHT -> Icons.Outlined.FormatQuote
    NoteType.SKILL -> Icons.Outlined.Handyman
    NoteType.CODE -> Icons.Outlined.Code
    NoteType.AI_SESSION -> Icons.Outlined.AutoAwesome
    NoteType.SCREENSHOT -> Icons.Outlined.Screenshot
    NoteType.PHOTO -> Icons.Outlined.Image
    NoteType.VIDEO -> Icons.Outlined.Videocam
    NoteType.VOICE -> Icons.Outlined.Mic
    NoteType.LINK -> Icons.Outlined.Link
    NoteType.DOCUMENT -> Icons.Outlined.Description
    NoteType.MESSAGE -> Icons.Outlined.ChatBubbleOutline
    NoteType.EVENT -> Icons.Outlined.Event
    NoteType.CALL -> Icons.Outlined.Call
    NoteType.PLACE -> Icons.Outlined.Place
}
