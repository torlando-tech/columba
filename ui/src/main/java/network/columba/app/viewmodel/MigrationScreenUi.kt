package network.columba.app.viewmodel

import android.net.Uri
import network.columba.app.migration.ImportResult
import network.columba.app.migration.MigrationPreview

// MIGRATED from app/src/main/java/network/columba/app/viewmodel/MigrationViewModel.kt
// (hoist commit): pure UI state type consumed by MigrationScreen, now :ui-resident.
// The ViewModel stays :app-resident.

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
