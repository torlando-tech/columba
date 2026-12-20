package network.columba.app.viewmodel

// MIGRATED from app/src/main/java/network/columba/app/viewmodel/IdentityUnlockViewModel.kt
// (hoist commit): pure UI state type consumed by IdentityUnlockScreen, now :ui-resident.
// The ViewModel stays :app-resident.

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
