package io.github.namanwtf.engram.ui.lock

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import io.github.namanwtf.engram.ui.state.AuthProblem

enum class AuthAvailability {
    /** A screen lock (or fingerprint, face) is set up and can be asked for, by the biometric prompt or the screen-lock confirmation. */
    READY,
    /** The phone has no screen lock at all: there is nobody to ask. This is the only state in which the lock screen offers to go on. */
    NO_SCREEN_LOCK,
}

sealed interface AuthOutcome {
    data object Success : AuthOutcome
    /** The person backed out. Nothing to say. */
    data object Cancelled : AuthOutcome
    /** The check could not be done (locked out, hardware busy). The person is told why; the memory stays closed. */
    data class Failed(val problem: AuthProblem) : AuthOutcome
}

/**
 * "Is this the phone's owner?" On Android 11 and up: the system biometric prompt (strong biometrics or the screen lock). Where that
 * prompt is not available for any reason but the phone does have a screen lock, and below Android 11 (where the two cannot be combined
 * in one prompt), the system's screen-lock confirmation screen is used. There is no path that opens the memory without one of the two
 * unless the phone has no screen lock at all ([AuthAvailability.NO_SCREEN_LOCK]). The answer only gates opening the memory in Engram;
 * the keys stay in the Keystore (see docs/threat-model.md, lock mode STANDARD).
 *
 * The [BiometricPrompt] is created once, with the composition, and reports to [report], which the caller keeps pointing at state that
 * outlives the Activity (a ViewModel). So a result that arrives after a rotation or a fold still reaches the model.
 */
class DeviceAuth internal constructor(
    private val activity: FragmentActivity,
    private val credentialLauncher: ActivityResultLauncher<Intent>,
    private val report: (AuthOutcome) -> Unit,
) {
    private val keyguard get() = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    private val prompt: BiometricPrompt? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = report(AuthOutcome.Success)
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = report(outcomeOfError(errorCode))
                // a wrong finger is not the end: the prompt stays up and lets the person try again
            },
        )
    } else null

    /** True when the system biometric prompt can be used right now; false means the screen-lock confirmation is the way. */
    private fun promptUsable(): Boolean =
        prompt != null && BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

    fun availability(): AuthAvailability =
        if (promptUsable() || keyguard.isDeviceSecure) AuthAvailability.READY else AuthAvailability.NO_SCREEN_LOCK

    /**
     * Asks the person to prove who they are. The answer arrives through the callback given to [rememberDeviceAuth].
     * [beforeSystemScreen] runs only when the answer comes from a separate system screen (the screen-lock confirmation, which stops
     * Engram's activity); the biometric prompt is drawn over Engram without stopping it, so it needs nothing.
     */
    fun authenticate(title: String, subtitle: String, beforeSystemScreen: () -> Unit = {}) {
        if (promptUsable()) {
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build()
            prompt!!.authenticate(info)
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent(title, subtitle)
            if (intent == null) { report(AuthOutcome.Failed(AuthProblem.UNAVAILABLE)); return }
            beforeSystemScreen()
            // a phone without the confirmation screen (a stripped-down build) answers "unavailable", never a crash
            if (runCatching { credentialLauncher.launch(intent) }.isFailure) report(AuthOutcome.Failed(AuthProblem.UNAVAILABLE))
        }
    }

    internal companion object {
        fun outcomeOfError(code: Int): AuthOutcome = when (code) {
            BiometricPrompt.ERROR_USER_CANCELED, BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_CANCELED -> AuthOutcome.Cancelled
            BiometricPrompt.ERROR_LOCKOUT, BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> AuthOutcome.Failed(AuthProblem.LOCKED_OUT)
            BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_HW_NOT_PRESENT, BiometricPrompt.ERROR_NO_BIOMETRICS,
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL, BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED, BiometricPrompt.ERROR_UNABLE_TO_PROCESS,
            -> AuthOutcome.Failed(AuthProblem.UNAVAILABLE)
            else -> AuthOutcome.Failed(AuthProblem.OTHER)
        }
    }
}

/** What a fresh check of the owner does: go on (the phone has no screen lock at all, D20), show the prompt, or fail. */
enum class OwnerCheck { PROCEED, ASK, FAIL }

/**
 * The one rule for a fresh check (the backup words, an export, a restore): only a phone that really has no screen lock goes on without
 * one. With no prompt to show ([hasPrompt] false: the screen has no FragmentActivity) and a screen lock set, the check fails; it never
 * counts as passed.
 */
fun ownerCheck(hasPrompt: Boolean, noScreenLock: Boolean): OwnerCheck = when {
    noScreenLock -> OwnerCheck.PROCEED
    hasPrompt -> OwnerCheck.ASK
    else -> OwnerCheck.FAIL
}

/** Whether the phone has no screen lock at all, asked of Android without a [DeviceAuth]. When Android cannot say, it has one. */
fun phoneHasNoScreenLock(context: Context): Boolean =
    runCatching { !(context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isDeviceSecure }.getOrDefault(false)

/** Runs [ownerCheck] with this screen's [DeviceAuth] (or none): [proceed] or [fail] is called, or the prompt is shown. */
fun DeviceAuth?.checkOwner(context: Context, title: String, subtitle: String, beforeSystemScreen: () -> Unit, proceed: () -> Unit, fail: () -> Unit) {
    val noLock = if (this == null) phoneHasNoScreenLock(context) else availability() == AuthAvailability.NO_SCREEN_LOCK
    when (ownerCheck(this != null, noLock)) {
        OwnerCheck.PROCEED -> proceed()
        OwnerCheck.ASK -> this!!.authenticate(title, subtitle, beforeSystemScreen)
        OwnerCheck.FAIL -> fail()
    }
}

/**
 * One [DeviceAuth] per composition. [onResult] may change on every recomposition; the latest one is always called, and it should lead to
 * state that lives in a ViewModel (the Activity can be recreated while the system prompt or the confirmation screen is open).
 */
@Composable
fun rememberDeviceAuth(activity: FragmentActivity, onResult: (AuthOutcome) -> Unit): DeviceAuth {
    val latest by rememberUpdatedState(onResult)
    // the launcher keeps its registration across recreation, so its result reaches the new composition's callback
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        latest(if (r.resultCode == Activity.RESULT_OK) AuthOutcome.Success else AuthOutcome.Cancelled)
    }
    return remember(activity, launcher) { DeviceAuth(activity, launcher) { latest(it) } }
}
