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
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

enum class AuthAvailability {
    /** A screen lock (or fingerprint, face) is set up and can be asked for. */
    READY,
    /** The phone has no screen lock: there is nobody to ask. */
    NO_SCREEN_LOCK,
    /** Something else is wrong (no hardware, needs an update): treated like no lock, with its own message. */
    UNAVAILABLE,
}

/**
 * "Is this the phone's owner?" On Android 11 and up: the system biometric prompt (strong biometrics or the screen lock). Below that the
 * two cannot be combined in one prompt, so the screen-lock confirmation screen is used. Either way the answer only gates opening
 * the memory in Engram; the keys stay in the Keystore (see docs/threat-model.md, lock mode STANDARD).
 */
class DeviceAuth internal constructor(
    private val activity: FragmentActivity,
    private val credentialLauncher: ActivityResultLauncher<Intent>,
    private val pending: PendingResult,
) {
    internal class PendingResult { var callback: ((Boolean) -> Unit)? = null }

    private val keyguard get() = activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager

    fun availability(): AuthAvailability {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return when (BiometricManager.from(activity).canAuthenticate(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)) {
                BiometricManager.BIOMETRIC_SUCCESS -> AuthAvailability.READY
                BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> AuthAvailability.NO_SCREEN_LOCK
                else -> if (keyguard.isDeviceSecure) AuthAvailability.UNAVAILABLE else AuthAvailability.NO_SCREEN_LOCK
            }
        }
        return if (keyguard.isDeviceSecure) AuthAvailability.READY else AuthAvailability.NO_SCREEN_LOCK
    }

    /** Asks the person to prove who they are. [onResult] is true when they did. */
    fun authenticate(title: String, subtitle: String, onResult: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val prompt = BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
                    // a wrong finger is not the end: the prompt stays up and lets the person try again
                },
            )
            val info = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build()
            prompt.authenticate(info)
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent(title, subtitle)
            if (intent == null) { onResult(false); return }
            pending.callback = onResult
            credentialLauncher.launch(intent)
        }
    }
}

@Composable
fun rememberDeviceAuth(activity: FragmentActivity): DeviceAuth {
    val pending = remember { DeviceAuth.PendingResult() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val cb = pending.callback
        pending.callback = null
        cb?.invoke(r.resultCode == Activity.RESULT_OK)
    }
    return remember(activity, launcher) { DeviceAuth(activity, launcher, pending) }
}
