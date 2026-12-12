package io.github.namanwtf.engram.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.lock.AuthAvailability
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.privacy.ExportSection
import io.github.namanwtf.engram.ui.privacy.onExportAuth
import io.github.namanwtf.engram.ui.state.ExportStage
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.BackupView
import io.github.namanwtf.engram.ui.theme.Spacing

/**
 * Settings > Backup: the backup words (D100), then export and restore (D106). The words show only after a fresh screen-lock check (on a
 * phone with no screen lock at all, after a tap and an honest line, D20). While they are shown, screenshots are allowed (the recents
 * picture stays blank); leaving the screen hides them. One screen-lock prompt serves the page (Android keeps one callback per screen):
 * the answer goes to whichever question is open, restore first, then export, then the words.
 */
@Composable
fun BackupScreen(models: SessionModels, onBack: (() -> Unit)?) {
    val model = models.backup
    val export = models.export
    val privacy = models.privacy
    val view by model.view.collectAsStateWithLifecycle()
    val privacyState by privacy.state.collectAsStateWithLifecycle()
    val host = LocalEngramHost.current
    val context = LocalContext.current
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.backup_prompt_title)
    val subtitle = stringResource(R.string.prompt_subtitle)
    var noLock by remember { mutableStateOf(false) }
    val auth = activity?.let {
        rememberDeviceAuth(it) { o ->
            context.engram.systemScreenClosed()
            when {
                privacy.restoreAuth.value -> privacy.onRestoreAuth(o == AuthOutcome.Success, (o as? AuthOutcome.Failed)?.problem)
                export.stage.value == ExportStage.Authenticating -> onExportAuth(export, o)
                else -> model.onAuth(o == AuthOutcome.Success, o is AuthOutcome.Failed)
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { noLock = auth?.availability() == AuthAvailability.NO_SCREEN_LOCK }
    // leaving the screen (or the app) hides the words; screenshots are allowed only while they are on it
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { model.hide() }
    val shown = view is BackupView.Shown
    DisposableEffect(shown) {
        host.allowScreenshots(shown)
        onDispose { host.allowScreenshots(false) }
    }
    DisposableEffect(Unit) { onDispose { model.hide() } }

    fun check(newWords: Boolean) {
        model.ask(newWords)
        val a = auth
        // D20: with no screen lock at all there is nobody to ask; looked at again at the tap
        if (a == null || a.availability() == AuthAvailability.NO_SCREEN_LOCK) model.onAuth(ok = true, failed = false)
        else a.authenticate(title, subtitle) { context.engram.allowSystemScreen() }
    }

    BackupContent(
        view = view,
        noScreenLock = noLock,
        onBack = onBack,
        onShow = { check(false) },
        onMakeNew = { check(true) },
        onCopy = { words -> copySensitive(context, words.joinToString(" ")) },
        onSaved = { model.saved(); model.hide() },
        onHide = model::hide,
    ) {
        ExportSection(export, privacyState, privacy, auth)
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BackupContent(
    view: BackupView,
    noScreenLock: Boolean,
    onBack: (() -> Unit)?,
    onShow: () -> Unit,
    onMakeNew: () -> Unit,
    onCopy: (List<String>) -> Unit,
    onSaved: () -> Unit,
    onHide: () -> Unit,
    more: @Composable () -> Unit = {},
) {
    var copied by remember { mutableStateOf(false) }
    ScreenFrame(title = stringResource(R.string.settings_backup), onBack = onBack) {
        ReadableBox {
          Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.xl)) {
            SectionHeader(stringResource(R.string.backup_words_section))
            Column(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(R.string.backup_what), style = MaterialTheme.typography.bodyLarge)
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.tertiaryContainer) {
                    Text(
                        stringResource(R.string.backup_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(Spacing.m),
                    )
                }
                when (view) {
                    BackupView.Hidden -> {
                        if (noScreenLock) Text(stringResource(R.string.backup_no_lock), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Button(onClick = onShow, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Icon(Icons.Outlined.Visibility, contentDescription = null)
                            Text(stringResource(R.string.backup_show), Modifier.padding(start = Spacing.s))
                        }
                    }
                    BackupView.Loading -> CircularProgressIndicator()
                    BackupView.None -> {
                        Text(stringResource(R.string.backup_none), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = onMakeNew, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.backup_make)) }
                    }
                    BackupView.Failed -> {
                        Text(stringResource(R.string.backup_failed), color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onShow, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
                    }
                    is BackupView.Shown -> {
                        val spoken = view.words.mapIndexed { i, w -> "${i + 1} $w" }.joinToString(", ")
                        OutlinedCard(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = spoken }) {
                            FlowRow(Modifier.padding(Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                                view.words.forEachIndexed { i, w ->
                                    Row(Modifier.width(104.dp).heightIn(min = 32.dp)) {
                                        Text("${i + 1}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(24.dp))
                                        Text(w, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                            OutlinedButton(onClick = { onCopy(view.words); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                Text(stringResource(R.string.action_copy), Modifier.padding(start = Spacing.s))
                            }
                            Button(onClick = onSaved, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text(stringResource(R.string.backup_saved)) }
                        }
                        if (copied) Text(stringResource(R.string.backup_copied), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.backup_screenshot_ok), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = onHide, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.backup_hide)) }
                    }
                }
            }
            more()
          }
        }
    }
}

private const val CLIP_LABEL = "engram-backup-words"
private const val CLEAR_AFTER_MS = 60_000L

/**
 * Copies the words, marked sensitive (Android 13+ keeps them out of the clipboard preview and the keyboard's suggestions), and clears
 * the clipboard after a minute if it still holds them. Android may not let a background app look at the clipboard; then it is cleared
 * anyway, so the words do not stay there.
 */
fun copySensitive(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    val clip = ClipData.newPlainText(CLIP_LABEL, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
    }
    cm.setPrimaryClip(clip)
    val app = context.applicationContext
    Handler(Looper.getMainLooper()).postDelayed({
        val manager = app.getSystemService(ClipboardManager::class.java) ?: return@postDelayed
        val label = runCatching { manager.primaryClipDescription?.label?.toString() }.getOrNull()
        if (label == null || label == CLIP_LABEL) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) runCatching { manager.clearPrimaryClip() }
            else runCatching { manager.setPrimaryClip(ClipData.newPlainText("", "")) }
        }
    }, CLEAR_AFTER_MS)
}
