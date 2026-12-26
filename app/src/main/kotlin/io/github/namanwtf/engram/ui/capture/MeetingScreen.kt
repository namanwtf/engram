package io.github.namanwtf.engram.ui.capture

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.voice.RecorderState
import io.github.namanwtf.engram.core.voice.VoiceFormat
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogButton
import io.github.namanwtf.engram.ui.state.SessionModels
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Recording a meeting (D451), as a calm dialog over the app. "Start recording" opens the microphone (asking once, the first time)
 * and records up to 30 minutes; "Stop & save" keeps it, "Discard" throws it away. The recording is saved through the sealed inbox,
 * so it survives a lock, and Engram then transcribes it and asks Atom for the write-up and the to-dos — all on this phone.
 * Leaving the screen while recording keeps what was said: the microphone is never open in the background.
 */
@Composable
fun MeetingScreen(models: SessionModels, onClose: () -> Unit) {
    val meetings = models.controller.meetings
    val host = LocalEngramHost.current
    val activity = LocalActivity.current
    val state by meetings.state.collectAsStateWithLifecycle()
    val saving by meetings.saving.collectAsStateWithLifecycle()
    val rec = state as? RecorderState.Recording
    val recording = rec != null

    // a rotation recreates the Activity; that is not leaving. Leaving the screen for real keeps what was recorded until then.
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) meetings.stopAndSave() } }
    // the save has begun (a stop, or the 30-minute limit was reached): close the screen; the controller shows the saved message
    LaunchedEffect(saving) { if (saving) onClose() }

    CalmDialog(
        title = stringResource(R.string.meeting_title),
        onDismiss = { if (!recording) onClose() }, // while recording, only Stop or Discard leaves: a stray tap must not lose it
        text = if (recording) null else stringResource(R.string.meeting_lead),
        content = if (rec == null) null else ({ MeetingRecordingLine(rec) }),
        buttons = if (recording) {
            listOf(
                DialogButton(stringResource(R.string.meeting_discard), { meetings.discard(); onClose() }, destructive = true),
                DialogButton(stringResource(R.string.meeting_stop), meetings::toggle, primary = true),
            )
        } else {
            listOf(
                DialogButton(stringResource(R.string.action_not_now), onClose),
                DialogButton(stringResource(R.string.meeting_start), meetings::toggle, primary = true),
            )
        },
    )
    MicPromptDialogs(meetings, onAskPermission = host::onNeedsMeetingPermission, onOpenSettings = host::openAppSettings)
}

/** While recording: a red dot, "Recording the meeting", and the elapsed time out of the 30-minute cap. */
@Composable
private fun MeetingRecordingLine(rec: RecorderState.Recording) {
    val colors = MiuixTheme.colorScheme
    val max = clock(VoiceFormat.MEETING_MAX_SECONDS * 1000L)
    val nearLimit = rec.elapsedMs >= (VoiceFormat.MEETING_MAX_SECONDS - 60) * 1000L
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(colors.error))
        Text(
            stringResource(R.string.meeting_recording), fontSize = 16.sp,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            clock(rec.elapsedMs), fontSize = 16.sp, fontWeight = FontWeight.Medium,
            color = if (nearLimit) colors.error else colors.onSurface,
            modifier = Modifier.semantics { contentDescription = "${clock(rec.elapsedMs)} / $max" },
        )
    }
}
