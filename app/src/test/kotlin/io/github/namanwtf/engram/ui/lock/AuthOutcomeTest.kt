package io.github.namanwtf.engram.ui.lock

import androidx.biometric.BiometricPrompt
import io.github.namanwtf.engram.ui.state.AuthProblem
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthOutcomeTest {
    private fun of(code: Int) = DeviceAuth.outcomeOfError(code)

    @Test fun backingOutIsNotAProblem() {
        assertEquals(AuthOutcome.Cancelled, of(BiometricPrompt.ERROR_USER_CANCELED))
        assertEquals(AuthOutcome.Cancelled, of(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertEquals(AuthOutcome.Cancelled, of(BiometricPrompt.ERROR_CANCELED))
    }

    @Test fun lockoutIsSaidInItsOwnWords() {
        assertEquals(AuthOutcome.Failed(AuthProblem.LOCKED_OUT), of(BiometricPrompt.ERROR_LOCKOUT))
        assertEquals(AuthOutcome.Failed(AuthProblem.LOCKED_OUT), of(BiometricPrompt.ERROR_LOCKOUT_PERMANENT))
    }

    @Test fun unavailableHardwareIsSaid() {
        for (code in listOf(
            BiometricPrompt.ERROR_HW_UNAVAILABLE, BiometricPrompt.ERROR_HW_NOT_PRESENT, BiometricPrompt.ERROR_NO_BIOMETRICS,
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL, BiometricPrompt.ERROR_SECURITY_UPDATE_REQUIRED, BiometricPrompt.ERROR_UNABLE_TO_PROCESS,
        )) assertEquals(AuthOutcome.Failed(AuthProblem.UNAVAILABLE), of(code), "code $code")
    }

    @Test fun anythingElseIsAFailureNeverASuccess() {
        for (code in listOf(BiometricPrompt.ERROR_TIMEOUT, BiometricPrompt.ERROR_VENDOR, 9999, -1)) {
            assertEquals(AuthOutcome.Failed(AuthProblem.OTHER), of(code), "code $code")
        }
    }
}
