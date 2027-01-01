package network.columba.app.service

import network.columba.app.viewmodel.UiMessage

/** Identity, relay, and generation of one retrieval attempt. */
data class SyncAttempt(
    val id: Long,
    val identity: String?,
    val relayHash: String?,
    val manual: Boolean,
)

data class SyncAttemptUpdate(
    val attempt: SyncAttempt,
    val progress: SyncProgress,
    val result: SyncResult? = null,
)

/** Result of a manual sync operation. */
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
