package network.columba.app.migration

import network.columba.app.viewmodel.UiMessage

// MIGRATED from app/src/main/java/network/columba/app/migration/MigrationData.kt
// (hoist commit): pure result/preview types consumed by MigrationScreen, now :ui-resident.
// The migration machinery (crypto, exporter, importer) stays :app-resident.

/**
 * Result of an export operation.
 */
sealed class ExportResult {
    data class Success(
        val identityCount: Int,
        val messageCount: Int,
        val contactCount: Int,
        val announceCount: Int,
        val peerIdentityCount: Int,
        val interfaceCount: Int,
        val customThemeCount: Int,
        val callHistoryCount: Int = 0,
    ) : ExportResult()

    data class Error(
        val message: UiMessage,
        val cause: Throwable? = null,
    ) : ExportResult()
}

/**
 * Result of an import operation.
 */
sealed class ImportResult {
    data class Success(
        val identitiesImported: Int,
        val messagesImported: Int,
        val contactsImported: Int,
        val announcesImported: Int,
        val peerIdentitiesImported: Int,
        val interfacesImported: Int,
        val customThemesImported: Int,
        val callHistoryImported: Int = 0,
        val callHistoryConflictsSkipped: Int = 0,
    ) : ImportResult()

    data class Error(
        val message: UiMessage,
        val cause: Throwable? = null,
    ) : ImportResult()
}

/**
 * Preview of migration data before import.
 */
data class MigrationPreview(
    val version: Int,
    val exportedAt: Long,
    val identityCount: Int,
    val conversationCount: Int,
    val messageCount: Int,
    val contactCount: Int,
    val announceCount: Int,
    val peerIdentityCount: Int,
    val interfaceCount: Int,
    val customThemeCount: Int,
    val callHistoryCount: Int = 0,
    val identityNames: List<String>,
)

