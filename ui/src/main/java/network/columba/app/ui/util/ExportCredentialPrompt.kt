package network.columba.app.ui.util

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.suspendCancellableCoroutine
import network.columba.app.ui.R
import kotlin.coroutines.resume

/**
 * Device-credential gate for sensitive export flows. Suspends until the user
 * authenticates (true) or cancels/fails (false).
 *
 * Accepts BIOMETRIC_WEAK or DEVICE_CREDENTIAL: anything that unlocks the
 * phone (fingerprint, face, PIN, pattern, password) qualifies. Export is a
 * consent action on an already-unlocked device, not a lock-state change, so
 * strict-biometric gating would only add a "broken finger" failure mode
 * without raising the bar.
 */
suspend fun runExportCredentialPrompt(
    activity: FragmentActivity,
    subtitleRes: Int = R.string.export_auth_biometric_subtitle,
): Boolean =
    suspendCancellableCoroutine { continuation ->
        var resumed = false
        val prompt =
            BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (!resumed) {
                            resumed = true
                            continuation.resume(true, null)
                        }
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (!resumed) {
                            resumed = true
                            continuation.resume(false, null)
                        }
                    }
                },
            )
        val info =
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(activity.getString(R.string.export_auth_biometric_title))
                .setSubtitle(activity.getString(subtitleRes))
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                        BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
                .build()
        prompt.authenticate(info)
    }
