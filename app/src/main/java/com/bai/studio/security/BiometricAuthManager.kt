package com.bai.studio.security

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles biometric authentication across Android versions with support for
 * biometrics (fingerprint/face) and device credential (PIN/pattern/password) fallback.
 */
@Singleton
class BiometricAuthManager @Inject constructor(
    @ApplicationContext private val context: Context
) {

    fun getAuthenticators(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val biometricManager = BiometricManager.from(context)

            // Preferred: Strong biometrics with device credentials (PIN/pattern/password) fallback
            val strongWithCredential = BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            val strongStatus = biometricManager.canAuthenticate(strongWithCredential)
            if (strongStatus == BiometricManager.BIOMETRIC_SUCCESS ||
                strongStatus == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
                return strongWithCredential
            }

            // Credential alone fallback (when only PIN/Pattern/Password enrolled)
            val credOnly = BiometricManager.Authenticators.DEVICE_CREDENTIAL
            if (biometricManager.canAuthenticate(credOnly) == BiometricManager.BIOMETRIC_SUCCESS) {
                return credOnly
            }

            // Strong biometrics alone
            val strongOnly = BiometricManager.Authenticators.BIOMETRIC_STRONG
            if (biometricManager.canAuthenticate(strongOnly) == BiometricManager.BIOMETRIC_SUCCESS) {
                return strongOnly
            }

            return strongWithCredential
        } else {
            return BiometricManager.Authenticators.BIOMETRIC_STRONG
        }
    }

    /**
     * Checks if biometric or credential authentication is available on this device.
     * Returns one of [BiometricManager.BIOMETRIC_SUCCESS],
     * [BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED],
     * [BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE],
     * [BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE], etc.
     */
    fun canAuthenticate(): Int {
        val biometricManager = BiometricManager.from(context)
        val result = biometricManager.canAuthenticate(getAuthenticators())
        if (result != BiometricManager.BIOMETRIC_SUCCESS) {
            val keyguardManager = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (keyguardManager?.isDeviceSecure == true) {
                return BiometricManager.BIOMETRIC_SUCCESS
            }
        }
        return result
    }

    /**
     * Returns true if biometrics or device credentials are ready for authentication.
     */
    fun isBiometricAvailable(): Boolean {
        return canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Initiates biometric prompt on the provided FragmentActivity.
     */
    fun authenticate(
        activity: FragmentActivity,
        title: String = "BAI-Studio Security",
        subtitle: String = "Biometric Authentication Required",
        description: String = "Scan fingerprint or confirm device credentials to unlock BAI-Studio",
        onSuccess: (BiometricPrompt.AuthenticationResult) -> Unit,
        onError: (errorCode: Int, errString: CharSequence) -> Unit,
        onFailed: () -> Unit
    ): BiometricPrompt {
        val executor = ContextCompat.getMainExecutor(activity)

        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess(result)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onError(errorCode, errString)
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                onFailed()
            }
        }

        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = try {
            createPromptInfo(title, subtitle, description)
        } catch (_: Exception) {
            val fallbackBuilder = BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setDescription(description)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fallbackBuilder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
            } else {
                @Suppress("DEPRECATION")
                fallbackBuilder.setDeviceCredentialAllowed(true)
            }
            fallbackBuilder.build()
        }
        prompt.authenticate(promptInfo)
        return prompt
    }

    private fun createPromptInfo(
        title: String,
        subtitle: String,
        description: String
    ): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setDescription(description)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val authenticators = getAuthenticators()
            builder.setAllowedAuthenticators(authenticators)
            if ((authenticators and BiometricManager.Authenticators.DEVICE_CREDENTIAL) == 0) {
                builder.setNegativeButtonText("Cancel")
            }
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }

        return builder.build()
    }
}
