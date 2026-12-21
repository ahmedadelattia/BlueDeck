package com.bluedeck.automation

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * Makes the person prove they are holding the phone before a risky command runs from somewhere that has no
 * lock screen of its own (a Quick Settings tile, a launcher shortcut). Always asks, whatever the app's own
 * biometric setting says: the device's biometric or screen lock is accepted.
 */
object AuthGate {
    /** Shows the system prompt, then runs [block] only on success. [onDenied] gets a short plain reason. */
    fun unlockAndRun(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onDenied: (String) -> Unit,
        block: () -> Unit
    ) {
        // Biometric plus screen lock together needs API 30; older phones fall back to biometric only.
        val authenticators = if (Build.VERSION.SDK_INT >= 30) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_WEAK
        val can = BiometricManager.from(activity).canAuthenticate(authenticators)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) {
            onDenied("Set up a screen lock or fingerprint on this phone to use this from outside the app.")
            return
        }
        val prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = block()
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onDenied(errString.toString())
        })
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)
            .apply { if (Build.VERSION.SDK_INT < 30) setNegativeButtonText("Cancel") }
            .build()
        prompt.authenticate(info)
    }
}
