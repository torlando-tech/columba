package network.columba.app.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException
import network.columba.app.R
import network.columba.app.data.crypto.WrongPasswordException
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import javax.inject.Inject

private const val TAG = "IdentityUnlockVM"

/**
 * Read an identity credential state without [runCatching]: a bare `runCatching`
 * also swallows [CancellationException], which must propagate out of coroutine
 * scopes or the cancellation ratchet breaks (and cancelled reads would report
 * stale fail-closed values). [failClosed] is the value used when the read
 * itself fails for any other reason.
 */
@Suppress("TooGenericExceptionCaught")
private inline fun <T> readIdentityStateFailsClosed(failClosed: T, block: () -> T): T =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "identity credential state read failed; failing closed", e)
        failClosed
    }

/**
 * ViewModel for the screen shown after an Auto Backup restore when the active
 * identity row is present but its Keystore-wrapped `encryptedKeyData` can't be
 * decrypted by the new device's Keystore. Drives two recovery paths: import the
 * identity `.identity` file the user had saved, or start fresh with a new one.
 */
@HiltViewModel
class IdentityUnlockViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val identityRepository: IdentityRepository,
        private val settingsRepository: SettingsRepository,
        private val rnsCore: RnsCore,
        private val identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow<IdentityUnlockUiState>(IdentityUnlockUiState.Idle)
        val uiState: StateFlow<IdentityUnlockUiState> = _uiState.asStateFlow()

        val activeIdentity: StateFlow<LocalIdentityEntity?> =
            identityRepository.activeIdentity.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = null,
            )

        /**
         * Parse the imported identity file and, if its hash matches the active
         * identity, re-wrap the key with the new device's Keystore and clear
         * the `needs_identity_unlock` flag. A hash mismatch is fail-closed: the
         * imported file is rejected without mutating the restored identity row.
         */
        fun importIdentityFile(fileUri: Uri) {
            viewModelScope.launch {
                _uiState.value = IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_reading))

                val active = identityRepository.getActiveIdentitySync()
                if (active == null) {
                    _uiState.value = IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_unlock_no_active))
                    return@launch
                }

                val parsed =
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(fileUri)?.use(IdentityFileReader::read)
                    }?.getOrElse { e ->
                        _uiState.value =
                            IdentityUnlockUiState.Error(
                                (e as? IdentityFileInvalidException)?.uiMessage
                                    ?: e.toUiMessage(R.string.identity_unlock_couldnt_read_file),
                            )
                        return@launch
                    } ?: run {
                        _uiState.value =
                            IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_unlock_couldnt_open_file))
                        return@launch
                    }

                when (parsed) {
                    // A portable (v3) blob is password-wrapped: ask for the
                    // identity password before it can be unwrapped and
                    // re-wrapped with this device's Keystore.
                    is IdentityFileReader.Parsed.Portable -> {
                        _uiState.value =
                            IdentityUnlockUiState.ImportPasswordRequired(parsed.portableBlob)
                    }
                    is IdentityFileReader.Parsed.NativeKey -> registerAndRewrap(parsed.keyData, active, null)
                }
            }
        }

        /**
         * Continue a portable (v3) backup import after the password dialog:
         * unwrap the blob with the identity password, then run the same
         * register-and-rewrap path as a native import.
         */
        fun continuePortableImport(
            portableBlob: ByteArray,
            password: CharArray,
        ) {
            viewModelScope.launch {
                _uiState.value = IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_reading))

                // 600k PBKDF2 rounds: keep off the main thread.
                val keyData =
                    try {
                        withContext(Dispatchers.IO) {
                            identityKeyProvider.decryptPortableBlob(portableBlob, password)
                        }
                    } catch (_: WrongPasswordException) {
                        _uiState.value =
                            IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_password_wrong))
                        return@launch
                    }

                val active = identityRepository.getActiveIdentitySync()
                if (active == null) {
                    _uiState.value = IdentityUnlockUiState.Error(UiMessage.Text(R.string.identity_unlock_no_active))
                    return@launch
                }
                // The backup was password-protected on the exporting
                // device: recovery must not downgrade it to device-only
                // storage, or the identity opens without authentication.
                registerAndRewrap(keyData, active, password)
            }
        }

        /**
         * Parse key material through the native stack, verify it matches the
         * active identity (fail-closed on mismatch), and re-wrap it with this
         * device's Keystore. Shared by the native and portable import paths.
         */
        private suspend fun registerAndRewrap(
            fileData: ByteArray,
            active: LocalIdentityEntity,
            reprotectPassword: CharArray?,
        ) {
            val parse = rnsCore.importIdentityFile(fileData, active.displayName)
            if (parse["success"] != true) {
                _uiState.value =
                    IdentityUnlockUiState.Error(
                        (parse["error"] as? String)?.let { UiMessage.Raw(it) }
                            ?: UiMessage.Text(R.string.identity_unlock_invalid_file),
                    )
                return
            }
            val importedHash = parse["identity_hash"] as? String
            val keyData = parse["key_data"] as? ByteArray
            if (importedHash == null || keyData == null) {
                _uiState.value =
                    IdentityUnlockUiState.Error(
                        UiMessage.Text(
                            if (importedHash == null) {
                                R.string.identity_unlock_no_hash
                            } else {
                                R.string.identity_unlock_no_key
                            },
                        ),
                    )
                return
            }

            if (importedHash != active.identityHash) {
                Log.w(
                    TAG,
                    "Imported identity hash ${importedHash.take(8)}... doesn't match active " +
                        "${active.identityHash.take(8)}...",
                )
                _uiState.value =
                    IdentityUnlockUiState.HashMismatch(
                        importedHash = importedHash,
                        activeHash = active.identityHash,
                    )
                return
            }

            completeRewrap(active.identityHash, keyData, reprotectPassword)
        }

        fun cancelHashMismatch() {
            if (_uiState.value is IdentityUnlockUiState.HashMismatch) {
                _uiState.value = IdentityUnlockUiState.Idle
            }
        }

        /**
         * Reset from a terminal `Error` state back to `Idle` so the user can
         * retry. `cancelHashMismatch` only handles the mismatch-confirm path;
         * without this, the "Try again" button in `ErrorBlock` was a no-op
         * once an import failed — leaving the user stuck on the error message
         * with no way to start over.
         */
        fun dismissError() {
            when (_uiState.value) {
                is IdentityUnlockUiState.Error, is IdentityUnlockUiState.ImportPasswordRequired -> {
                    _uiState.value = IdentityUnlockUiState.Idle
                }
                else -> Unit
            }
        }

        /**
         * Whether the destructive start-fresh reset must be paid for with the
         * identity password. The recovery surface is reachable without
         * unlocking, so a healthy password-protected identity must not be
         * erasable by whoever holds the phone. Fails closed: an unreadable
         * flag counts as protected.
         */
        val startFreshRequiresPassword: StateFlow<Boolean> =
            activeIdentity
                .map { active ->
                    active != null &&
                        readIdentityStateFailsClosed(failClosed = true) {
                            identityRepository.requiresPassword(active.identityHash)
                        }
                }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(5000L),
                    initialValue = true,
                )

        /**
         * Confirm the start-fresh reset for a password-protected identity.
         * Verification runs against the DB-stored verification hash, which
         * survives an Auto Backup restore — the legitimate recovery user (who
         * set the password) can still pay, while a phone thief without it
         * cannot erase the identity and its messages and contacts.
         */
        fun confirmStartFresh(password: CharArray) {
            // Own the secret immediately: `copyOf` runs synchronously on the caller's
            // thread, before any suspension, so the caller may wipe its array the moment
            // this returns without blanking the password the coroutine will verify.
            val passwordCopy = password.copyOf()
            password.fill(' ')
            viewModelScope.launch {
                val active = identityRepository.getActiveIdentitySync()
                val protected =
                    active != null &&
                        readIdentityStateFailsClosed(failClosed = true) {
                            identityRepository.requiresPassword(active.identityHash)
                        }
                val verified =
                    !protected ||
                        readIdentityStateFailsClosed(failClosed = false) {
                            identityRepository.verifyPassword(active.identityHash, passwordCopy)
                        }
                passwordCopy.fill(' ')
                if (!verified) {
                    _uiState.value =
                        IdentityUnlockUiState.Error(UiMessage.Text(R.string.app_lock_wrong_password))
                    return@launch
                }
                startFresh()
            }
        }

        /**
         * Delete the undecryptable identity and restart the process. The running
         * ReticulumService still holds the old identity in native memory, and
         * the app's auto-create-identity path only fires during cold startup
         * (`ColumbaApplication.onCreate` → `rnsCore.initialize`). If
         * we tried to navigate to onboarding in-process, OnboardingViewModel's
         * `completeOnboarding` would find no active identity in Room and the
         * user's chosen display name would silently drop on the floor. Killing
         * the process gives the next launch a clean slate: no active identity,
         * no onboarding flag, native stack creates a fresh identity, the
         * auto-create path persists it to Room, and onboarding runs normally.
         *
         * Messages and contacts tied to the old identity hash are still in Room
         * after the row is deleted, but the UI filters conversations by active
         * identity — they won't render and the user effectively starts empty.
         */
        fun startFresh() {
            viewModelScope.launch {
                _uiState.value = IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_starting_fresh))
                val active = identityRepository.getActiveIdentitySync()
                if (active != null) {
                    identityRepository
                        .deleteIdentity(active.identityHash)
                        .onFailure { e ->
                            // If the row deletion fails and we press on to the
                            // restart, the undecryptable identity stays active
                            // and the next launch routes right back to this
                            // screen — a silent infinite loop for the user.
                            _uiState.value =
                                IdentityUnlockUiState.Error(
                                    UiMessage.Text(R.string.identity_unlock_remove_old_failed, listOf(e.message ?: "null")),
                                )
                            return@launch
                        }
                }
                settingsRepository.clearOnboardingCompleted()
                settingsRepository.setNeedsIdentityUnlock(false)
                _uiState.value = IdentityUnlockUiState.StartedFresh
                restartApp()
            }
        }

        private fun restartApp() {
            // Target MainActivity by explicit ComponentName, not
            // `getLaunchIntentForPackage`. Debug builds add TestHostActivity as
            // a MAIN/LAUNCHER for instrumented tests, and the package manager
            // is free to resolve either — we'd land on an empty test harness
            // roughly half the time otherwise.
            val launchIntent =
                android.content.Intent().apply {
                    setClassName(context, "network.columba.app.MainActivity")
                    addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK,
                    )
                }
            context.startActivity(launchIntent)
            Log.d(TAG, "Killing process to complete Start Fresh clean slate")
            android.os.Process.killProcess(android.os.Process.myPid())
        }

        private suspend fun completeRewrap(
            identityHash: String,
            keyData: ByteArray,
            reprotectPassword: CharArray? = null,
        ) {
            _uiState.value = IdentityUnlockUiState.Loading(UiMessage.Text(R.string.identity_unlock_unlocking))
            identityRepository
                .rewrapKeyWithDeviceKey(identityHash, keyData)
                .onSuccess {
                    if (reprotectPassword == null) {
                        settingsRepository.setNeedsIdentityUnlock(false)
                        _uiState.value = IdentityUnlockUiState.Restored
                        return@onSuccess
                    }
                    // The backup was password-protected: restore that layer
                    // before declaring recovery done, so the identity never
                    // becomes usable without its password. On failure the
                    // recovery flag stays set and the user can retry.
                    identityKeyProvider
                        .enablePasswordProtection(identityHash, reprotectPassword)
                        .onSuccess {
                            settingsRepository.setNeedsIdentityUnlock(false)
                            _uiState.value = IdentityUnlockUiState.Restored
                        }.onFailure { e ->
                            Log.e(TAG, "Failed to re-protect recovered identity", e)
                            _uiState.value =
                                IdentityUnlockUiState.Error(
                                    UiMessage.Text(
                                        R.string.identity_unlock_save_key_failed,
                                        listOf(e.message ?: "null"),
                                    ),
                                )
                        }
                }.onFailure { e ->
                    _uiState.value =
                        IdentityUnlockUiState.Error(
                            UiMessage.Text(R.string.identity_unlock_save_key_failed, listOf(e.message ?: "null")),
                        )
                }
        }
    }

sealed class IdentityUnlockUiState {
    object Idle : IdentityUnlockUiState()

    data class Loading(
        val message: UiMessage,
    ) : IdentityUnlockUiState()

    data class Error(
        val message: UiMessage,
    ) : IdentityUnlockUiState()

    data class HashMismatch(
        val importedHash: String,
        val activeHash: String,
    ) : IdentityUnlockUiState()

    /** A portable (v3) backup was read: its identity password unwraps it. */
    data class ImportPasswordRequired(
        val portableBlob: ByteArray,
    ) : IdentityUnlockUiState()

    object Restored : IdentityUnlockUiState()

    object StartedFresh : IdentityUnlockUiState()
}
