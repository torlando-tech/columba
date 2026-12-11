package network.columba.app.viewmodel

import android.content.ContentResolver
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import network.columba.app.R
import network.columba.app.data.crypto.IdentityKeyProvider
import network.columba.app.data.crypto.WrongPasswordException as KeyWrongPasswordException
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.migration.ExportResult
import network.columba.app.migration.ImportResult
import network.columba.app.migration.MigrationExporter
import network.columba.app.migration.MigrationImporter
import network.columba.app.migration.MigrationLocalizedException
import network.columba.app.migration.MigrationPreview
import network.columba.app.migration.PasswordRequiredException
import network.columba.app.migration.PreviewWithData
import network.columba.app.migration.WrongPasswordException
import network.columba.app.service.InterfaceConfigManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

private const val TAG = "MigrationVM"

/**
 * ViewModel for the Migration screen.
 * Handles data export and import for app migration.
 */
@HiltViewModel
class MigrationViewModel
    @Inject
    constructor(
        private val migrationExporter: MigrationExporter,
        private val migrationImporter: MigrationImporter,
        private val interfaceConfigManager: InterfaceConfigManager,
        private val identityKeyProvider: IdentityKeyProvider,
        private val identityRepository: IdentityRepository,
    ) : ViewModel() {
        /**
         * UI state for the Migration screen.
         */
        private val _uiState = MutableStateFlow<MigrationUiState>(MigrationUiState.Idle)
        val uiState: StateFlow<MigrationUiState> = _uiState.asStateFlow()

        /**
         * Export progress (0.0 to 1.0).
         */
        private val _exportProgress = MutableStateFlow(0f)
        val exportProgress: StateFlow<Float> = _exportProgress.asStateFlow()

        /**
         * Import progress (0.0 to 1.0).
         */
        private val _importProgress = MutableStateFlow(0f)

        /** In-flight identity-password submission; blocks competing restarts. */
        private var unlockJob: Job? = null
        val importProgress: StateFlow<Float> = _importProgress.asStateFlow()

        /**
         * Export preview data.
         */
        private val _exportPreview = MutableStateFlow<ExportResult?>(null)
        val exportPreview: StateFlow<ExportResult?> = _exportPreview.asStateFlow()

        /**
         * Import preview data.
         */
        private val _importPreview = MutableStateFlow<MigrationPreview?>(null)
        val importPreview: StateFlow<MigrationPreview?> = _importPreview.asStateFlow()

        /**
         * URI of the exported file for sharing.
         */
        private val _exportedFileUri = MutableStateFlow<Uri?>(null)
        val exportedFileUri: StateFlow<Uri?> = _exportedFileUri.asStateFlow()

        /**
         * Whether to include file/image attachments in export.
         */
        private val _includeAttachments = MutableStateFlow(true)
        val includeAttachments: StateFlow<Boolean> = _includeAttachments.asStateFlow()

        /**
         * Pending import URI that requires a password.
         */
        private val _pendingImportUri = MutableStateFlow<Uri?>(null)
        val pendingImportUri: StateFlow<Uri?> = _pendingImportUri.asStateFlow()

        /**
         * Cached staged bundle file from preview (a local plaintext ZIP in
         * the app cache), reused during import to avoid redundant key
         * derivation, decryption, and content-resolver reads.
         */
        private var cachedImportFile: File? = null

        /**
         * The currently in-flight preview job. A new preview cancels it so a
         * slow, superseded preview cannot race the latest one.
         */
        private var previewJob: Job? = null

        /** Monotonic counter: the import for the newest preview wins, even if an older preview finished last. */
        private var importSequence = 0L

        init {
            // Remove staged import bundles left behind by a cancelled preview
            // or a crash. The importer owns the cache directory; in unit
            // tests this is a no-op on the mock.
            migrationImporter.cleanupStagedImports()
            loadExportPreview()
        }

        /**
         * Load a preview of what will be exported.
         */
        fun loadExportPreview() {
            viewModelScope.launch {
                val result = migrationExporter.getExportPreview()
                _exportPreview.value = result
            }
        }

        /**
         * Set whether to include file/image attachments in export.
         */
        fun setIncludeAttachments(include: Boolean) {
            _includeAttachments.value = include
        }

        /**
         * Export all app data to a migration file.
         */
        fun exportData(password: String) {
            viewModelScope.launch {
                try {
                    Log.i(TAG, "Starting export...")
                    _uiState.value = MigrationUiState.Exporting
                    _exportProgress.value = 0f

                    val result =
                        migrationExporter.exportData(
                            password = password,
                            onProgress = { progress -> _exportProgress.value = progress },
                            includeAttachments = _includeAttachments.value,
                        )

                    result.fold(
                        onSuccess = { uri ->
                            Log.i(TAG, "Export completed: $uri")
                            _exportedFileUri.value = uri
                            _uiState.value = MigrationUiState.ExportComplete(uri)
                        },
                        onFailure = { error ->
                            Log.e(TAG, "Export failed", error)
                            _uiState.value =
                                MigrationUiState.Error(
                                    UiMessage.Text(R.string.migration_export_failed, listOf(error.message ?: "null")),
                                )
                        },
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Export failed with exception", e)
                    _uiState.value = MigrationUiState.Error(UiMessage.Text(R.string.migration_export_failed, listOf(e.message ?: "null")))
                }
            }
        }

        /**
         * Preview a migration file before importing.
         *
         * Each preview runs in a tracked job: starting a new preview cancels
         * the in-flight one so a slow, superseded preview cannot race the
         * latest. A sequence counter additionally guards the install, so even
         * if an older preview were still alive it could not overwrite the
         * newer preview's staged file or UI state. The replaced staged file is
         * deleted so a superseded plaintext ZIP is not left orphaned in cache.
         */
        fun previewImport(
            uri: Uri,
            password: String? = null,
        ) {
            previewJob?.cancel()
            val sequence = ++importSequence
            previewJob =
                viewModelScope.launch {
                    try {
                        Log.i(TAG, "Previewing import: $uri")
                        _uiState.value = MigrationUiState.Loading(UiMessage.Text(R.string.migration_reading_file))

                        // Check if file is encrypted and we don't have a password yet
                        if (password == null && !awaitEncryptionCheck(uri, sequence)) {
                            return@launch
                        }

                        val result = migrationImporter.previewMigration(uri, password)
                        if (sequence != importSequence) {
                            // A newer preview superseded this one; discard the
                            // stale result and its staged file.
                            result.onSuccess { it.file.delete() }
                            return@launch
                        }

                        result.fold(
                            onSuccess = { installPreview(it, uri, password) },
                            onFailure = { error -> handlePreviewError(error, uri) },
                        )
                    } catch (e: WrongPasswordException) {
                        if (sequence != importSequence) return@launch
                        Log.w(TAG, "Wrong password for encrypted export", e)
                        _uiState.value = MigrationUiState.WrongPassword(uri)
                    } catch (e: PasswordRequiredException) {
                        if (sequence != importSequence) return@launch
                        Log.d(TAG, "Password required for encrypted export", e)
                        _pendingImportUri.value = uri
                        _uiState.value = MigrationUiState.PasswordRequired(uri)
                    } catch (e: MigrationLocalizedException) {
                        if (sequence != importSequence) return@launch
                        Log.e(TAG, "Preview failed", e)
                        _uiState.value = MigrationUiState.Error(e.uiMessage)
                    } catch (e: Exception) {
                        if (sequence != importSequence) return@launch
                        Log.e(TAG, "Preview failed with exception", e)
                        _uiState.value =
                            MigrationUiState.Error(
                                UiMessage.Text(R.string.migration_could_not_read_file, listOf(e.message ?: "null")),
                            )
                    }
                }
        }

        /**
         * Runs the "is this file encrypted?" check when no password was
         * supplied. Returns `true` to proceed to preview; returns `false` after
         * updating state when a password is required or the file is unreadable.
         */
        private suspend fun awaitEncryptionCheck(uri: Uri, sequence: Long): Boolean {
            val encryptedResult = migrationImporter.isEncryptedExport(uri)
            return encryptedResult.fold(
                onSuccess = { isEncrypted ->
                    if (sequence != importSequence) {
                        // A newer preview superseded this one; do not update
                        // state (e.g. a stale password prompt for the old URI).
                        false
                    } else if (isEncrypted) {
                        Log.i(TAG, "File is encrypted, requesting password")
                        _pendingImportUri.value = uri
                        _uiState.value = MigrationUiState.PasswordRequired(uri)
                        false
                    } else {
                        true
                    }
                },
                onFailure = { error ->
                    if (sequence != importSequence) return false
                    _uiState.value =
                        MigrationUiState.Error(
                            (error as? MigrationLocalizedException)?.uiMessage
                                ?: UiMessage.Text(R.string.migration_could_not_read_file, listOf(error.message ?: "null")),
                        )
                    false
                },
            )
        }

        /**
         * Installs a successful preview, replacing (and deleting) any previous
         * staged file so a superseded plaintext ZIP is not left in cache.
         */
        private fun installPreview(
            previewWithData: PreviewWithData,
            uri: Uri,
            password: String?,
        ) {
            Log.i(TAG, "Preview loaded: ${previewWithData.preview.identityCount} identities")
            cachedImportFile?.let { prev ->
                if (prev != previewWithData.file) prev.delete()
            }
            cachedImportFile = previewWithData.file
            _importPreview.value = previewWithData.preview
            _pendingImportUri.value = null
            _uiState.value = MigrationUiState.ImportPreview(previewWithData.preview, uri, password)
        }

        /** Maps a preview failure to the matching UI state. */
        private fun handlePreviewError(
            error: Throwable,
            uri: Uri,
        ) {
            Log.e(TAG, "Preview failed", error)
            when (error) {
                is WrongPasswordException -> {
                    _uiState.value = MigrationUiState.WrongPassword(uri)
                }
                is PasswordRequiredException -> {
                    _pendingImportUri.value = uri
                    _uiState.value = MigrationUiState.PasswordRequired(uri)
                }
                is MigrationLocalizedException -> {
                    _uiState.value = MigrationUiState.Error(error.uiMessage)
                }
                else -> {
                    _uiState.value =
                        MigrationUiState.Error(
                            UiMessage.Text(R.string.migration_could_not_read_file, listOf(error.message ?: "null")),
                        )
                }
            }
        }

        /**
         * Import data from a migration file.
         */
        fun importData(
            uri: Uri,
            password: String? = null,
        ) {
            viewModelScope.launch {
                try {
                    Log.i(TAG, "Starting import from: $uri")
                    _uiState.value = MigrationUiState.Importing
                    _importProgress.value = 0f

                    val cachedFile = cachedImportFile
                    cachedImportFile = null
                    val result =
                        try {
                            migrationImporter.importData(
                                uri = uri,
                                password = password,
                                cachedZipFile = cachedFile,
                                onProgress = { progress -> _importProgress.value = progress },
                            )
                        } finally {
                            // The preview's staged file is owned by this
                            // ViewModel (the importer only deletes files it
                            // created). Delete it now that the import is done.
                            cachedFile?.delete()
                        }

                    when (result) {
                        is ImportResult.Success -> {
                            Log.i(
                                TAG,
                                "Import completed: ${result.identitiesImported} identities, " +
                                    "${result.messagesImported} messages",
                            )

                            // The import flipped the active row to the
                            // exported active identity. If that identity is
                            // password-protected and its key is not
                            // decryptable yet, the service restart below
                            // would refuse: ask for the identity's password
                            // first so the import finishes with the service
                            // actually running the imported identity.
                            val activeHash = identityRepository.getActiveIdentitySync()?.identityHash
                            val needsUnlock =
                                activeHash != null &&
                                    identityKeyProvider.getDecryptedKeyData(activeHash).isFailure &&
                                    try {
                                        identityKeyProvider.requiresPassword(activeHash)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        // Fail closed: an unreadable protection
                                        // flag counts as protected, so the
                                        // wizard asks for the password.
                                        Log.e(TAG, "Reading identity protection failed", e)
                                        true
                                    }

                            if (activeHash != null && needsUnlock) {
                                Log.i(
                                    TAG,
                                    "Imported active identity requires password unlock before restart",
                                )
                                _uiState.value = MigrationUiState.IdentityPasswordRequired(result, activeHash)
                            } else {
                                // Show restarting dialog while service restarts
                                _uiState.value = MigrationUiState.RestartingService(result)
                                restartAfterImport(result)
                            }
                        }
                        is ImportResult.Error -> {
                            Log.e(TAG, "Import failed: ${result.message}")
                            _uiState.value = MigrationUiState.Error(result.message)
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Import failed with exception", e)
                    _uiState.value = MigrationUiState.Error(UiMessage.Text(R.string.migration_import_failed, listOf(e.message ?: "null")))
                }
            }
        }

        /**
         * Called after the SAF save dialog is launched so the UI state resets
         * and won't re-trigger the dialog on configuration changes.
         */
        fun onExportSaveDialogLaunched() {
            _uiState.value = MigrationUiState.Idle
        }

        /**
         * Save the exported file to a user-chosen destination via SAF.
         */
        fun saveExportToFile(
            contentResolver: ContentResolver,
            destinationUri: Uri,
        ) {
            val sourceUri = _exportedFileUri.value ?: return
            viewModelScope.launch {
                val copied =
                    try {
                        withContext(Dispatchers.IO) {
                            contentResolver.openInputStream(sourceUri)?.use { input ->
                                contentResolver.openOutputStream(destinationUri)?.use { output ->
                                    input.copyTo(output)
                                }
                            } != null
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to save export file", e)
                        _uiState.value =
                            MigrationUiState.Error(
                                UiMessage.Text(R.string.migration_save_export_failed, listOf(e.message ?: "null")),
                            )
                        return@launch
                    }
                if (!copied) {
                    _uiState.value =
                        MigrationUiState.Error(UiMessage.Text(R.string.migration_could_not_open_export_file))
                    return@launch
                }
                _uiState.value = MigrationUiState.ExportSaved
                cleanupExportFiles()
            }
        }

        /**
         * Submit the imported identity's password: verify it by decrypting
         * the stored key (which caches the key for the service), then
         * restart so the wizard finishes with the imported identity online.
         */
        fun submitIdentityPassword(password: CharArray) {
            val state = _uiState.value as? MigrationUiState.IdentityPasswordRequired ?: return
            // One submission at a time: a second tap while the key check runs
            // would queue a competing service restart after this one.
            if (unlockJob?.isActive == true) return
            unlockJob =
                viewModelScope.launch {
                    identityKeyProvider
                        .getDecryptedKeyData(state.identityHash, password)
                        .onFailure { e ->
                            Log.w(TAG, "Identity password rejected after import", e)
                            _uiState.value =
                                if (e is KeyWrongPasswordException) {
                                    state.copy(
                                        isWrongPassword = true,
                                        wrongPasswordAttempt = state.wrongPasswordAttempt + 1,
                                    )
                                } else {
                                    MigrationUiState.Error(UiMessage.Text(R.string.iface_apply_failed))
                                }
                        }
                        .onSuccess {
                            _uiState.value = MigrationUiState.RestartingService(state.result)
                            restartAfterImport(state.result)
                        }
                }
        }

        /**
         * Password dialog dismissed without answering: the imported
         * identity stays locked, so the restart cannot load it. Surface the
         * unlock requirement instead of a fake completion.
         */
        fun onIdentityPasswordDismissed() {
            val state = _uiState.value as? MigrationUiState.IdentityPasswordRequired ?: return
            _uiState.value =
                MigrationUiState.Error(UiMessage.Text(R.string.iface_apply_requires_unlock))
            Log.w(TAG, "Identity password dismissed; imported identity ${state.identityHash} stays locked")
        }

        /**
         * Restart the service to load imported data. Dismiss the
         * RestartingService modal at Step 9 (RNS ready) instead of waiting
         * for Step 12 — Step 10's batch peer-identity restoration runs for
         * MINUTES on a fresh import (just ingested N identities + their peer
         * graphs), and Torlando hit the spinner-forever bug while testing
         * data import. Same fix pattern as Manage Interfaces Apply
         * (32e6549f) and identity-switch (7dab6d68).
         */
        private suspend fun restartAfterImport(result: ImportResult.Success) {
            Log.i(TAG, "Restarting service after import...")
            withContext(Dispatchers.IO) {
                interfaceConfigManager.applyInterfaceChanges(
                    onServiceReady = {
                        Log.i(TAG, "Service ready (Step 9) - dismissing migration restart modal")
                        _uiState.value = MigrationUiState.ImportComplete(result)
                    },
                )
            }.onSuccess {
                Log.i(TAG, "Service restart fully complete (Step 12)")
                // Defense-in-depth: re-assert ImportComplete in case
                // onServiceReady didn't fire (shouldn't happen on the
                // success path).
                _uiState.value = MigrationUiState.ImportComplete(result)
            }.onFailure { e ->
                Log.e(TAG, "Service restart failed", e)
                // The import succeeded but the restart did not: the active
                // identity's key is not decryptable. Marking complete would
                // leave the database pointing at an identity the service
                // never loaded — surface the failure so the user can unlock
                // instead.
                _uiState.value = MigrationUiState.Error(
                    (e as? UiMessageException)?.uiMessage
                        ?: UiMessage.Text(R.string.iface_apply_failed),
                )
            }
        }

        /**
         * Reset state to idle.
         */
        fun resetState() {
            _uiState.value = MigrationUiState.Idle
            _exportProgress.value = 0f
            _importProgress.value = 0f
            _importPreview.value = null
            _pendingImportUri.value = null
            clearCachedImportFile()
        }

        /**
         * Clean up exported files.
         */
        fun cleanupExportFiles() {
            migrationExporter.cleanupExportFiles()
            _exportedFileUri.value = null
        }

        override fun onCleared() {
            super.onCleared()
            cleanupExportFiles()
            clearCachedImportFile()
        }

        private fun clearCachedImportFile() {
            cachedImportFile?.delete()
            cachedImportFile = null
        }
    }

/**
 * UI state for the Migration screen.
 */
sealed class MigrationUiState {
    data object Idle : MigrationUiState()

    data class Loading(
        val message: UiMessage,
    ) : MigrationUiState()

    data object Exporting : MigrationUiState()

    data class ExportComplete(
        val fileUri: Uri,
    ) : MigrationUiState()

    data object ExportSaved : MigrationUiState()

    data class ImportPreview(
        val preview: MigrationPreview,
        val fileUri: Uri,
        val password: String? = null,
    ) : MigrationUiState() {
        override fun toString(): String = "ImportPreview(preview=$preview, fileUri=$fileUri, password=${if (password != null) "<redacted>" else "null"})"
    }

    data class PasswordRequired(
        val fileUri: Uri,
    ) : MigrationUiState()

    data class WrongPassword(
        val fileUri: Uri,
    ) : MigrationUiState()

    data object Importing : MigrationUiState()

    data class RestartingService(
        val result: ImportResult.Success,
    ) : MigrationUiState()

    /**
     * The imported backup's active identity is password-protected and its
     * key is not decryptable yet: collect the identity password before the
     * service restart so the wizard finishes with the identity online.
     */
    data class IdentityPasswordRequired(
        val result: ImportResult.Success,
        val identityHash: String,
        val isWrongPassword: Boolean = false,
        val wrongPasswordAttempt: Int = 0,
    ) : MigrationUiState()

    data class ImportComplete(
        val result: ImportResult.Success,
    ) : MigrationUiState()

    data class Error(
        val message: UiMessage,
    ) : MigrationUiState()
}
