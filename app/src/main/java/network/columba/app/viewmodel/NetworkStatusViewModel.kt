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
import network.columba.app.service.SyncAttempt
import network.columba.app.service.SyncAttemptUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult

private data class NetworkStatusContext(
    val identity: String?,
    val relayState: RelayLoadState,
)

private fun NetworkStatusContext.sameAttemptOwnership(other: NetworkStatusContext): Boolean {
    val loaded = relayState as? RelayLoadState.Loaded
    val otherLoaded = other.relayState as? RelayLoadState.Loaded
    return identity == other.identity &&
        loaded?.relay?.destinationHash == otherLoaded?.relay?.destinationHash &&
        loaded?.ownerIdentityHash == otherLoaded?.ownerIdentityHash &&
        (relayState is RelayLoadState.Loading) ==
        (other.relayState is RelayLoadState.Loading)
}

private fun NetworkStatusContext.ownedRelay(): RelayInfo? {
    val loaded = relayState as? RelayLoadState.Loaded ?: return null
    return loaded.relay?.takeIf { identity != null && loaded.ownerIdentityHash == identity }
}

private fun NetworkStatusContext.hasRelayOwnershipMismatch(): Boolean {
    val loaded = relayState as? RelayLoadState.Loaded ?: return false
    val relay = loaded.relay ?: return false
    return relay.destinationHash.isNotEmpty() && loaded.ownerIdentityHash != identity
}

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
    val attemptResult: SyncResult?,
    val nextScheduledCheckAtMs: Long?,
)

private data class ManualProjection(
    val context: NetworkStatusContext? = null,
    val progress: SyncProgress = SyncProgress.Idle,
    val result: SyncResult? = null,
)

private sealed interface ManualProjectionEvent {
    data class Context(val value: NetworkStatusContext) : ManualProjectionEvent

    data class Update(val value: SyncAttemptUpdate) : ManualProjectionEvent
}

private data class ManualProjectionInput(
    val context: NetworkStatusContext,
    val update: SyncAttemptUpdate?,
)

