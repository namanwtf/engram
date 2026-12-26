package io.github.namanwtf.engram.ui.state

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Lives across rotation and fold/unfold. The screens' data models exist only while Engram is unlocked: on lock they are cancelled
 * and dropped, so no memory content stays in this process's heap behind the lock screen.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {
    val controller = AppController(application.engram, viewModelScope)
    val onboarding = OnboardingModel(AppOnboarding(controller), viewModelScope)
    val lock = LockModel(controller)
    val sources: SourceSwitches get() = controller.sources

    /**
     * Which recorder is waiting for the microphone grant (D451): true for the meeting recorder, false for the voice-note mic. Kept on
     * the view model, not the Activity, so the answer still reaches the right recorder when the Activity is recreated while Android's
     * permission dialog is up.
     */
    @Volatile var micForMeeting: Boolean = false

    private val _session = MutableStateFlow<SessionModels?>(null)
    /** The models of the open memory, or null while locked. */
    val session: StateFlow<SessionModels?> = _session

    private var sessionJob: Job? = null

    init {
        viewModelScope.launch {
            controller.vaultState.collect { state ->
                if (state == VaultState.UNLOCKED) {
                    if (_session.value == null) {
                        val job = SupervisorJob(viewModelScope.coroutineContext[Job])
                        sessionJob = job
                        _session.value = SessionModels(controller, CoroutineScope(viewModelScope.coroutineContext + job))
                        controller.sources.onUnlocked() // reads the calendar on opening, when that source is on
                    }
                } else {
                    sessionJob?.cancel()
                    sessionJob = null
                    _session.value = null
                    lock.reset()
                    if (state == VaultState.UNINITIALIZED) onboarding.resetForNewVault()
                }
            }
        }
    }
}
