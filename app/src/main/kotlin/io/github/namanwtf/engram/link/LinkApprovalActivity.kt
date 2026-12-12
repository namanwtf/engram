package io.github.namanwtf.engram.link

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.Fingerprint
import io.github.namanwtf.engram.core.link.LinkConsents
import io.github.namanwtf.engram.core.link.LinkDisplay
import io.github.namanwtf.engram.core.link.PinnedStanding
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The screen an app is sent to when it needs the user's approval for one data class (spec/cosmos-link-v1.md, section 4).
 *
 * Who is asking is not taken from the intent: it is [getCallingPackage], which the system fills in only for `startActivityForResult`
 * and which another app cannot forge. Without it there is nothing to approve. The screen shows the package and its certificate, since
 * a label is whatever the app calls itself (it is shown cut to one line, without control or direction-changing characters), and the
 * whole certificate digest, not part of it. It draws nothing from the memory, is secure against screenshots, ignores touches while
 * another window is on top of it (tapjacking), and does not remember its answer in saved state.
 *
 * An app that has the package name of a pinned Cosmos app but not its key is an impersonator: it is told no, and the user is not asked.
 * An app the user already refused for this class is not shown the screen again: it finishes with RESULT_CANCELED and no UI (the user
 * turns the app back on under Privacy). Because that refusal is in the encrypted database, a locked Engram first asks for the phone's
 * lock, as before; a granted approval is stored there too, so the memory has to be open to store it.
 */
class LinkApprovalActivity : FragmentActivity() {
    private var caller: String? = null

    /** The package this screen would approve, or null when the system named no caller. For tests. */
    @androidx.annotation.VisibleForTesting internal val identifiedCaller: String? get() = caller
    private var certs: Set<String> = emptySet()
    private var dataClass: String? = null
    private var impersonates: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(null) // nothing from an earlier instance
        if (Build.VERSION.SDK_INT >= 31) runCatching { window.setHideOverlayWindows(true) }
        window.decorView.filterTouchesWhenObscured = true

        val pkg = callingPackage
        val wanted = intent.getStringExtra(EXTRA_DATA_CLASS)
        if (pkg != null) {
            certs = CallerIdentity.certs(packageManager, pkg).orEmpty()
            caller = pkg.takeIf { certs.isNotEmpty() }
            if (caller != null) (TrustConfig.policy(this).standing(pkg, certs) as? PinnedStanding.Impersonator)?.let { impersonates = it.app.name }
        }
        dataClass = wanted?.takeIf { it in DataClass.all }
        setResult(Activity.RESULT_CANCELED)

        setContent {
            EngramTheme {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                    val pkgName = caller; val cls = dataClass
                    when {
                        pkgName == null || cls == null -> Unknown(::finish)
                        impersonates != null -> NotTheRealApp(pkgName, ::finish)
                        else -> Approval(pkgName, certs, cls)
                    }
                }
            }
        }
    }

    @Composable
    private fun Unknown(close: () -> Unit) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.link_unknown_caller), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_close)) }
        }
    }

    /** The package has the name of one of the suite's apps but not its signing key: it is refused, and there is nothing to allow. */
    @Composable
    private fun NotTheRealApp(pkg: String, close: () -> Unit) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.link_not_real_title), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.error)
            Text(stringResource(R.string.link_not_real_body, pkg), style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_close)) }
        }
    }

    @Composable
    private fun Approval(pkg: String, certs: Set<String>, dataClass: String) {
        val app = engram
        val state by app.vault.state.collectAsStateWithLifecycle()
        var failed by remember { mutableStateOf(false) }
        // once the memory is open: has the user already refused this app for this class? Then the app is not shown to them again.
        var checked by remember { mutableStateOf(false) }
        LaunchedEffect(state) {
            if (state != VaultState.UNLOCKED) { checked = false; return@LaunchedEffect }
            val refused = withContext(Dispatchers.IO) {
                app.vault.session?.store?.let { s -> synchronized(s.lock) { dataClass in LinkConsents(s.db, s.now).denied(pkg) } }
            }
            if (refused == true) finish() // RESULT_CANCELED was set at the start; no screen, no message
            else checked = refused != null
        }
        val auth = rememberDeviceAuth(this) { outcome ->
            when (outcome) {
                AuthOutcome.Success -> failed = !runCatching { app.vault.unlock() }.isSuccess
                is AuthOutcome.Failed -> failed = true
                AuthOutcome.Cancelled -> Unit
            }
        }
        val title = stringResource(R.string.link_unlock_prompt_title)
        val subtitle = stringResource(R.string.link_unlock_prompt_subtitle)
        val label = remember(pkg) {
            LinkDisplay.safeLabel(runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull(), fallback = pkg)
        }
        // every signer, the whole digest of each in two lines (an app has one signer unless it was signed by several keys)
        val certLines = remember(certs) { certs.sorted().take(MAX_CERTS_SHOWN).map { Fingerprint.twoLines(it) } }

        if (state == VaultState.UNLOCKED && !checked) return // being checked: nothing to show yet
        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.link_title), style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.link_package, pkg), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.link_cert), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (lines in certLines) {
                Column {
                    for (line in lines) Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), maxLines = 1)
                }
            }
            Text(stringResource(R.string.link_cert_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.link_wants), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(classLabel(dataClass)), style = MaterialTheme.typography.bodyLarge)
            if (dataClass == DataClass.READ_SENSITIVE) {
                Text(stringResource(R.string.link_class_sensitive_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            }
            Text(stringResource(R.string.link_change_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            if (state == VaultState.UNLOCKED) {
                Button(onClick = { answer(pkg, certs, dataClass, allow = true) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_allow)) }
                OutlinedButton(onClick = { finish() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_not_now)) }
                TextButton(onClick = { answer(pkg, certs, dataClass, allow = false) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_never)) }
            } else {
                Text(stringResource(R.string.link_unlock_first), style = MaterialTheme.typography.bodyMedium)
                Button(onClick = { auth.authenticate(title, subtitle) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_unlock)) }
                OutlinedButton(onClick = { finish() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.link_not_now)) }
                if (failed) Text(stringResource(R.string.link_unlock_failed), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    private fun answer(pkg: String, certs: Set<String>, dataClass: String, allow: Boolean) {
        val store = engram.vault.session?.store ?: return // locked meanwhile: stay on the screen
        val cert = certs.sorted().first()
        synchronized(store.lock) {
            val c = LinkConsents(store.db, store.now)
            if (allow) c.grant(pkg, cert, dataClass) else c.deny(pkg, cert, dataClass)
            store.audit.log("user", if (allow) "link_allowed" else "link_denied", dataClass, pkg, 1)
        }
        setResult(if (allow) Activity.RESULT_OK else Activity.RESULT_CANCELED, Intent().putExtra(EXTRA_DATA_CLASS, dataClass).putExtra(EXTRA_GRANTED, allow))
        finish()
    }

    private fun classLabel(c: String) = when (c) {
        DataClass.READ_GENERAL -> R.string.link_class_general
        DataClass.READ_PERSONAL -> R.string.link_class_personal
        DataClass.READ_SENSITIVE -> R.string.link_class_sensitive
        DataClass.WRITE -> R.string.link_class_write
        else -> R.string.link_class_cards
    }

    companion object {
        private const val MAX_CERTS_SHOWN = 4
        const val EXTRA_DATA_CLASS = "dataClass"
        const val EXTRA_GRANTED = "granted"
    }
}
