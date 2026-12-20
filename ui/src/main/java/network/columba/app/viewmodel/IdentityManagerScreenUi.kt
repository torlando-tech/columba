package network.columba.app.viewmodel

import android.net.Uri

// MIGRATED from app/src/main/java/network/columba/app/viewmodel/IdentityManagerViewModel.kt
// plus a distilled identity row (hoist commit): pure UI state consumed by
// IdentityManagerScreen, now :ui-resident. The ViewModel stays :app-resident and
// maps LocalIdentityEntity rows to [ManagedIdentity] at the :app call site.

/**
 * Plain UI row for an identity on the manager screen. Keeps Room
 * ([LocalIdentityEntity]) out of :ui; the :app caller maps entities.
 */
data class ManagedIdentity(
    val identityHash: String,
    val displayName: String,
    val filePath: String,
    val lastUsedTimestamp: Long,
)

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
