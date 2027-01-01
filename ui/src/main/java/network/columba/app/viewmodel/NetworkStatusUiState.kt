package network.columba.app.viewmodel

import network.columba.app.service.SyncProgress

enum class NetworkReadiness { UNKNOWN, INITIALIZING, CONNECTING, READY, ERROR, SHUTDOWN }

enum class RelaySelection { UNKNOWN, AUTOMATIC, MANUAL, PREFERRED, WAITING_FOR_CANDIDATE, NONE }

enum class OfflineMessagesStatus {
    UNKNOWN,
    CHECKING,
    SUCCESS,
    WAITING_FOR_CANDIDATE,
    NO_CANDIDATE,
    COOLDOWN,
    DISABLED,
    FAILURE,
}

enum class RelayFailure { NONE, TIMEOUT, ACCESS_DENIED, IDENTITY_MISSING, TRANSFER_FAILED, NO_PATH, NO_LINK, UNKNOWN }

@Suppress("LongParameterList")
data class NetworkStatusUiState(
    val readiness: NetworkReadiness = NetworkReadiness.UNKNOWN,
    val relayName: String? = null,
    val relaySelection: RelaySelection = RelaySelection.UNKNOWN,
    val syncProgress: SyncProgress = SyncProgress.Idle,
    val autoRetrieveEnabled: Boolean? = null,
    val autoSelectEnabled: Boolean? = null,
    val retrievalIntervalSeconds: Int? = null,
    val lastAttemptAtMs: Long? = null,
    val lastConfirmedAtMs: Long? = null,
    val nextCheckAtMs: Long? = null,
    val status: OfflineMessagesStatus = OfflineMessagesStatus.UNKNOWN,
    val failure: RelayFailure = RelayFailure.NONE,
    val coolingDown: Boolean = false,
)
