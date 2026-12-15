package io.github.namanwtf.engram.ui.onboarding

import android.app.KeyguardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.common.CalmPage
import io.github.namanwtf.engram.ui.common.CalmText
import io.github.namanwtf.engram.ui.common.CalmTitle
import io.github.namanwtf.engram.ui.common.MainButton
import io.github.namanwtf.engram.ui.common.QuietTextButton
import io.github.namanwtf.engram.ui.state.OnboardingModel
import io.github.namanwtf.engram.ui.theme.Spacing
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** The whole first run (D100): a title, one line and "Start". */
@Composable
fun FirstRunScreen(model: OnboardingModel) {
    val busy by model.busy.collectAsStateWithLifecycle()
    val failed by model.createFailed.collectAsStateWithLifecycle()
    val restoring by model.restoring.collectAsStateWithLifecycle()
    if (restoring) { RestoreScreen(model); return }
    val context = LocalContext.current
    // looked at again when the screen comes back, so a screen lock set in Android's settings removes the line
    var noLock by remember { mutableStateOf(!hasScreenLock(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { noLock = !hasScreenLock(context) }
    FirstRunContent(busy = busy, failed = failed, noScreenLock = noLock, onStart = model::start, onRestore = model::openRestore)
}

private fun hasScreenLock(context: Context): Boolean =
    runCatching { (context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure }.getOrDefault(true)

/**
 * The whole first run in the miuix look (D100, D204): the name, one line, and at the foot one accent "Start" with "Restore from a
 * backup" as plain text under it.
 */
@Composable
fun FirstRunContent(busy: Boolean, failed: Boolean, noScreenLock: Boolean, onStart: () -> Unit, onRestore: () -> Unit) {
    CalmPage(
        badge = Icons.Outlined.AutoAwesome,
        top = {
            CalmTitle(stringResource(R.string.app_name))
            CalmText(stringResource(R.string.first_run_lead))
            // D20: honest about a phone without a screen lock, and Start still works
            if (noScreenLock) CalmText(stringResource(R.string.first_run_no_lock))
        },
        bottom = {
            if (failed) CalmText(stringResource(R.string.first_run_failed), color = MiuixTheme.colorScheme.error, live = true)
            MainButton(stringResource(R.string.first_run_start), onStart, busy = busy)
            // a new phone: the memory comes back from an export file (its backup words are typed there, D106)
            QuietTextButton(stringResource(R.string.first_run_restore), onRestore, enabled = !busy)
        },
    )
}

/** The restore screen of the first run, laid out like it: one readable column. */
@Composable
private fun RestoreScreen(model: OnboardingModel) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 520.dp), verticalArrangement = Arrangement.spacedBy(Spacing.m)) { RestoreStep(model) }
    }
}
