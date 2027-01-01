package network.columba.app.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.stateIn
import network.columba.app.data.repository.CallHistoryRepository
import network.columba.app.repository.AutomaticRelayHealth
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.RelayInfo
import network.columba.app.service.RelayLoadState
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult

private data class NetworkStatusContext(
    val identity: String?,
    val relayState: RelayLoadState,
)

private data class RelayEvidence(
    val health: AutomaticRelayHealth?,
    val preferredRelayHashes: Set<String>,
    val autoSelectEnabled: Boolean,
    val autoRetrieveEnabled: Boolean,
    val retrievalIntervalSeconds: Int,
)

private data class NetworkStatusSnapshot(
    val evidence: RelayEvidence,
    val syncProgress: SyncProgress,
    val networkStatus: NetworkStatus,
)

private sealed interface ManualSyncEvent {
    data class Result(val result: SyncResult) : ManualSyncEvent

    data class Progress(val active: Boolean) : ManualSyncEvent
}

/** Read-only projection of the existing retrieval owner's identity and relay evidence. */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class NetworkStatusViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val propagationNodeManager: PropagationNodeManager,
    private val rnsCore: RnsCore,
    private val callHistoryRepository: CallHistoryRepository,
    private val timeProvider: Clock = Clock.systemUTC(),
) : ViewModel() {
    private val context: Flow<NetworkStatusContext> =
        callHistoryRepository.observeActiveIdentityHash()
            .combine(propagationNodeManager.currentRelayState) { identity, relayState ->
                NetworkStatusContext(identity, relayState)
            }
            .distinctUntilChanged()

    val state: StateFlow<NetworkStatusUiState> =
        context.flatMapLatest { relayContext ->
            val snapshot =
                combine(
                    relayEvidence(relayContext),
                    propagationNodeManager.syncProgress,
                    rnsCore.networkStatus,
                ) { evidence, progress, networkStatus ->
                    NetworkStatusSnapshot(evidence, progress, networkStatus)
                }
            combine(snapshot, manualResults()) { current, manualResult ->
                project(relayContext, current, manualResult)
            }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = NetworkStatusUiState(),
        )

    private fun relayEvidence(context: NetworkStatusContext): Flow<RelayEvidence> {
        val identity = context.identity
        val relayHash = (context.relayState as? RelayLoadState.Loaded)?.relay?.destinationHash
        val healthFlow: Flow<AutomaticRelayHealth?> =
            if (identity == null || relayHash == null) {
                flowOf(null)
            } else {
                settingsRepository.automaticRelayHistoryFlow(identity)
                    .map { history -> history[relayHash] }
                    .onStart { emit(null) }
            }
        return combine(
            healthFlow,
            propagationNodeManager.preferredRelayHashes,
            settingsRepository.autoSelectPropagationNodeFlow,
            settingsRepository.autoRetrieveEnabledFlow,
            settingsRepository.retrievalIntervalSecondsFlow,
        ) { health, preferred, autoSelect, autoRetrieve, interval ->
            RelayEvidence(health, preferred, autoSelect, autoRetrieve, interval)
        }
    }

    /**
     * Manual results are transient evidence. A new retrieval clears the previous result so an
     * older success cannot mask a later automatic failure; each identity/relay context also
     * starts with no manual result.
     */
    private fun manualResults(): Flow<SyncResult?> {
        val events: Flow<ManualSyncEvent> =
            merge(
                propagationNodeManager.manualSyncResult.map { ManualSyncEvent.Result(it) },
                propagationNodeManager.syncProgress.map { progress ->
                    ManualSyncEvent.Progress(
                        progress is SyncProgress.Starting || progress is SyncProgress.InProgress,
                    )
                },
            )
        return events
            .scan<ManualSyncEvent, SyncResult?>(null) { current, event ->
                when (event) {
                    is ManualSyncEvent.Result -> event.result
                    is ManualSyncEvent.Progress -> if (event.active) null else current
                }
            }
            .onStart { emit(null) }
    }

    private data class RelayOutcome(
        val failure: RelayFailure,
        val nextCheckAtMs: Long?,
        val coolingDown: Boolean,
    )

    private fun currentRelay(context: NetworkStatusContext): RelayInfo? =
        (context.relayState as? RelayLoadState.Loaded)?.relay?.takeIf { context.identity != null }

    private fun currentHealth(
        context: NetworkStatusContext,
        evidence: RelayEvidence,
        relay: RelayInfo?,
    ): AutomaticRelayHealth? {
        val relayHash = relay?.destinationHash
        return evidence.health?.takeIf {
            it.identity == context.identity && it.relay == relayHash
        }
    }

    private fun manualFailure(manualResult: SyncResult?): RelayFailure? =
        when (manualResult) {
            is SyncResult.Success -> RelayFailure.NONE
            is SyncResult.Timeout -> RelayFailure.TIMEOUT
            is SyncResult.Error -> relayFailure(manualResult.errorCode)
            SyncResult.NoRelay -> null
            null -> null
        }

    private fun scheduledNextCheck(
        health: AutomaticRelayHealth?,
        useHealthResult: Boolean,
        now: Long,
    ): Long? =
        health?.retryAt?.takeIf {
            useHealthResult &&
                it != Long.MAX_VALUE &&
                it > now &&
                health.reason != "complete" &&
                health.reason != "access_denied"
        }

    private fun isCoolingDown(
        health: AutomaticRelayHealth?,
        useHealthResult: Boolean,
        nextCheckAtMs: Long?,
        now: Long,
    ): Boolean =
        useHealthResult &&
            health != null &&
            health.reason != "complete" &&
            health.reason != "access_denied" &&
            health.paused(now) &&
            nextCheckAtMs != null

    private fun relayOutcome(
        health: AutomaticRelayHealth?,
        manualResult: SyncResult?,
        now: Long,
    ): RelayOutcome {
        val useHealthResult = manualResult == null || manualResult is SyncResult.NoRelay
        val failure =
            if (useHealthResult) {
                health?.let { relayFailure(it.reason) } ?: RelayFailure.NONE
            } else {
                manualFailure(manualResult) ?: RelayFailure.NONE
            }
        val nextCheckAtMs = scheduledNextCheck(health, useHealthResult, now)
        return RelayOutcome(
            failure = failure,
            nextCheckAtMs = nextCheckAtMs,
            coolingDown = isCoolingDown(health, useHealthResult, nextCheckAtMs, now),
        )
    }

    private fun offlineStatus(
        context: NetworkStatusContext,
        evidence: RelayEvidence,
        relay: RelayInfo?,
        health: AutomaticRelayHealth?,
        manualResult: SyncResult?,
        checking: Boolean,
        coolingDown: Boolean,
    ): OfflineMessagesStatus =
        when {
            context.identity == null -> OfflineMessagesStatus.UNKNOWN
            !evidence.autoRetrieveEnabled -> OfflineMessagesStatus.DISABLED
            checking -> OfflineMessagesStatus.CHECKING
            context.relayState is RelayLoadState.Loading -> OfflineMessagesStatus.UNKNOWN
            manualResult is SyncResult.Success -> OfflineMessagesStatus.SUCCESS
            manualResult is SyncResult.Timeout || manualResult is SyncResult.Error ->
                OfflineMessagesStatus.FAILURE
            relay == null ->
                if (evidence.autoSelectEnabled) {
                    OfflineMessagesStatus.WAITING_FOR_CANDIDATE
                } else {
                    OfflineMessagesStatus.NO_CANDIDATE
                }
            health == null -> OfflineMessagesStatus.UNKNOWN
            health.reason == "complete" -> OfflineMessagesStatus.SUCCESS
            coolingDown -> OfflineMessagesStatus.COOLDOWN
            else -> OfflineMessagesStatus.FAILURE
        }

    private fun relaySelection(
        context: NetworkStatusContext,
        evidence: RelayEvidence,
        relay: RelayInfo?,
    ): RelaySelection =
        when {
            context.identity == null || context.relayState is RelayLoadState.Loading ->
                RelaySelection.UNKNOWN
            relay == null ->
                if (evidence.autoSelectEnabled) {
                    RelaySelection.WAITING_FOR_CANDIDATE
                } else {
                    RelaySelection.NONE
                }
            relay.destinationHash in evidence.preferredRelayHashes -> RelaySelection.PREFERRED
            relay.isAutoSelected -> RelaySelection.AUTOMATIC
            else -> RelaySelection.MANUAL
        }

    private fun project(
        context: NetworkStatusContext,
        snapshot: NetworkStatusSnapshot,
        manualResult: SyncResult?,
    ): NetworkStatusUiState {
        val evidence = snapshot.evidence
        val relay = currentRelay(context)
        val health = currentHealth(context, evidence, relay)
        val now = timeProvider.millis()
        val outcome = relayOutcome(health, manualResult, now)
        val checking =
            snapshot.syncProgress is SyncProgress.Starting ||
                snapshot.syncProgress is SyncProgress.InProgress
        val status =
            offlineStatus(
                context = context,
                evidence = evidence,
                relay = relay,
                health = health,
                manualResult = manualResult,
                checking = checking,
                coolingDown = outcome.coolingDown,
            )
        return NetworkStatusUiState(
            readiness = readiness(snapshot.networkStatus),
            relayName = relay?.displayName,
            relaySelection = relaySelection(context, evidence, relay),
            syncProgress = snapshot.syncProgress,
            autoRetrieveEnabled = evidence.autoRetrieveEnabled,
            autoSelectEnabled = evidence.autoSelectEnabled,
            retrievalIntervalSeconds = evidence.retrievalIntervalSeconds,
            lastAttemptAtMs = health?.attempted,
            lastConfirmedAtMs = health?.succeeded,
            nextCheckAtMs = outcome.nextCheckAtMs,
            status = status,
            failure = outcome.failure,
            coolingDown = outcome.coolingDown,
        )
    }

    private fun readiness(status: NetworkStatus): NetworkReadiness =
        when (status) {
            NetworkStatus.INITIALIZING -> NetworkReadiness.INITIALIZING
            NetworkStatus.CONNECTING -> NetworkReadiness.CONNECTING
            NetworkStatus.READY -> NetworkReadiness.READY
            is NetworkStatus.ERROR -> NetworkReadiness.ERROR
            NetworkStatus.SHUTDOWN -> NetworkReadiness.SHUTDOWN
        }

    private fun relayFailure(reason: String): RelayFailure =
        when (reason) {
            "complete" -> RelayFailure.NONE
            "timeout" -> RelayFailure.TIMEOUT
            "access_denied" -> RelayFailure.ACCESS_DENIED
            "identity_missing" -> RelayFailure.IDENTITY_MISSING
            "transfer_failed" -> RelayFailure.TRANSFER_FAILED
            "no_path" -> RelayFailure.NO_PATH
            "no_link" -> RelayFailure.NO_LINK
            else -> RelayFailure.UNKNOWN
        }

    private fun relayFailure(code: Int?): RelayFailure =
        when (code) {
            0xf4 -> RelayFailure.ACCESS_DENIED
            0xf3 -> RelayFailure.IDENTITY_MISSING
            0xf2 -> RelayFailure.TRANSFER_FAILED
            0xf1 -> RelayFailure.NO_LINK
            0xf0 -> RelayFailure.NO_PATH
            9 -> RelayFailure.NO_PATH
            10 -> RelayFailure.NO_LINK
            else -> RelayFailure.UNKNOWN
        }
}
