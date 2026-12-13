package io.github.namanwtf.engram.ui.settings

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.ReadableBox
import io.github.namanwtf.engram.ui.common.SecureDialog
import io.github.namanwtf.engram.ui.common.SensitiveClip
import io.github.namanwtf.engram.ui.common.SectionHeader
import io.github.namanwtf.engram.ui.common.ScreenFrame
import io.github.namanwtf.engram.ui.lock.AuthAvailability
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.checkOwner
import io.github.namanwtf.engram.ui.lock.phoneHasNoScreenLock
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.privacy.ExportSection
import io.github.namanwtf.engram.ui.privacy.onExportAuth
import io.github.namanwtf.engram.ui.state.ExportStage
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.state.BackupView
import io.github.namanwtf.engram.ui.theme.Spacing
import kotlinx.coroutines.delay

/** What the Backup page can be asked to do; every action does nothing by default (the screenshot tests use that). */
interface BackupActions {
    fun show() {}
    fun makeNew() {}
    fun confirmNew() {}
    fun cancelNew() {}
    fun type() {}
    fun keep(phrase: String) {}
    fun cancelTyping() {}
    fun copy(words: List<String>) {}
    fun saved() {}
    fun hide() {}
}

/**
 * Settings > Backup: the backup words (D100), then export and restore (D106). The words show only after a fresh screen-lock check (on a
 * phone with no screen lock at all, after a tap and an honest line, D20; a screen with no prompt to show fails the check). While they are
 * shown, screenshots are allowed (the recents picture stays blank) and the screenshot watcher skips what is taken; pausing the app or
 * leaving the screen hides them. One screen-lock prompt serves the page (Android keeps one callback per screen): the answer goes to
 * whichever question is open, restore first, then export, then the words.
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
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        noLock = if (auth == null) phoneHasNoScreenLock(context) else auth.availability() == AuthAvailability.NO_SCREEN_LOCK
    }
    // pausing (the recents screen, another app on top) hides the words before Android can take the recents picture
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { model.hide() }
    val shown = view is BackupView.Shown
    DisposableEffect(shown) {
        host.allowScreenshots(shown)
        onDispose { host.allowScreenshots(false) }
    }
    // the record the screenshot watcher reads is renewed while the words stay on screen
    LaunchedEffect(shown) {
        while (shown) { delay(WORDS_RENEW_MS); model.stillShown() }
    }
    DisposableEffect(Unit) { onDispose { model.leave() } }

    fun check(newWords: Boolean) {
        model.ask(newWords)
        auth.checkOwner(context, title, subtitle, beforeSystemScreen = { context.engram.allowSystemScreen() },
            proceed = { model.onAuth(ok = true, failed = false) },
            fail = { model.onAuth(ok = false, failed = true) },
        )
    }

    val actions = remember(model, auth) {
        object : BackupActions {
            override fun show() = check(false)
            override fun makeNew() = model.askMakeNew()
            override fun confirmNew() { model.confirmedNew(); check(true) }
            override fun cancelNew() = model.cancelMakeNew()
            override fun type() = model.startTyping()
            override fun keep(phrase: String) = model.keepTyped(phrase)
            override fun cancelTyping() = model.cancelTyping()
            override fun copy(words: List<String>) = SensitiveClip.copy(context, words.joinToString(" "))
            override fun saved() { model.saved(); model.hide() }
            override fun hide() = model.hide()
        }
    }
    BackupContent(view = view, noScreenLock = noLock, onBack = onBack, actions = actions) {
        AutoBackupSection(models.autoBackup)
        ExportSection(export, privacyState, privacy, auth)
    }
}

private const val WORDS_RENEW_MS = 60_000L

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BackupContent(
    view: BackupView,
    noScreenLock: Boolean,
    onBack: (() -> Unit)?,
    actions: BackupActions,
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
                        Button(onClick = actions::show, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                            Icon(Icons.Outlined.Visibility, contentDescription = null)
                            Text(stringResource(R.string.backup_show), Modifier.padding(start = Spacing.s))
                        }
                    }
                    BackupView.Loading -> CircularProgressIndicator()
                    BackupView.None, BackupView.ConfirmNew, is BackupView.Typing -> {
                        Text(stringResource(R.string.backup_none), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = actions::type, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.backup_type)) }
                        OutlinedButton(onClick = actions::makeNew, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(stringResource(R.string.backup_make)) }
                        if (view == BackupView.ConfirmNew) ConfirmNewDialog(actions)
                        if (view is BackupView.Typing) TypeWordsDialog(view, actions)
                    }
                    BackupView.Failed -> {
                        Text(stringResource(R.string.backup_failed), color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = actions::show, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_try_again)) }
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
                            OutlinedButton(onClick = { actions.copy(view.words); copied = true }, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                                Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                                Text(stringResource(R.string.action_copy), Modifier.padding(start = Spacing.s))
                            }
                            Button(onClick = actions::saved, modifier = Modifier.weight(1f).heightIn(min = 56.dp)) { Text(stringResource(R.string.backup_saved)) }
                        }
                        if (copied) Text(stringResource(R.string.backup_copied), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(stringResource(R.string.backup_screenshot_ok), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = actions::hide, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.backup_hide)) }
                    }
                }
            }
            more()
          }
        }
    }
}

/** "Make new words": the old words stop working, so this is said before anything is made. */
@Composable
private fun ConfirmNewDialog(actions: BackupActions) {
    AlertDialog(
        onDismissRequest = actions::cancelNew,
        title = { Text(stringResource(R.string.backup_new_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.backup_new_body))
                // automatic backup (D139): new words change the master key, so they cut off the old words for everything made from now on
                Text(stringResource(R.string.autobackup_new_words_note))
            }
        },
        confirmButton = {
            TextButton(onClick = actions::confirmNew, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.backup_make)) }
        },
        dismissButton = {
            TextButton(onClick = actions::cancelNew, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Typing the words of a memory made by 0.1.0, to keep them. Blank in screenshots whatever the setting (D106). */
@Composable
private fun TypeWordsDialog(view: BackupView.Typing, actions: BackupActions) {
    // kept only in this composition: never in saved state
    var phrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!view.checking) actions.cancelTyping() },
        properties = SecureDialog,
        title = { Text(stringResource(R.string.backup_type_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(stringResource(R.string.backup_type_body))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { Text(stringResource(R.string.recovery_field)) },
                    isError = view.wrong,
                    supportingText = { if (view.wrong) Text(stringResource(R.string.backup_type_wrong)) },
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.keep(phrase) }, enabled = phrase.isNotBlank() && !view.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                Text(stringResource(R.string.backup_keep))
            }
        },
        dismissButton = {
            TextButton(onClick = actions::cancelTyping, enabled = !view.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