private data class ManualProjectionState(
    val projection: ManualProjection = ManualProjection(),
    val generation: Long = 0L,
    val latestAttemptId: Long? = null,
    val attemptGenerations: Map<Long, Long> = emptyMap(),
)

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

    private val manualProjection: StateFlow<ManualProjection> =
        combine(
            context,
            propagationNodeManager.syncAttemptUpdates,
        ) { currentContext, update -> ManualProjectionInput(currentContext, update) }
            .scan(ManualProjectionState()) { state, input ->
                val contextState =
                    if (state.projection.context?.sameAttemptOwnership(input.context) == true) {
                        state
                    } else {
                        reduceManualProjectionEvent(
                            state,
                            ManualProjectionEvent.Context(input.context),
                        )
                    }
                input.update?.let { update ->
                    reduceManualProjectionEvent(
                        contextState,
                        ManualProjectionEvent.Update(update),
                    )
                } ?: contextState
            }.map { it.projection }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = ManualProjection(),
            )

    val state: StateFlow<NetworkStatusUiState> =
        context.flatMapLatest { relayContext ->
            combine(
                relayEvidence(relayContext),
                manualProjection,
                rnsCore.networkStatus,
                propagationNodeManager.nextScheduledRetrievalAtMs,
            ) { evidence, manual, networkStatus, nextScheduledCheck ->
                val currentManual =
                    manual.takeIf { it.context?.sameAttemptOwnership(relayContext) == true }
                NetworkStatusSnapshot(
                    evidence = evidence,
                    syncProgress = currentManual?.progress ?: SyncProgress.Idle,
                    networkStatus = networkStatus,
                    attemptResult = currentManual?.result,
                    nextScheduledCheckAtMs = nextScheduledCheck,
                )
            }.map { snapshot -> project(relayContext, snapshot) }
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = NetworkStatusUiState(),
        )

    private fun relayEvidence(context: NetworkStatusContext): Flow<RelayEvidence> {
        val identity = context.identity
        val relayHash = context.ownedRelay()?.destinationHash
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
            propagationNodeManager.effectivePreferredRelayHashes,
            settingsRepository.autoSelectPropagationNodeFlow,
            settingsRepository.autoRetrieveEnabledFlow,
            settingsRepository.retrievalIntervalSecondsFlow,
        ) { health, preferred, autoSelect, autoRetrieve, interval ->
            RelayEvidence(health, preferred, autoSelect, autoRetrieve, interval)
        }
    }

    private fun reduceManualProjectionEvent(
        state: ManualProjectionState,
        event: ManualProjectionEvent,
    ): ManualProjectionState {
        return when (event) {
            is ManualProjectionEvent.Context ->
                ManualProjectionState(
                    projection = ManualProjection(context = event.value),
                    generation = state.generation + 1,
                    attemptGenerations = state.attemptGenerations,
                )

            is ManualProjectionEvent.Update -> {
                val currentContext = state.projection.context
                if (currentContext == null || currentContext.relayState !is RelayLoadState.Loaded) {
                    return state
                }
                val attempt = event.value.attempt
                val matches = attemptMatches(currentContext, attempt)
                val previousGeneration = state.attemptGenerations[attempt.id]
                val accepted = isAttemptAccepted(state, attempt, matches, previousGeneration)
                val attemptGenerations =
                    updatedAttemptGenerations(state, attempt, matches, previousGeneration)
                if (!accepted) {
                    // Fallback reuses the attempt id with a new relay hash. A rejected
                    // candidate update must still end the previous relay's active progress.
                    val candidateChanged =
                        attempt.id == state.latestAttemptId &&
                            !matches &&
                            state.projection.progress.isActive()
                    state.copy(
                        projection =
                            if (candidateChanged) {
                                state.projection.copy(progress = SyncProgress.Idle, result = null)
                            } else {
                                state.projection
                            },
                        attemptGenerations = attemptGenerations,
                    )
                } else {
                    val active = event.value.progress.isActive()
                    state.copy(
                        projection =
                            state.projection.copy(
                                progress = event.value.progress,
                                result =
                                    when {
                                        event.value.result != null -> event.value.result
                                        active -> null
                                        else -> state.projection.result
                                    },
                            ),
                        latestAttemptId = attempt.id,
                        attemptGenerations = attemptGenerations,
                    )
                }
            }
        }
    }

    private fun isAttemptAccepted(
        state: ManualProjectionState,
        attempt: SyncAttempt,
        matches: Boolean,
        previousGeneration: Long?,
    ): Boolean =
        matches &&
            when {
                previousGeneration == null -> true
                previousGeneration != state.generation -> false
                else -> state.latestAttemptId == attempt.id
            }

    private fun updatedAttemptGenerations(
        state: ManualProjectionState,
        attempt: SyncAttempt,
        matches: Boolean,
        previousGeneration: Long?,
    ): Map<Long, Long> =
        when {
            previousGeneration == null && matches ->
                state.attemptGenerations.mapValues { (id, generation) ->
                    if (generation == state.generation && id != attempt.id) -1L else generation
                } + (attempt.id to state.generation)
            previousGeneration == null -> state.attemptGenerations + (attempt.id to -1L)
            else -> state.attemptGenerations
        }

    private fun attemptMatches(
        context: NetworkStatusContext,
        attempt: SyncAttempt,
    ): Boolean {
        val relay = context.ownedRelay() ?: return false
        return context.identity == attempt.identity &&
            relay.destinationHash == attempt.relayHash
    }

    private fun SyncProgress.isActive(): Boolean =
        this is SyncProgress.Starting || this is SyncProgress.InProgress

    private data class RelayOutcome(
        val failure: RelayFailure,
        val nextCheckAtMs: Long?,
        val coolingDown: Boolean,
    )

    private fun currentRelay(context: NetworkStatusContext): RelayInfo? = context.ownedRelay()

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

    private fun attemptFailure(attemptResult: SyncResult?): RelayFailure? =
        when (attemptResult) {
            is SyncResult.Success -> RelayFailure.NONE
            is SyncResult.Timeout -> RelayFailure.TIMEOUT
            is SyncResult.Error -> relayFailure(attemptResult.errorCode)
            SyncResult.NoRelay -> null
            null -> null
        }

    private fun schedulerNextCheck(
        scheduledAtMs: Long?,
        enabled: Boolean,
        now: Long,
    ): Long? = scheduledAtMs?.takeIf { enabled && it > now }

    private fun isCoolingDown(
        health: AutomaticRelayHealth?,
        preserveCooldown: Boolean,
        now: Long,
    ): Boolean =
        preserveCooldown &&
            health != null &&
            health.reason != "complete" &&
            health.reason != "access_denied" &&
            health.paused(now)

    private fun relayOutcome(
        health: AutomaticRelayHealth?,
        attemptResult: SyncResult?,
        scheduledAtMs: Long?,
        autoRetrieveEnabled: Boolean,
        now: Long,
        checking: Boolean,
    ): RelayOutcome {
        val useHealthResult = attemptResult == null || attemptResult is SyncResult.NoRelay
        val resultFailure = attemptFailure(attemptResult)
        val failure =
            if (useHealthResult) {
                health?.let { relayFailure(it.reason) } ?: RelayFailure.NONE
            } else {
                resultFailure ?: RelayFailure.NONE
            }
        val nextCheckAtMs =
            if (checking) null else schedulerNextCheck(scheduledAtMs, autoRetrieveEnabled, now)
        val preserveCooldown =
            attemptResult !is SyncResult.Success && resultFailure != RelayFailure.ACCESS_DENIED
        return RelayOutcome(
            failure = failure,
            nextCheckAtMs = nextCheckAtMs,
            coolingDown = !checking && isCoolingDown(health, preserveCooldown, now),
        )
    }

    private fun offlineStatus(
        context: NetworkStatusContext,
        evidence: RelayEvidence,
        relay: RelayInfo?,
        health: AutomaticRelayHealth?,
        attemptResult: SyncResult?,
        checking: Boolean,
        coolingDown: Boolean,
    ): OfflineMessagesStatus =
        when {
            context.identity == null || context.hasRelayOwnershipMismatch() -> OfflineMessagesStatus.UNKNOWN
            checking -> OfflineMessagesStatus.CHECKING
            context.relayState is RelayLoadState.Loading -> OfflineMessagesStatus.UNKNOWN
            attemptResult is SyncResult.Success -> OfflineMessagesStatus.SUCCESS
            attemptResult is SyncResult.Timeout || attemptResult is SyncResult.Error ->
                OfflineMessagesStatus.FAILURE
            !evidence.autoRetrieveEnabled -> OfflineMessagesStatus.DISABLED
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
            context.identity == null || context.hasRelayOwnershipMismatch() ||
                context.relayState is RelayLoadState.Loading ->
                RelaySelection.UNKNOWN
            relay == null ->
                if (evidence.autoSelectEnabled) {
                    RelaySelection.WAITING_FOR_CANDIDATE
                } else {
                    RelaySelection.NONE
                }
            !relay.isAutoSelected -> RelaySelection.MANUAL
            relay.destinationHash in evidence.preferredRelayHashes -> RelaySelection.PREFERRED
            else -> RelaySelection.AUTOMATIC
        }

    private fun project(
        context: NetworkStatusContext,
        snapshot: NetworkStatusSnapshot,
    ): NetworkStatusUiState {
        val evidence = snapshot.evidence
        val relay = currentRelay(context)
        val health = currentHealth(context, evidence, relay)
        val now = timeProvider.millis()
        val attemptResult = snapshot.attemptResult
        val checking = snapshot.syncProgress.isActive()
        val outcome =
            relayOutcome(
                health = health,
                attemptResult = attemptResult,
                scheduledAtMs = snapshot.nextScheduledCheckAtMs,
                autoRetrieveEnabled = evidence.autoRetrieveEnabled,
                now = now,
                checking = checking,
            )
        val status =
            offlineStatus(
                context = context,
                evidence = evidence,
                relay = relay,
                health = health,
                attemptResult = attemptResult,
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
