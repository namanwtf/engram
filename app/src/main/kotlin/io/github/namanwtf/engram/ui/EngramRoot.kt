package io.github.namanwtf.engram.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.namanwtf.engram.ui.common.SourcePromptDialogs
import io.github.namanwtf.engram.ui.lock.LockScreen
import io.github.namanwtf.engram.ui.lock.RecoveryScreen
import io.github.namanwtf.engram.ui.onboarding.FirstRunScreen
import io.github.namanwtf.engram.ui.shell.MainShell
import io.github.namanwtf.engram.ui.state.MainViewModel
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.vault.VaultState

private enum class Screen { ONBOARDING, LOCKED, RECOVERY, APP, BLANK }

/**
 * The top of the UI. What is on screen follows the vault: nothing exists yet (first run), locked (only the lock screen is drawn, never
 * a trace of the memory), or open. The data models are created at unlock and dropped at lock by [MainViewModel].
 */
@Composable
fun EngramRoot(activity: FragmentActivity, host: EngramHost) {
    val vm: MainViewModel = viewModel()
    val vault by vm.controller.vaultState.collectAsStateWithLifecycle()
    val onboardingDone by vm.onboarding.done.collectAsStateWithLifecycle()
    val showRecovery by vm.lock.showRecovery.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()

    val screen = when (vault) {
        VaultState.UNINITIALIZED -> Screen.ONBOARDING
        VaultState.LOCKED -> if (showRecovery) Screen.RECOVERY else Screen.LOCKED
        VaultState.UNLOCKED -> when {
            !onboardingDone -> Screen.ONBOARDING
            session != null -> Screen.APP
            else -> Screen.BLANK
        }
    }

    BackHandler(enabled = screen == Screen.RECOVERY) { vm.lock.closeRecovery() }

    EngramTheme {
        CompositionLocalProvider(LocalEngramHost provides host) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Crossfade(screen, label = "root") { s ->
                    when (s) {
                        Screen.ONBOARDING -> FirstRunScreen(vm.onboarding)
                        Screen.LOCKED -> LockScreen(activity, vm.controller, vm.lock)
                        Screen.RECOVERY -> RecoveryScreen(vm.lock)
                        Screen.APP -> session?.let { MainShell(it) } ?: Box(Modifier.fillMaxSize())
                        Screen.BLANK -> Box(Modifier.fillMaxSize())
                    }
                }
                SourcePromptDialogs(vm.sources)
            }
        }
    }
}
