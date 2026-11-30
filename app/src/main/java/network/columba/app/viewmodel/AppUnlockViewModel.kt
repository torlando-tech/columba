package network.columba.app.viewmodel

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import network.columba.app.ColumbaApplication
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.security.AppLockController
import javax.inject.Inject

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
        /**
         * Whether the active identity is password-protected. Evaluated once per
         * VM creation; the identity cannot change while the lock screen shows.
         */
        val requiresPassword: StateFlow<Boolean> =
            flow {
                val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                emit(activeHash != null && identityRepository.requiresPassword(activeHash))
            }.flowOn(Dispatchers.IO)
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.Lazily,
                    initialValue = false,
                )

        /**
         * Verify the identity password against the encrypted key. On success:
         * record the password unlock (keeps the lock screen dismissed for this
         * process), dismiss the lock screen, and resume the deferred Reticulum
         * auto-init that startup skipped for the password gate.
         */
        suspend fun unlockWithPassword(password: CharArray): Boolean {
            val activeHash = identityRepository.getActiveIdentitySync()?.identityHash ?: return false
            val ok = identityRepository.getDecryptedKeyData(activeHash, password).isSuccess
            if (ok) {
                appLockController.markPasswordUnlocked()
                appLockController.unlock()
                (application as ColumbaApplication).runDeferredRnsInit()
            }
            return ok
        }
    }
