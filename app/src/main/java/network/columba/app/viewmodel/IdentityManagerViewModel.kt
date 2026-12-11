package network.columba.app.viewmodel

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import network.columba.app.R
import network.columba.app.data.crypto.IdentityKeyEncryptor
import network.columba.app.data.crypto.WrongPasswordException
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.service.InterfaceConfigManager
import network.columba.app.util.Base32
import java.util.zip.GZIPInputStream
import javax.inject.Inject

private const val TAG = "IdentityManagerVM"

/**
 * ViewModel for the Identity Manager screen.
 * Handles creation, deletion, switching, importing, and exporting of identities.
 */
/**
 * Decode a Base32-shared key and validate its size. Portable (v3)
 * blobs are returned for the password flow; raw 64-byte keys decode
 * straight to key material.
 */
private fun decodeImportedKey(base32Text: String): DecodedImportedKey {
    val fileData =
        try {
            Base32.decode(base32Text.trim())
        } catch (e: IllegalArgumentException) {
            throw IdentityFileInvalidException(
                UiMessage.Text(R.string.identity_invalid_base32_key, listOf(e.message ?: "null")),
                e,
            )
        }
    return if (fileData.size == IdentityKeyEncryptor.PORTABLE_BLOB_SIZE) {
        DecodedImportedKey.Portable(fileData)
    } else {
        if (fileData.size != IDENTITY_KEY_SIZE) {
            throw IdentityFileInvalidException(
                UiMessage.Text(R.string.identity_invalid_key_size, listOf(fileData.size)),
            )
        }
        DecodedImportedKey.Raw(fileData)
    }
}

private fun validateImportResult(result: Map<String, Any?>): ImportValidation {
    if (result.containsKey("error")) {
        return ImportValidation.Invalid(
            (result["error"] as? String)?.let { UiMessage.Raw(it) }
                ?: UiMessage.Text(R.string.error_unknown),
        )
    }

    // Extract identity info
    val identityHash = result["identity_hash"] as? String
    val destinationHash = result["destination_hash"] as? String
    val filePath = result["file_path"] as? String
    if (identityHash == null || destinationHash == null || filePath == null) {
        return ImportValidation.Invalid(UiMessage.Text(R.string.error_unknown))
    }
    return ImportValidation.Valid(
        ImportedIdentity(
            identityHash = identityHash,
            destinationHash = destinationHash,
            filePath = filePath,
            keyData = result["key_data"] as? ByteArray,
        ),
    )
}

private data class ImportedIdentity(
        val identityHash: String,
        val destinationHash: String,
        val filePath: String,
        val keyData: ByteArray?,
    )


private sealed interface ImportValidation {
    data class Valid(val import: ImportedIdentity) : ImportValidation

    data class Invalid(val message: UiMessage) : ImportValidation
}

private sealed interface DecodedImportedKey {
    data class Portable(val keyFileData: ByteArray) : DecodedImportedKey

    data class Raw(val keyFileData: ByteArray) : DecodedImportedKey
}

private const val IDENTITY_KEY_SIZE = 64

