package network.columba.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import network.columba.app.ColumbaApplication
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.security.AppLockController
import javax.inject.Inject

/** Whether the active identity's key needs its password to decrypt. */
enum class IdentityProtection {
    /** Not yet read — the lock screen must not offer any unlock path yet. */
    LOADING,

    /** Key is device-only encrypted: device credential alone can unlock it. */
    NOT_PROTECTED,

    /** Key is password-wrapped: only the identity password can decrypt it. */
    PROTECTED,
}

/**
 * Backing VM for the lock screen: exposes whether the active identity needs its
 * password (vs. device credential only) and verifies a supplied password.
 */
@HiltViewModel
class AppUnlockViewModel
    @Inject
    constructor(
        private val application: Application,
        private val identityRepository: IdentityRepository,
        private val appLockController: AppLockController,
    ) : ViewModel() {
        private val _protection = MutableStateFlow(IdentityProtection.LOADING)

        /**
         * Protection state of the active identity. [IdentityProtection.LOADING]
         * until the first [refreshProtection] finishes; the lock screen must
         * gate both the biometric auto-prompt and the password field on this so
         * a protected identity never sees the credential prompt flash first.
         */
        val protection: StateFlow<IdentityProtection> = _protection.asStateFlow()

        init {
            refreshProtection()
        }

        /**
         * Re-read the active identity's protection state. Called on every lock
         * screen composition: the state is otherwise cached from the previous
         * lock engagement, and protection may have changed (password removed /
         * active identity switched) while the app was unlocked.
         */
        fun refreshProtection() {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                    _protection.value =
                        if (activeHash == null) {
                            IdentityProtection.NOT_PROTECTED
                        } else if (identityRepository.requiresPassword(activeHash)) {
                            IdentityProtection.PROTECTED
                        } else {
                            IdentityProtection.NOT_PROTECTED
                        }
                } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Leave LOADING (no unlock path offered) rather than crash or
                    // guess; the lock screen refreshes on the next composition.
                    android.util.Log.e("AppUnlockVM", "Reading identity protection failed", e)
                }
            }
        }

        /**
         * Verify the identity password against the encrypted key. On success:
         * record the password unlock for this identity (keeps the lock screen
         * dismissed for this process), dismiss the lock screen, and resume the
         * deferred Reticulum auto-init that startup skipped for the password
         * gate.
         *
         * Rejects the password outright when the active identity is not
         * password-protected: device-only decryption succeeds with any input,
         * so accepting it would let arbitrary text unlock App Lock. Such
         * identities must use the device-credential path.
         */
        suspend fun unlockWithPassword(password: CharArray): Boolean {
            val activeHash = identityRepository.getActiveIdentitySync()?.identityHash ?: return false
            // Fail closed on a failed protection read: treat as protected and let
            // the decrypt verdict decide (a wrong password then simply fails).
            val protected = runCatching { identityRepository.requiresPassword(activeHash) }
                .getOrDefault(true)
            if (!protected) return false
            val ok = identityRepository.getDecryptedKeyData(activeHash, password).isSuccess
            if (ok) {
                appLockController.markPasswordUnlocked(activeHash)
                appLockController.unlock()
                (application as ColumbaApplication).runDeferredRnsInit()
            }
            return ok
        }

        /**
         * Dismiss the lock screen after a successful device-credential
         * authentication for a NOT_PROTECTED identity, and resume the deferred
         * Reticulum auto-init that startup skipped while locked.
         */
        fun onCredentialUnlocked() {
            appLockController.unlock()
            (application as ColumbaApplication).runDeferredRnsInit()
        }
    }
