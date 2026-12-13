package io.github.namanwtf.engram.ui.shell

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.link.AiClient
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.UiEvent
import io.github.namanwtf.engram.ui.theme.Spacing
import kotlinx.coroutines.launch

/** Reacts to the one-off events: a short message, a jump to a memory, handing a calendar entry to the calendar app. */
@Composable
fun EventEffects(models: SessionModels, nav: NavState, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val host = io.github.namanwtf.engram.ui.LocalEngramHost.current
    LaunchedEffect(models) {
        models.controller.events.collect { e ->
            when (e) {
                is UiEvent.Message -> scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    snackbar.showSnackbar(resources.getString(e.res, e.arg ?: ""))
                }
                is UiEvent.Undoable -> scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val r = snackbar.showSnackbar(resources.getString(e.res), actionLabel = resources.getString(R.string.action_undo), duration = SnackbarDuration.Long)
                    if (r == SnackbarResult.ActionPerformed) e.undo()
                }
                is UiEvent.OpenItem -> nav.select(Detail.Item(e.itemId))
                is UiEvent.CalendarInsert -> insertIntoCalendar(context, e, models)
                is UiEvent.OpenUrl -> openUrl(context, e.url, models)
                is UiEvent.Share -> share(context, e.text) { models.controller.message(it) }
                is UiEvent.SendToApp -> sendToApp(context, e, onSent = { models.controller.prefs.openInAtomNoteSeen = true }) { models.controller.message(it) }
                is UiEvent.OpenInApp -> openInApp(context, e) { models.controller.message(it) }
                is UiEvent.OpenApp -> openApp(context, e.packageName) { models.controller.message(it) }
                UiEvent.AskNotifications -> host.askNotifications()
                UiEvent.OpenAppSettings -> host.openAppSettings()
            }
        }
    }
}

/** Opens the calendar app's "new event" screen. Engram has no calendar permission here: the person saves it there, or does not. */
private fun insertIntoCalendar(context: Context, e: UiEvent.CalendarInsert, models: SessionModels) {
    val intent = Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI).putExtra(CalendarContract.Events.TITLE, e.title)
    e.startMs?.let {
        intent.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it)
        intent.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it + 60 * 60 * 1000L)
    }
    try { context.startActivity(intent) } catch (_: ActivityNotFoundException) { models.controller.message(R.string.msg_no_calendar) }
}

/**
 * A web address written in a memory, opened by the app the person uses for links (Engram has no network). Only http and https: a
 * captured text must not be able to open another app's private scheme.
 */
private fun openUrl(context: Context, url: String, models: SessionModels) {
    val uri = runCatching { android.net.Uri.parse(url) }.getOrNull()
    val scheme = uri?.scheme?.lowercase()
    if (uri == null || (scheme != "http" && scheme != "https")) { models.controller.message(R.string.msg_no_link_app); return }
    val view = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    try { context.startActivity(view) } catch (_: ActivityNotFoundException) { models.controller.message(R.string.msg_no_link_app) }
}

/** A message Engram prepared. It is edited here and sent from whichever app the person picks; Engram sends nothing itself. */
@Composable
fun DraftDialog(initial: String, onShown: (Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.draft_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.draft_hint), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, minLines = 3, modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp))
            }
        },
        confirmButton = {
            TextButton(onClick = { share(context, text, onShown) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_share)) }
        },
        dismissButton = {
            Column {
                TextButton(onClick = { copy(context, text); onShown(R.string.msg_copied) }, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_copy)) }
                TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_close)) }
            }
        },
    )
}

internal fun copy(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java)
    val clip = ClipData.newPlainText("", text)
    // keep the keyboard and the clipboard preview from showing what was copied
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    }
    cm.setPrimaryClip(clip)
}

/** "Open in Atom": an explicit share to that one package (no chooser, so no other app can receive it). */
private fun sendToApp(context: Context, e: UiEvent.SendToApp, onSent: () -> Unit, onShown: (Int) -> Unit) {
    try { context.startActivity(AiClient.shareIntent(e.packageName, e.text)); onSent() } catch (_: ActivityNotFoundException) { onShown(R.string.ai_open_in_atom_failed) }
}

/** Another app's own screen, by action, in that app's package only (Atom asks the person there whether Engram may use it). */
private fun openInApp(context: Context, e: UiEvent.OpenInApp, onShown: (Int) -> Unit) {
    try { context.startActivity(Intent(e.action).setPackage(e.packageName)) } catch (_: ActivityNotFoundException) { onShown(R.string.ai_open_atom_failed) } catch (_: SecurityException) { onShown(R.string.ai_open_atom_failed) }
}

/**
 * An owed reply's app, opened on its own launch screen (D180): the package manager resolves the launch activity first (an explicit intent
 * to that one component; an app without one, or not visible to Engram, is not opened). Nothing is handed to it: the person replies there.
 */
private fun openApp(context: Context, packageName: String, onShown: (Int) -> Unit) {
    val launch = runCatching { context.packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()
    if (launch?.component == null) { onShown(R.string.msg_no_app); return }
    try { context.startActivity(launch) } catch (_: ActivityNotFoundException) { onShown(R.string.msg_no_app) } catch (_: SecurityException) { onShown(R.string.msg_no_app) }
}

private fun share(context: Context, text: String, onShown: (Int) -> Unit) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    try { context.startActivity(Intent.createChooser(send, null)) } catch (_: ActivityNotFoundException) { onShown(R.string.msg_no_share_app) }
}