@HiltViewModel
class IdentityManagerViewModel
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val identityRepository: IdentityRepository,
        private val identityKeyProvider: network.columba.app.data.crypto.IdentityKeyProvider,
        private val rnsCore: RnsCore,
        private val interfaceConfigManager: InterfaceConfigManager,
    ) : ViewModel() {
        /**
         * All identities, ordered by last used timestamp.
         */
        val identities: StateFlow<List<LocalIdentityEntity>> =
            identityRepository.allIdentities.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = emptyList(),
            )

        /**
         * Currently active identity.
         */
        val activeIdentity: StateFlow<LocalIdentityEntity?> =
            identityRepository.activeIdentity.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = null,
            )

        /**
         * UI state for the Identity Manager screen.
         */
        private val _uiState = MutableStateFlow<IdentityManagerUiState>(IdentityManagerUiState.Idle)
        val uiState: StateFlow<IdentityManagerUiState> = _uiState.asStateFlow()

        /**
         * URI of the exported identity file (cache), used for SAF save.
         */
        private var _exportedIdentityUri: Uri? = null

        /**
         * Create a new identity with the given display name.
         */
        fun createNewIdentity(displayName: String) {
            viewModelScope.launch {
                try {
                    Log.d(TAG, "createNewIdentity: Starting creation")
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_creating))

                    // Call Python service to create identity file
                    Log.d(TAG, "createNewIdentity: Calling Python service...")
                    val result = rnsCore.createIdentityWithName(displayName)
                    Log.d(TAG, "createNewIdentity: Python service returned: ${result.keys}")

                    if (result.containsKey("error")) {
                        val error = result["error"] as? String
                        Log.e(TAG, "createNewIdentity: Python service error: $error")
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                error?.let { UiMessage.Raw(it) } ?: UiMessage.Text(R.string.error_unknown),
                            )
                        return@launch
                    }

                    // Extract identity info from Python result
                    val identityHash =
                        result["identity_hash"] as? String
                            ?: throw Exception("No identity_hash in result")
                    val destinationHash =
                        result["destination_hash"] as? String
                            ?: throw Exception("No destination_hash in result")
                    val filePath =
                        result["file_path"] as? String
                            ?: throw Exception("No file_path in result")
                    val keyData =
                        result["key_data"] as? ByteArray

                    Log.d(
                        TAG,
                        "createNewIdentity: Extracted - hash: ${identityHash.take(8)}..., " +
                            "dest: ${destinationHash.take(8)}..., path: $filePath, " +
                            "keyData: ${keyData?.size ?: 0} bytes",
                    )

                    // Save to database
                    Log.d(TAG, "createNewIdentity: Saving to database...")
                    val createResult =
                        identityRepository.createIdentity(
                            identityHash = identityHash,
                            displayName = displayName,
                            destinationHash = destinationHash,
                            filePath = filePath,
                            keyData = keyData,
                        )

                    if (createResult.isSuccess) {
                        Log.d(TAG, "createNewIdentity: Database save SUCCESS")
                        _uiState.value = IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_created))
                    } else {
                        val error =
                            createResult.exceptionOrNull().toUiMessage(R.string.identity_unknown_database_error)
                        Log.e(TAG, "createNewIdentity: Database save FAILED: $error")
                        _uiState.value = IdentityManagerUiState.Error(error)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "createNewIdentity: Exception caught", e)
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_create_failed),
                        )
                }
            }
        }

        /**
         * Switch the active identity and restart the service with it - no app
         * restart needed. The service runs in a separate process, so we reuse
         * InterfaceConfigManager which handles the full service restart
         * lifecycle. If the identity file is missing but keyData is available
         * in the database, it will be recovered automatically.
         *
         * A password-protected identity whose key is not cached needs its
         * password first: with [password] null the flow stops at
         * [IdentityManagerUiState.SwitchPasswordRequired] so the screen can
         * prompt, then re-enters with the password. Decrypting with the
         * password both verifies it and caches the key for the restart.
         */
        fun switchToIdentity(
            identityHash: String,
            password: CharArray? = null,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_switching))

                    // Probe before flipping the active row, so a refused
                    // restart can't leave the database pointing at an
                    // identity the service never loaded.
                    val keyProbe = identityKeyProvider.getDecryptedKeyData(identityHash)
                    if (keyProbe.isFailure && identityKeyProvider.requiresPassword(identityHash)) {
                        if (password == null) {
                            _uiState.value = IdentityManagerUiState.SwitchPasswordRequired(identityHash)
                            return@launch
                        }
                        identityKeyProvider
                            .getDecryptedKeyData(identityHash, password)
                            .onFailure { e ->
                                _uiState.value =
                                    IdentityManagerUiState.Error(
                                        if (e is WrongPasswordException) {
                                            UiMessage.Text(R.string.identity_password_wrong)
                                        } else {
                                            e.toUiMessage(R.string.identity_switch_failed)
                                        },
                                    )
                                return@launch
                            }
                    }

                    performSwitch(identityHash)
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_switch_failed),
                        )
                }
            }
        }

        /**
         * Flip the active row and restart the service. On restart failure the
         * active row rolls back to the previous identity, keeping the
         * database consistent with the still-running service.
         */
        private suspend fun performSwitch(identityHash: String) {
            // Read the repository flow directly (not the screen-facing
            // stateIn copy): WhileSubscribed leaves the stateIn value null
            // until the screen subscribes, and a null previousHash would skip
            // the rollback below.
            val previousHash = identityRepository.activeIdentity.first()?.identityHash

            identityRepository
                .switchActiveIdentity(identityHash)
                .onSuccess {
                    // Restart service with new identity (no app restart needed)
                    Log.d(TAG, "Identity switched in database, restarting service...")
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_restarting_service))

                    // Whether Reticulum actually came up with the new
                    // identity: once onServiceReady fired, the database row
                    // and the running service agree, so a later apply
                    // failure must NOT roll the row back (the inverse of the
                    // locked-identity desync this rollback exists to fix).
                    var newIdentityLoaded = false

                    interfaceConfigManager
                        .applyInterfaceChanges(
                            onServiceReady = {
                                // Flip the spinner to Success once RNS is
                                // up with the new identity (Step 9), not
                                // when the full apply (Steps 10-12) finishes.
                                // Step 10 batch-restores peer identities,
                                // which can take minutes on devices with
                                // thousands of stored peers — blocking the
                                // identity-switch UI on that bookkeeping
                                // makes the spinner look hung even though
                                // the user can already act on the new
                                // identity. Same fix pattern as the Manage
                                // Interfaces Apply button (32e6549f /
                                // 8b39a66b).
                                newIdentityLoaded = true
                                Log.d(TAG, "Service restarted with new identity (Step 9 complete)")
                                _uiState.value = IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_switched))
                            },
                        ).onSuccess {
                            // Defense-in-depth: re-set Success in case
                            // onServiceReady didn't fire (shouldn't happen
                            // on the success path but harmless to idempotently
                            // re-assert).
                            Log.d(TAG, "Service restart fully complete")
                        }.onFailure { e ->
                            Log.e(TAG, "Failed to restart service", e)
                            if (newIdentityLoaded) {
                                // Reticulum is running the new identity;
                                // the failure was post-load bookkeeping
                                // (Steps 10-12). Keep the flipped row and
                                // the Success state onServiceReady set —
                                // rolling back would desync the database
                                // from the running service.
                                Log.w(
                                    TAG,
                                    "Post-load apply step failed; keeping new identity active",
                                    e,
                                )
                            } else {
                                // The service never loaded the new
                                // identity: roll the active row back so the
                                // database keeps matching the still-running
                                // previous identity.
                                if (previousHash != null && previousHash != identityHash) {
                                    identityRepository.switchActiveIdentity(previousHash)
                                }
                                _uiState.value =
                                    IdentityManagerUiState.Error(
                                        UiMessage.Text(
                                            R.string.identity_switch_restart_failed,
                                            listOf(e.toUiMessage(R.string.identity_switch_failed)),
                                        ),
                                    )
                            }
                        }
                }.onFailure { e ->
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_switch_failed),
                        )
                }
        }

        /**
         * Delete an identity.
         * Cannot delete the active identity.
         */
        fun deleteIdentity(identityHash: String) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_deleting))

                    // Check if this is the active identity
                    val active = activeIdentity.value
                    if (active?.identityHash == identityHash) {
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                UiMessage.Text(R.string.identity_delete_active_blocked),
                            )
                        return@launch
                    }

                    // Delete from database (cascade delete will remove associated data).
                    // No disk-side cleanup: delivery keys live in Room now, not in
                    // reticulum/identities/ — stale legacy files (if any) are scrubbed
                    // at cold-start in ColumbaApplication.
                    identityRepository
                        .deleteIdentity(identityHash)
                        .onSuccess {
                            _uiState.value = IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_deleted))
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    e.toUiMessage(R.string.identity_delete_db_failed),
                                )
                        }
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_delete_failed),
                        )
                }
            }
        }

        /**
         * Rename an identity.
         */
        fun renameIdentity(
            identityHash: String,
            newName: String,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_renaming))

                    identityRepository
                        .updateDisplayName(identityHash, newName)
                        .onSuccess {
                            _uiState.value = IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_renamed))
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    e.toUiMessage(R.string.identity_rename_failed),
                                )
                        }
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_rename_failed),
                        )
                }
            }
        }

        /**
         * Import an identity from a file URI.
         */
        fun importIdentity(
            fileUri: Uri,
            displayName: String,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_importing))

                    // Read file data
                    val fileData =
                        try {
                            context.contentResolver.openInputStream(fileUri)?.use { it.readBytes() }
                        } catch (e: Exception) {
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    UiMessage.Text(R.string.identity_read_file_error, listOf(e.message ?: "null")),
                                )
                            return@launch
                        } ?: run {
                            _uiState.value =
                                IdentityManagerUiState.Error(UiMessage.Text(R.string.identity_read_file_failed))
                            return@launch
                        }

                    // A 124-byte file is a portable encrypted (v3) key exported
                    // by this app: its password verifies the blob and derives
                    // the identity hash before registration.
                    if (fileData.size == IdentityKeyEncryptor.PORTABLE_BLOB_SIZE) {
                        _uiState.value =
                            IdentityManagerUiState.ImportPasswordRequired(fileData, displayName)
                        return@launch
                    }

                    // Import via Python service
                    val result = rnsCore.importIdentityFile(fileData, displayName)
                    if (!registerImportedIdentity(result, displayName)) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_import_failed),
                        )
                }
            }
        }

        /**
         * Validate a native import result and register the identity. Shared by
         * the file-import and base32-import paths: both receive the same
         * `importIdentityFile` result map.
         */
        private suspend fun registerImportedIdentity(
            result: Map<String, Any?>,
            displayName: String,
        ): Boolean {
            val validated = validateImportResult(result)
            val import =
                when (validated) {
                    is ImportValidation.Invalid -> {
                        _uiState.value = IdentityManagerUiState.Error(validated.message)
                        return false
                    }
                    is ImportValidation.Valid -> validated.import
                }

            // Check if identity already exists
            val existingIdentity = identities.value.find { it.identityHash == import.identityHash }
            if (existingIdentity != null) {
                _uiState.value =
                    IdentityManagerUiState.Error(
                        UiMessage.Text(
                            R.string.identity_already_exists,
                            listOf(existingIdentity.displayName),
                        ),
                    )
                return false
            }

            // Save to database
            identityRepository
                .importIdentity(
                    identityHash = import.identityHash,
                    displayName = displayName,
                    destinationHash = import.destinationHash,
                    filePath = import.filePath,
                    keyData = import.keyData,
                ).onSuccess {
                    _uiState.value = IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_imported))
                }.onFailure { e ->
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.identity_save_imported_failed),
                        )
                }
            return true
        }

        /**
         * Entry point for identity export ("Export as File" / "Copy key as text").
         *
         * Emits [IdentityManagerUiState.ExportAuthRequired] carrying `needsPassword`:
         * the screen shows the password dialog for password-protected identities,
         * or runs the device-credential BiometricPrompt for everything else, then
         * calls [continueExport]. Exports are never allowed to run without one of
         * the two auth paths.
         */
        fun requestExport(
            identityHash: String,
            filePath: String,
            asText: Boolean,
        ) {
            viewModelScope.launch {
                try {
                    // v3 (portable password) identities export in their
                    // encrypted state: the device layer peels via the Keystore,
                    // so no identity password is needed — only the
                    // device-credential gate, like unprotected identities.
                    // Legacy v2 identities keep their password dialog: their
                    // password layer is outermost and cannot be peeled.
                    val needsPassword =
                        identityRepository.requiresPassword(identityHash) &&
                            identities.value.find { it.identityHash == identityHash }?.keyEncryptionVersion !=
                            IdentityKeyEncryptor.VERSION_PASSWORD_PORTABLE.toInt()
                    _uiState.value =
                        IdentityManagerUiState.ExportAuthRequired(
                            identityHash = identityHash,
                            filePath = filePath,
                            asText = asText,
                            needsPassword = needsPassword,
                        )
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(R.string.error_unknown),
                        )
                }
            }
        }

        /**
         * Continue an export after the auth gate: the password came from the
         * password dialog, or [password] is null for the device-credential path.
         *
         * For v3 (portable password) identities the stored key is exported in
         * its encrypted state — the portable password blob — with no password
         * prompt: the device layer peels via the Keystore, and the password is
         * only needed to USE or RESTORE the key. The exported artifact is a
         * Columba encrypted key file, not a plaintext RNS identity file.
         *
         * For everything else the cached decrypted key is cleared first so the
         * supplied password is actually verified against the encrypted blob
         * instead of hitting the in-memory cache, then the plaintext key is
         * written through the native protocol as before.
         */
        fun continueExport(
            identityHash: String,
            filePath: String,
            asText: Boolean,
            password: CharArray?,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_exporting))

                    val portable = identityKeyProvider.getPortableEncryptedKeyData(identityHash)
                    val fileData =
                        if (portable.isSuccess) {
                            portable.getOrThrow()
                        } else {
                            identityRepository.clearCachedKey(identityHash)

                            // Decrypt the Keystore-wrapped key, hand it to the native
                            // protocol which just writes it to the user-chosen scratch
                            // path. No plaintext file touches reticulum/identities/.
                            val keyData =
                                identityKeyProvider.getDecryptedKeyData(identityHash, password).getOrElse { error ->
                                    _uiState.value =
                                        IdentityManagerUiState.Error(
                                            if (error is WrongPasswordException) {
                                                UiMessage.Text(R.string.identity_password_wrong)
                                            } else {
                                                UiMessage.Text(
                                                    R.string.identity_decrypt_key_failed,
                                                    listOf(error.message ?: "null"),
                                                )
                                            },
                                        )
                                    return@launch
                                }
                            rnsCore.exportIdentityFile(keyData, filePath)
                        }

                    if (fileData.isEmpty()) {
                        _uiState.value = IdentityManagerUiState.Error(UiMessage.Text(R.string.identity_export_failed))
                        return@launch
                    }

                    if (asText) {
                        _uiState.value = IdentityManagerUiState.ExportTextReady(Base32.encode(fileData))
                    } else {
                        // Create shareable URI
                        identityRepository
                            .exportIdentity(identityHash, fileData)
                            .onSuccess { uri ->
                                _exportedIdentityUri = uri
                                _uiState.value = IdentityManagerUiState.ExportReady(uri)
                            }.onFailure { e ->
                                _uiState.value =
                                    IdentityManagerUiState.Error(
                                        e.toUiMessage(R.string.identity_create_shareable_failed),
                                    )
                            }
                    }
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            e.toUiMessage(
                                if (asText) R.string.identity_export_text_failed else R.string.identity_export_failed,
                            ),
                        )
                }
            }
        }

        /**
         * Continue an encrypted (v3) key-file import after the password
         * dialog: verify the portable blob by unwrapping it, register the
         * identity through the normal import path, then re-protect it with
         * the same password so the imported identity stays password-protected.
         */
        fun continueEncryptedImport(
            portableBlob: ByteArray,
            displayName: String,
            password: CharArray,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_importing))

                    val keyData =
                        try {
                            // 600k PBKDF2 rounds: keep off the main thread.
                            withContext(Dispatchers.IO) {
                                identityKeyProvider.decryptPortableBlob(portableBlob, password)
                            }
                        } catch (_: WrongPasswordException) {
                            _uiState.value =
                                IdentityManagerUiState.Error(UiMessage.Text(R.string.identity_password_wrong))
                            return@launch
                        }

                    val result = rnsCore.importIdentityFile(keyData, displayName)
                    if (result.containsKey("error")) {
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                (result["error"] as? String)?.let { UiMessage.Raw(it) }
                                    ?: UiMessage.Text(R.string.error_unknown),
                            )
                        return@launch
                    }

                    val identityHash = checkNotNull(result["identity_hash"] as? String) { "No identity_hash in result" }

                    if (identities.value.any { it.identityHash == identityHash }) {
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                UiMessage.Text(
                                    R.string.identity_already_exists,
                                    listOf(identities.value.first { it.identityHash == identityHash }.displayName),
                                ),
                            )
                        return@launch
                    }

                    // Re-register the imported plaintext through the repository
                    // (device-layer storage), then re-apply the password layer
                    // so the identity arrives protected, exactly as it was.
                    identityRepository.importIdentity(
                        identityHash = identityHash,
                        displayName = displayName,
                        destinationHash = checkNotNull(result["destination_hash"] as? String),
                        filePath = checkNotNull(result["file_path"] as? String),
                        keyData = keyData,
                    ).onSuccess {
                        // The identity is only as protected as it was on the
                        // exporting device when the password layer is restored;
                        // anything else leaves a private key usable without its
                        // password, so a failed re-protect must not report a
                        // successful import.
                        identityKeyProvider
                            .enablePasswordProtection(identityHash, password)
                            .onSuccess {
                                _uiState.value =
                                    IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_imported))
                            }.onFailure { protectError ->
                                identityRepository.deleteIdentity(identityHash)
                                _uiState.value =
                                    IdentityManagerUiState.Error(
                                        protectError.toUiMessage(R.string.identity_save_imported_failed),
                                    )
                            }
                    }.onFailure { e ->
                        _uiState.value = IdentityManagerUiState.Error(e.toUiMessage(R.string.identity_save_imported_failed))
                    }
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(e.toUiMessage(R.string.identity_import_failed))
                }
            }
        }

        /**
         * Import an identity from a Base32-encoded text string.
         *
         * This is the primary import path for Sideband interoperability.
         * Sideband shares identity keys as Base32 text via Android's share sheet.
         */
        fun importIdentityFromBase32(
            base32Text: String,
            displayName: String,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_importing))

                    // Decode Base32 to raw bytes; a 124-byte file is a
                    // portable encrypted (v3) key exported by this app: its
                    // password is required to verify the blob and derive the
                    // identity hash.
                    val fileData =
                        when (val decoded = decodeImportedKey(base32Text)) {
                            is DecodedImportedKey.Portable -> {
                                _uiState.value =
                                    IdentityManagerUiState.ImportPasswordRequired(decoded.keyFileData, displayName)
                                return@launch
                            }
                            is DecodedImportedKey.Raw -> decoded.keyFileData
                        }

                    // Import via Python service (same path as file import)
                    val result = rnsCore.importIdentityFile(fileData, displayName)
                    if (!registerImportedIdentity(result, displayName)) return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            (e as? IdentityFileInvalidException)?.uiMessage
                                ?: e.toUiMessage(R.string.identity_import_text_failed),
                        )
                }
            }
        }

        /**
         * Whether the identity is password-protected. Used by the password
         * protection dialog to pick between the set form and the change/remove form.
         */
        suspend fun isIdentityPasswordProtected(identityHash: String): Boolean =
            identityRepository.requiresPassword(identityHash)

        /**
         * Enable password protection on an identity.
         */
        fun setPasswordProtection(
            identityHash: String,
            password: CharArray,
        ) {
            viewModelScope.launch {
                try {
                    identityRepository
                        .enablePasswordProtection(identityHash, password)
                        .onSuccess {
                            _uiState.value =
                                IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_password_set_done))
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    if (e is WrongPasswordException) {
                                        UiMessage.Text(R.string.identity_password_wrong)
                                    } else {
                                        e.toUiMessage(R.string.error_unknown)
                                    },
                                )
                        }
                } finally {
                    password.fill(' ')
                }
            }
        }

        /**
         * Change the password on a password-protected identity.
         */
        fun changeProtectionPassword(
            identityHash: String,
            oldPassword: CharArray,
            newPassword: CharArray,
        ) {
            viewModelScope.launch {
                try {
                    identityRepository
                        .changeIdentityPassword(identityHash, oldPassword, newPassword)
                        .onSuccess {
                            _uiState.value =
                                IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_password_changed_done))
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    if (e is WrongPasswordException) {
                                        UiMessage.Text(R.string.identity_password_wrong)
                                    } else {
                                        e.toUiMessage(R.string.error_unknown)
                                    },
                                )
                        }
                } finally {
                    oldPassword.fill(' ')
                    newPassword.fill(' ')
                }
            }
        }

        /**
         * Remove password protection from an identity.
         */
        fun removePasswordProtection(
            identityHash: String,
            oldPassword: CharArray,
        ) {
            viewModelScope.launch {
                try {
                    identityRepository
                        .disablePasswordProtection(identityHash, oldPassword)
                        .onSuccess {
                            _uiState.value =
                                IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_password_removed_done))
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    if (e is WrongPasswordException) {
                                        UiMessage.Text(R.string.identity_password_wrong)
                                    } else {
                                        e.toUiMessage(R.string.error_unknown)
                                    },
                                )
                        }
                } finally {
                    oldPassword.fill(' ')
                }
            }
        }

        /**
         * Import an identity from a Sideband tar.gz backup file.
         *
         * Sideband backups contain `Sideband Backup/primary_identity` which is the
         * raw 64-byte identity file.
         */
        @Suppress("NestedBlockDepth") // tar.gz extraction requires nested stream handling
        fun importIdentityFromBackup(
            fileUri: Uri,
            displayName: String,
        ) {
            viewModelScope.launch {
                try {
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_extracting_backup))

                    // Read and extract identity from tar.gz (I/O off main thread)
                    val fileData =
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(fileUri)?.use { inputStream ->
                                GZIPInputStream(inputStream).use { gzipStream ->
                                    extractIdentityFromTar(gzipStream)
                                }
                            } ?: throw IdentityFileInvalidException(
                                UiMessage.Text(R.string.identity_open_backup_failed),
                            )
                        }

                    if (fileData.size != 64) {
                        throw IdentityFileInvalidException(
                            UiMessage.Text(R.string.identity_invalid_backup_key_size, listOf(fileData.size)),
                        )
                    }

                    // Import via Python service (same path as file import)
                    _uiState.value = IdentityManagerUiState.Loading(UiMessage.Text(R.string.identity_importing))
                    val result = rnsCore.importIdentityFile(fileData, displayName)

                    if (result.containsKey("error")) {
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                (result["error"] as? String)?.let { UiMessage.Raw(it) }
                                    ?: UiMessage.Text(R.string.error_unknown),
                            )
                        return@launch
                    }

                    // Extract identity info
                    val identityHash = checkNotNull(result["identity_hash"] as? String) { "No identity_hash in result" }
                    val destinationHash = checkNotNull(result["destination_hash"] as? String) { "No destination_hash in result" }
                    val resultFilePath = checkNotNull(result["file_path"] as? String) { "No file_path in result" }
                    val keyData =
                        result["key_data"] as? ByteArray

                    // Check if identity already exists
                    val existingIdentity = identities.value.find { it.identityHash == identityHash }
                    if (existingIdentity != null) {
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                UiMessage.Text(
                                    R.string.identity_already_exists,
                                    listOf(existingIdentity.displayName),
                                ),
                            )
                        return@launch
                    }

                    // Save to database
                    identityRepository
                        .importIdentity(
                            identityHash = identityHash,
                            displayName = displayName,
                            destinationHash = destinationHash,
                            filePath = resultFilePath,
                            keyData = keyData,
                        ).onSuccess {
                            _uiState.value =
                                IdentityManagerUiState.Success(
                                    UiMessage.Text(R.string.identity_imported_from_backup),
                                )
                        }.onFailure { e ->
                            _uiState.value =
                                IdentityManagerUiState.Error(
                                    e.toUiMessage(R.string.identity_save_imported_failed),
                                )
                        }
                } catch (e: Exception) {
                    _uiState.value =
                        IdentityManagerUiState.Error(
                            (e as? IdentityFileInvalidException)?.uiMessage
                                ?: e.toUiMessage(R.string.identity_import_backup_failed),
                        )
                }
            }
        }

        /**
         * Extract the primary_identity file from a Sideband tar archive.
         *
         * Sideband backup tars use `arcname="Sideband Backup"`, so the identity
         * file is at path `Sideband Backup/primary_identity`.
         */
        private fun extractIdentityFromTar(inputStream: java.io.InputStream): ByteArray = TarIdentityExtractor.extract(inputStream)

        /**
         * Get statistics for an identity (for the delete confirmation dialog).
         */
        fun getIdentityStats(identityHash: String): IdentityStats {
            // Future: Query conversation/contact/message counts for this identity
            return IdentityStats(
                conversationCount = 0,
                contactCount = 0,
                messageCount = 0,
            )
        }

        /**
         * Save the exported identity file to a user-chosen destination via SAF.
         */
        fun saveExportedIdentityToFile(destinationUri: Uri) {
            val sourceUri = _exportedIdentityUri ?: return
            viewModelScope.launch {
                val copied =
                    try {
                        withContext(Dispatchers.IO) {
                            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                                context.contentResolver.openOutputStream(destinationUri)?.use { output ->
                                    input.copyTo(output)
                                }
                            } != null
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save identity file", e)
                        _uiState.value =
                            IdentityManagerUiState.Error(
                                UiMessage.Text(R.string.identity_save_failed, listOf(e.message ?: "null")),
                            )
                        return@launch
                    }
                if (!copied) {
                    _uiState.value =
                        IdentityManagerUiState.Error(UiMessage.Text(R.string.identity_open_file_failed))
                    return@launch
                }
                _uiState.value =
                    IdentityManagerUiState.Success(UiMessage.Text(R.string.identity_exported))
                _exportedIdentityUri = null
            }
        }

        /**
         * Reset UI state to idle.
         */
        fun resetUiState() {
            _uiState.value = IdentityManagerUiState.Idle
        }

        override fun onCleared() {
            super.onCleared()
            _exportedIdentityUri = null
        }
    }

