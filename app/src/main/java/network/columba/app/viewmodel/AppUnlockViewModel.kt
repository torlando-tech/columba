package network.columba.app.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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
         * active identity switched) while the app was unlocked. The cached
         * verdict is dropped first — a stale NOT_PROTECTED would let the lock
         * screen auto-launch the device-credential prompt for an identity that
         * gained a password in between.
         */
        fun refreshProtection() {
            _protection.value = IdentityProtection.LOADING
            viewModelScope.launch(Dispatchers.IO) {
                readProtection()?.let { _protection.value = it }
            }
        }

        /**
         * Read whether the active identity's key needs its password, or null when
         * the read failed. The caller then leaves the lock screen offering no
         * unlock path (LOADING) rather than guessing; it refreshes on the next
         * composition. Cancellation is
         * rethrown so a scope that is going away never writes state.
         */
        private suspend fun readProtection(): IdentityProtection? =
            try {
                val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                when {
                    activeHash == null -> IdentityProtection.NOT_PROTECTED
                    identityRepository.requiresPassword(activeHash) -> IdentityProtection.PROTECTED
                    else -> IdentityProtection.NOT_PROTECTED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppUnlockVM", "Reading identity protection failed", e)
                null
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
            if (!requiresPasswordOrProtected(activeHash)) return false
            val ok = identityRepository.getDecryptedKeyData(activeHash, password).isSuccess
            if (ok) {
                appLockController.markPasswordUnlocked(activeHash)
                appLockController.unlock()
                (application as ColumbaApplication).resumeDeferredRnsInit()
            }
            return ok
        }

        /**
         * Whether the active identity's key is password-wrapped, failing closed to
         * true when the read itself fails: a wrong password then just fails to
         * decrypt instead of unlocking through an unreadable flag. Cancellation is
         * rethrown — swallowing it (as `runCatching` did here) let a cancelled
         * unlock carry on and report a verdict.
         */
        private suspend fun requiresPasswordOrProtected(identityHash: String): Boolean =
            try {
                identityRepository.requiresPassword(identityHash)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("AppUnlockVM", "Reading identity protection failed", e)
                true
            }

        /**
         * Dismiss the lock screen after a successful device-credential
         * authentication for a NOT_PROTECTED identity, and resume the deferred
         * Reticulum auto-init that startup skipped while locked.
         *
         * Rechecks the identity first: the prompt can have been launched from a
         * stale NOT_PROTECTED verdict while the identity gained a password, and
         * the device credential cannot open a password-wrapped key. Failing
         * closed (an unreadable flag counts as protected), it stays locked and
         * refreshes the protection state so the password path takes over.
         */
        fun onCredentialUnlocked() {
            viewModelScope.launch {
                val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                if (activeHash == null || requiresPasswordOrProtected(activeHash)) {
                    refreshProtection()
                    return@launch
                }
                appLockController.unlock()
                (application as ColumbaApplication).resumeDeferredRnsInit()
            }
        }

        /**
         * Re-evaluate the lock surface after identity recovery (import the
         * saved `.identity` file or start fresh) completed on the lock screen:
         * the protection verdict was derived from the old, undecryptable key
         * wrap, and Reticulum auto-init may still be parked on the password
         * gate for a key that no longer needs one. The app stays locked — the
         * refreshed protection state decides which unlock path to offer.
         */
        fun onRecoveryResolved() {
            refreshProtection()
            (application as ColumbaApplication).resumeDeferredRnsInit()
        }
    }
