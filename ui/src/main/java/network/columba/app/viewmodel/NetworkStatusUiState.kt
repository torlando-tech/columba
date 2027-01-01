package network.columba.app.viewmodel

import network.columba.app.data.model.InterfaceType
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

enum class NetworkIndicatorState { UNKNOWN, STARTING, CONNECTING, ONLINE, LORA_ONLY, OFFLINE }

/** Derive the app-bar indicator from readiness and live interface evidence. */
fun networkIndicatorState(
    readiness: NetworkReadiness,
    interfaces: InterfaceManagementState,
): NetworkIndicatorState =
    when (readiness) {
        NetworkReadiness.UNKNOWN -> NetworkIndicatorState.UNKNOWN
        NetworkReadiness.INITIALIZING -> NetworkIndicatorState.STARTING
        NetworkReadiness.CONNECTING -> NetworkIndicatorState.CONNECTING
        NetworkReadiness.ERROR, NetworkReadiness.SHUTDOWN -> NetworkIndicatorState.OFFLINE
        NetworkReadiness.READY -> {
            val liveNames = interfaces.transportInterfaces.mapTo(mutableSetOf()) { it.name }
            val savedTypes = interfaces.interfaces.associate { it.name to InterfaceType.fromName(it.type) }
            val onlineTypes =
                buildSet<InterfaceType> {
                    interfaces.transportInterfaces.filter { it.isOnline }.forEach { info ->
                        val type = transportInterfaceType(info, savedTypes)
                        if (!isDisconnectedTcpClient(type, info.canSend)) {
                            type.takeUnless { it == InterfaceType.SHARED_INSTANCE }?.let(::add)
                        }
                    }
                    interfaces.interfaces.filter { entity ->
                        entity.enabled && entity.name !in liveNames &&
                            interfaces.interfaceOnlineStatus[entity.name] == true
                    }.forEach { entity ->
                        InterfaceType.fromName(entity.type)
                            .takeUnless { it == InterfaceType.SHARED_INSTANCE }
                            ?.let(::add)
                    }
                }
            when {
                onlineTypes.isEmpty() && interfaces.isLoading -> NetworkIndicatorState.UNKNOWN
                onlineTypes.isEmpty() -> NetworkIndicatorState.OFFLINE
                onlineTypes.all { it == InterfaceType.RNODE } -> NetworkIndicatorState.LORA_ONLY
                else -> NetworkIndicatorState.ONLINE
            }
        }
    }

internal fun isDisconnectedTcpClient(
    type: InterfaceType,
    canSend: Boolean?,
): Boolean = type == InterfaceType.TCP_CLIENT && canSend == false

private fun transportInterfaceType(
    info: TransportInterfaceInfo,
    savedTypes: Map<String, InterfaceType>,
): InterfaceType {
    val reportedType = InterfaceType.fromName(info.type)
    return if (reportedType == InterfaceType.UNKNOWN) {
        savedTypes[info.name] ?: reportedType
    } else {
        reportedType
    }
}
