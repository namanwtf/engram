package io.github.namanwtf.engram.ui.common

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A button that can be tapped or pressed and held, like the Essential Key (D291): a tap is [onTap]; a press longer than Android's
 * long-press time is [onHoldStart] (with a short vibration), and [onHoldEnd] follows when the finger comes off or slides away. To
 * TalkBack it is a plain button named [label] whose double tap is [onTap], so the tap is always the accessible way.
 */
fun Modifier.tapOrHold(label: String, enabled: Boolean = true, onTap: () -> Unit, onHoldStart: () -> Unit, onHoldEnd: () -> Unit): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val tap by rememberUpdatedState(onTap)
    val start by rememberUpdatedState(onHoldStart)
    val end by rememberUpdatedState(onHoldEnd)
    semantics {
        role = Role.Button
        onClick(label) { if (enabled) tap(); enabled }
    }.then(
        if (!enabled) Modifier else Modifier.pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown()
                var up: PointerInputChange? = null
                var ended = false
                val inTime = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { up = waitForUpOrCancellation(); ended = true }
                if (inTime != null && ended) {
                    // let go before the long-press time: a tap (a finger that slid away is neither)
                    up?.let { it.consume(); tap() }
                    return@awaitEachGesture
                }
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                start()
                try { waitForUpOrCancellation()?.consume() } finally { end() }
            }
        },
    )
}
