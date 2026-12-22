package io.github.namanwtf.engram.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text as M3Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.LocalEngramHost
import io.github.namanwtf.engram.ui.common.ArrowRow
import io.github.namanwtf.engram.ui.common.CalmDialog
import io.github.namanwtf.engram.ui.common.DialogText
import io.github.namanwtf.engram.ui.common.LazyTitlePage
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.NoteRow
import io.github.namanwtf.engram.ui.common.SecureDialog
import io.github.namanwtf.engram.ui.common.SensitiveClip
import io.github.namanwtf.engram.ui.common.SettingsGroup
import io.github.namanwtf.engram.ui.common.TextRow
import io.github.namanwtf.engram.ui.common.dialogButtons
import io.github.namanwtf.engram.ui.common.largeFont
import io.github.namanwtf.engram.ui.lock.AuthAvailability
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.checkOwner
import io.github.namanwtf.engram.ui.lock.phoneHasNoScreenLock
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.ui.privacy.ExportSection
import io.github.namanwtf.engram.ui.privacy.onExportAuth
import io.github.namanwtf.engram.ui.state.BackupView
import io.github.namanwtf.engram.ui.state.ExportStage
import io.github.namanwtf.engram.ui.state.SessionModels
import io.github.namanwtf.engram.ui.theme.Spacing
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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

/** Whether the window must be secure for the backup words: shown, or on their way (the check passed, they are being read). */
fun secureForWords(view: BackupView): Boolean = view is BackupView.Shown || view == BackupView.Loading

/**
 * The Backup page (D226): the backup words in their own card (what they are, the warning, and Show; once shown, the words, Copy and
 * "I saved them"), then [more] (automatic backup, export and restore).
 */
@Composable
fun BackupContent(
    view: BackupView,
    noScreenLock: Boolean,
    onBack: (() -> Unit)?,
    actions: BackupActions,
    more: @Composable () -> Unit = {},
) {
    var copied by remember { mutableStateOf(false) }
    // the window is secure from the moment the words are being fetched (no first frame of them before the flag), while they are
    // shown, and until the page is gone, whatever the screenshot setting (D435); the host also blanks the recents thumbnail
    val host = LocalEngramHost.current
    val secure = secureForWords(view)
    DisposableEffect(secure) {
        host.wordsOnScreen(secure)
        onDispose { host.wordsOnScreen(false) }
    }
    val colors = MiuixTheme.colorScheme
    LazyTitlePage(title = stringResource(R.string.settings_backup), onBack = onBack) {
        item(key = "words") {
            SettingsGroup(title = stringResource(R.string.backup_words_section), first = true) {
                TextRow(stringResource(R.string.backup_what))
                Callout(stringResource(R.string.backup_warning))
                when (view) {
                    BackupView.Hidden -> {
                        if (noScreenLock) NoteRow(stringResource(R.string.backup_no_lock))
                        InCard { MainButton(stringResource(R.string.backup_show), onClick = actions::show) }
                    }
                    BackupView.Loading -> InCard { MainButton(stringResource(R.string.backup_show), onClick = {}, busy = true) }
                    BackupView.None, BackupView.ConfirmNew, is BackupView.Typing -> {
                        TextRow(stringResource(R.string.backup_none))
                        InCard {
                            MainButton(stringResource(R.string.backup_type), onClick = actions::type)
                            MainButton(stringResource(R.string.backup_make), onClick = actions::makeNew, primary = false)
                        }
                        if (view == BackupView.ConfirmNew) ConfirmNewDialog(actions)
                        if (view is BackupView.Typing) TypeWordsDialog(view, actions)
                    }
                    BackupView.Failed -> {
                        TextRow(stringResource(R.string.backup_failed), color = colors.error, live = true)
                        ArrowRow(title = stringResource(R.string.action_try_again), onClick = actions::show)
                    }
                    is BackupView.Shown -> {
                        val spoken = view.words.mapIndexed { i, w -> "${i + 1} $w" }.joinToString(", ")
                        FlowRow(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(colors.secondaryVariant)
                                .padding(12.dp).semantics(mergeDescendants = true) { contentDescription = spoken },
                            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            view.words.forEachIndexed { i, w ->
                                Row(Modifier.width(104.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text("${i + 1}", fontSize = 14.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.width(24.dp))
                                    Text(w, fontSize = 17.sp, fontFamily = FontFamily.Monospace, color = colors.onSurface)
                                }
                            }
                        }
                        val copy = @Composable { m: Modifier ->
                            MainButton(stringResource(R.string.action_copy), onClick = { actions.copy(view.words); copied = true }, primary = false, modifier = m)
                        }
                        val saved = @Composable { m: Modifier -> MainButton(stringResource(R.string.backup_saved), onClick = actions::saved, modifier = m) }
                        if (largeFont()) InCard { copy(Modifier); saved(Modifier) }
                        else Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            copy(Modifier.weight(1f)); saved(Modifier.weight(1f))
                        }
                        if (copied) NoteRow(stringResource(R.string.backup_copied))
                        NoteRow(stringResource(R.string.backup_no_screenshot))
                        ArrowRow(title = stringResource(R.string.backup_hide), onClick = actions::hide)
                    }
                }
            }
        }
        item(key = "more") { more() }
    }
}

/** The buttons of the card, 16 dp in, one under the other. */
@Composable
private fun InCard(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
}

/** "Make new words": the old words stop working, so this is said before anything is made. */
@Composable
private fun ConfirmNewDialog(actions: BackupActions) {
    CalmDialog(title = stringResource(R.string.backup_new_title), onDismiss = actions::cancelNew, buttons = dialogButtons(confirmLabel = stringResource(R.string.backup_make), onConfirm = actions::confirmNew, onCancel = actions::cancelNew)) {
        DialogText(stringResource(R.string.backup_new_body))
        // automatic backup (D139): new words change the master key, so they cut off the old words for everything made from now on
        DialogText(stringResource(R.string.autobackup_new_words_note))
    }
}

/** Typing the words of a memory made by 0.1.0, to keep them. Blank in screenshots whatever the setting (D106). */
@Composable
private fun TypeWordsDialog(view: BackupView.Typing, actions: BackupActions) {
    // kept only in this composition: never in saved state
    var phrase by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!view.checking) actions.cancelTyping() },
        properties = SecureDialog,
        title = { M3Text(stringResource(R.string.backup_type_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                M3Text(stringResource(R.string.backup_type_body))
                OutlinedTextField(
                    value = phrase,
                    onValueChange = { phrase = it },
                    label = { M3Text(stringResource(R.string.recovery_field)) },
                    isError = view.wrong,
                    supportingText = { if (view.wrong) M3Text(stringResource(R.string.backup_type_wrong)) },
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.keep(phrase) }, enabled = phrase.isNotBlank() && !view.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) {
                M3Text(stringResource(R.string.backup_keep))
            }
        },
        dismissButton = {
            TextButton(onClick = actions::cancelTyping, enabled = !view.checking, modifier = Modifier.heightIn(min = Spacing.minTouch)) { M3Text(stringResource(R.string.action_cancel)) }
        },
    )
}
