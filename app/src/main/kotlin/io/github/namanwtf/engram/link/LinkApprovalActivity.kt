package io.github.namanwtf.engram.link

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.link.DataClass
import io.github.namanwtf.engram.core.link.Fingerprint
import io.github.namanwtf.engram.core.link.LinkConsents
import io.github.namanwtf.engram.core.link.LinkDisplay
import io.github.namanwtf.engram.core.link.PinnedStanding
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.ui.common.secureWhileHiding
import io.github.namanwtf.engram.ui.lock.allowCovered
import io.github.namanwtf.engram.ui.lock.openedThroughACheck
import io.github.namanwtf.engram.ui.lock.rememberGatedAuth
import io.github.namanwtf.engram.ui.lock.AuthOutcome
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * The screen an app is sent to when it needs the user's approval for one data class (spec/cosmos-link-v1.md, section 4).
 *
 * Who is asking is not taken from the intent: it is [getCallingPackage], which the system fills in only for `startActivityForResult`
 * and which another app cannot forge. Without it there is nothing to approve. The screen shows the package and its certificate, since
 * a label is whatever the app calls itself (it is shown cut to one line, without control or direction-changing characters), and the
 * whole certificate digest, not part of it. It draws nothing from the memory and shows no backup words, so it follows "Hide Engram in
 * screenshots and recent apps" like every other screen (D435; secure against screenshots only while that is on). It ignores touches
 * while another window is on top of it (tapjacking) and hides overlay windows, whatever the setting, and does not remember its answer
 * in saved state.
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
        secureWhileHiding(engram.hideInScreenshots) // before anything is drawn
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
                Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).windowInsetsPadding(WindowInsets.safeDrawing)) {
                    val pkgName = caller; val cls = dataClass
                    when {
                        pkgName == null || cls == null -> LinkUnknownPage(::finish)
                        impersonates != null -> LinkNotRealPage(pkgName, ::finish)
                        else -> Approval(pkgName, certs, cls)
                    }
                }
            }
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
        // the person was checked on this screen (to unlock it): Allow does not ask again
        var checkedHere by remember { mutableStateOf(false) }
        // Allow gives lasting access: with "Ask to unlock Engram" off and no check here, confirm it's you first (D436). One prompt for
        // both uses (Android answers only the last one made)
        val gated = rememberGatedAuth(this, stringResource(R.string.grant_prompt_title), covered = { allowCovered(openedThroughACheck(app.checkedSession), checkedHere) }) { outcome ->
            when (outcome) {
                AuthOutcome.Success -> {
                    failed = !runCatching { app.vault.unlock() }.isSuccess
                    if (!failed) { checkedHere = true; app.checkedSession.openedViaCheck() }
                }
                is AuthOutcome.Failed -> failed = true
                AuthOutcome.Cancelled -> Unit
            }
        }
        val gate = gated.gate
        val title = stringResource(R.string.link_unlock_prompt_title)
        val subtitle = stringResource(R.string.link_unlock_prompt_subtitle)
        val label = remember(pkg) {
            LinkDisplay.safeLabel(runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull(), fallback = pkg)
        }
        // every signer, the whole digest of each in two lines (an app has one signer unless it was signed by several keys)
        val certLines = remember(certs) { certs.sorted().take(MAX_CERTS_SHOWN).map { Fingerprint.twoLines(it) } }

        if (state == VaultState.UNLOCKED && !checked) return // being checked: nothing to show yet
        LinkApprovalPage(
            label = label, pkg = pkg, certLines = certLines, what = stringResource(classLabel(dataClass)),
            sensitive = dataClass == DataClass.READ_SENSITIVE, unlocked = state == VaultState.UNLOCKED, failed = failed,
            onAllow = { gate.run { answer(pkg, certs, dataClass, allow = true) } },
            onNotNow = { finish() },
            onNever = { answer(pkg, certs, dataClass, allow = false) },
            onUnlock = { gated.auth?.authenticate(title, subtitle) },
        )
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