/**
 * UI state for the Identity Manager screen.
 */
sealed class IdentityManagerUiState {
    object Idle : IdentityManagerUiState()

    data class Loading(
        val message: UiMessage,
    ) : IdentityManagerUiState()

    data class Success(
        val message: UiMessage,
    ) : IdentityManagerUiState()

    data class Error(
        val message: UiMessage,
    ) : IdentityManagerUiState()

    object RequiresRestart : IdentityManagerUiState()

    data class ExportReady(
        val uri: Uri,
    ) : IdentityManagerUiState()

    data class ExportTextReady(
        val base32String: String,
    ) : IdentityManagerUiState()

    /**
     * Export requested but not yet authorized. The screen either shows the
     * password dialog ([needsPassword] = true) or runs the device-credential
     * BiometricPrompt, then calls back into `continueExport`.
     */
    data class ExportAuthRequired(
        val identityHash: String,
        val filePath: String,
        val asText: Boolean,
        val needsPassword: Boolean,
    ) : IdentityManagerUiState()

    /**
     * An imported key file is a portable encrypted (v3) blob: its password is
     * needed to verify the blob and derive the identity hash before it can be
     * registered. The screen shows a password dialog, then calls back into
     * `continueEncryptedImport`.
     */
    data class ImportPasswordRequired(
        val portableBlob: ByteArray,
        val displayName: String,
    ) : IdentityManagerUiState()

    /**
     * The target identity is password-protected and its key is not cached:
     * the password is needed before the active row can be flipped and the
     * service restarted. The screen shows a password dialog, then calls back
     * back into `switchToIdentity` with the password.
     */
    data class SwitchPasswordRequired(
        val identityHash: String,
    ) : IdentityManagerUiState()
}

/**
 * Statistics for an identity (used in delete confirmation).
 */
@androidx.compose.runtime.Immutable
data class IdentityStats(
    val conversationCount: Int,
    val contactCount: Int,
    val messageCount: Int,
)
