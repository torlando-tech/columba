package network.columba.app.service

/**
 * Progress of sync operation for UI updates.
 */
sealed class SyncProgress {
    data object Idle : SyncProgress()

    data object Starting : SyncProgress()

    data class InProgress(
        val stateName: String,
        val progress: Float,
    ) : SyncProgress()

    data object Complete : SyncProgress()
}
