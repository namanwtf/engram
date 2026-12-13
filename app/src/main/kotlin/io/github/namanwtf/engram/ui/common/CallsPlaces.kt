package io.github.namanwtf.engram.ui.common

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallPresentation
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.ui.state.CallsPlacesModel

/** The calls-and-places model of the open memory, for the rows and screens that show a call or a stay; null in previews. */
val LocalCallsPlaces = staticCompositionLocalOf<CallsPlacesModel?> { null }

/** Whole minutes, or seconds under a minute, or hours and minutes. */
@Composable
fun durationText(seconds: Long): String = when {
    seconds < 60 -> stringResource(R.string.duration_seconds, seconds.toInt())
    seconds < 3_600 -> stringResource(R.string.duration_minutes, (seconds / 60).toInt())
    else -> stringResource(R.string.duration_hours, (seconds / 3_600).toInt(), ((seconds % 3_600) / 60).toInt())
}

/** Metres under a kilometre, else kilometres with one decimal. */
@Composable
fun distanceText(m: Double): String =
    if (m < 1_000) stringResource(R.string.distance_m, (m / 10).toInt() * 10) else stringResource(R.string.distance_km, m / 1_000)

@Composable
fun timeRange(from: Long, to: Long): String = stringResource(R.string.time_range, Format.time(from), Format.time(to))

@StringRes fun CallType.labelRes(): Int = when (this) {
    CallType.INCOMING -> R.string.call_incoming
    CallType.OUTGOING -> R.string.call_outgoing
    CallType.MISSED -> R.string.call_missed
    CallType.REJECTED -> R.string.call_rejected
    CallType.VOICEMAIL -> R.string.call_voicemail
}

/** Who a call was with, as said on screen: the name, else the number, else what the network said ("Hidden number"). */
@Composable
fun callWho(c: CallDetails): String = c.name ?: c.number.ifBlank {
    stringResource(
        when (c.presentation) {
            CallPresentation.HIDDEN -> R.string.call_hidden_number
            CallPresentation.PAYPHONE -> R.string.call_payphone
            else -> R.string.call_unknown_number
        },
    )
}

/** "Call with Asha, 4 min", "Missed call from Asha". */
@Composable
fun callTitle(c: CallDetails): String = when (c.type) {
    CallType.MISSED -> stringResource(R.string.call_missed_from, callWho(c))
    CallType.REJECTED -> stringResource(R.string.call_rejected_from, callWho(c))
    CallType.VOICEMAIL -> stringResource(R.string.call_voicemail_from, callWho(c))
    else -> stringResource(R.string.call_with, callWho(c), durationText(c.durationS))
}

/** "At Home, 9:10–18:40"; a place without a name says how far the closest named place is, or only the times. */
@Composable
fun stayTitle(s: StayDetails): String {
    val range = timeRange(s.arrivedAt, s.leftAt)
    return when {
        s.placeName != null -> stringResource(R.string.stay_at, s.placeName!!, range)
        s.nearName != null && s.nearM != null -> stringResource(R.string.stay_near, distanceText(s.nearM!!), s.nearName!!, range)
        else -> stringResource(R.string.stay_unnamed, range)
    }
}

/** The title of a call or a stay, made from what was kept (in the phone's language), or null for any other item. */
@Composable
fun localTitle(item: Item): String? = item.call?.let { callTitle(it) } ?: item.stay?.let { stayTitle(it) }
