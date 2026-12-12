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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.LinkConsents
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.lock.rememberDeviceAuth
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.vault.VaultState

/**
 * The screen an app is sent to when it needs the user's approval for one data class (spec/cosmos-link-v1.md, section 4).
 *
 * Who is asking is not taken from the intent: it is [getCallingPackage], which the system fills in only for `startActivityForResult`
 * and which another app cannot forge. Without it there is nothing to approve. The screen shows the package and its certificate, since
 * a label is whatever the app calls itself. It draws nothing from the memory, is secure against screenshots, ignores touches while
 * another window is on top of it (tapjacking), and does not remember its answer in saved state. If Engram is locked it asks for the
 * phone's lock first; a granted approval is stored in the encrypted database, so the memory has to be open to store it.
 */
class LinkApprovalActivity : FragmentActivity() {
    private var caller: String? = null
    private var certs: Set<String> = emptySet()
    private var dataClass: String? = null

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
        }
        dataClass = wanted?.takeIf { it in DataClass.all }
        setResult(Activity.RESULT_CANCELED)

        setContent {
            EngramTheme {
                Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface) {
                    val pkgName = caller; val cls = dataClass
                    if (pkgName == null || cls == null) Unknown(::finish)
                    else Approval(pkgName, certs, cls)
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

    @Composable
    private fun Approval(pkg: String, certs: Set<String>, dataClass: String) {
        val app = engram
        val state by app.vault.state.collectAsStateWithLifecycle()
        var failed by remember { mutableStateOf(false) }
        val auth = rememberDeviceAuth(this) { outcome ->
            when (outcome) {
                AuthOutcome.Success -> failed = !runCatching { app.vault.unlock() }.isSuccess
                is AuthOutcome.Failed -> failed = true
                AuthOutcome.Cancelled -> Unit
            }
        }
        val title = stringResource(R.string.link_unlock_prompt_title)
        val subtitle = stringResource(R.string.link_unlock_prompt_subtitle)
        val label = remember(pkg) { runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg) }
        val cert = remember(certs) { certs.sorted().firstOrNull()?.chunked(4)?.take(8)?.joinToString(" ").orEmpty() }

        Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.link_title), style = MaterialTheme.typography.headlineSmall)
            Text(label, style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.link_package, pkg), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.link_cert, cert), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
        const val EXTRA_DATA_CLASS = "dataClass"
        const val EXTRA_GRANTED = "granted"
    }
}
