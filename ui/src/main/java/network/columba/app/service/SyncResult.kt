package network.columba.app.service

import network.columba.app.viewmodel.UiMessage

/**
 * Result of a manual sync operation.
 */
sealed class SyncResult {
    /** Sync completed successfully */
    data class Success(
        val messagesReceived: Int,
    ) : SyncResult()

    /** Sync failed with an error */
    data class Error(
        val message: UiMessage,
        val errorCode: Int? = null,
    ) : SyncResult()

    /** No relay is configured */
    data object NoRelay : SyncResult()

    /** Sync timed out */
    data object Timeout : SyncResult()
}
