package network.columba.app.service

import android.util.Log
import network.columba.app.R
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.PreferredPropagationNodeEntity
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.PreferredPropagationNodeRepository
import network.columba.app.di.ApplicationScope
import network.columba.app.di.DefaultDispatcher
import network.columba.app.repository.AutomaticRelayHealth
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.util.AppDataParser
import network.columba.app.rns.api.util.VersionComparator
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.rns.host.manager.PreferredNode
import network.columba.app.rns.host.manager.PreferredNodePolicy
import network.columba.app.rns.host.manager.PropagationNodeSelection
import network.columba.app.service.manager.InterfaceTransportObserver
import network.columba.app.telemetry.MemoryDiagnosticCounter
import network.columba.app.telemetry.MemoryDiagnostics
import network.columba.app.util.HexUtils.toHexString
import network.columba.app.domain.util.HexCodec
import network.columba.app.domain.scheduling.ExpiryDeadlineWorker
import network.columba.app.domain.scheduling.ExpiryScheduleState
import network.columba.app.domain.scheduling.WakeupGate
import network.columba.app.domain.scheduling.WALL_CLOCK_RECHECK_BOUND_MS
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.toUiMessage
import java.time.Clock
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton


/**
 * Represents the loading state of the relay configuration.
 * Used to distinguish between "not yet loaded from DB" and "loaded, no relay configured".
 */
sealed class RelayLoadState {
    /** Relay state is being loaded from database */
    data object Loading : RelayLoadState()

    /** Relay state has been loaded from database */
    data class Loaded(
        val relay: RelayInfo?,
        val ownerIdentityHash: String? = null,
    ) : RelayLoadState()
}

/**
 * Manages propagation node (relay) selection for LXMF message delivery.
 *
 * Auto-selection is one-shot: "pick the best relay when asked, then stop."
 * This eliminates the feedback loop category by design — no continuous observer
 * means no Room invalidation loop (COLUMBA-3).
 *
 * Users can also manually select a specific propagation node, which
 * disables auto-selection until they re-enable it.
 */
@Singleton
@Suppress("TooManyFunctions") // Relay lifecycle inherently needs many operations
class PropagationNodeManager
    @Inject
    @Suppress("LongParameterList") // Hilt DI: one injected collaborator per parameter; time-based logic is clock-injected for testability.
    constructor(
        private val settingsRepository: SettingsRepository,
        private val contactRepository: ContactRepository,
        private val announceRepository: AnnounceRepository,
        private val rnsCore: RnsCore,
        private val rnsLxmf: RnsLxmf,
        private val preferredPropagationNodeRepository: PreferredPropagationNodeRepository,
        private val transportObserver: InterfaceTransportObserver,
        @ApplicationScope private val scope: CoroutineScope,
        @DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher,
        private val timeProvider: Clock = Clock.systemUTC(),
    ) {
        companion object {
            private const val TAG = "PropagationNodeManager"
        }

        /** Epoch millis now, via the injectable clock (defaults to real time). */
        private fun nowMs(): Long = timeProvider.millis()

        /**
         * Build RelayInfo from a contact entity and auto-select setting.
         * Enriches with announce data if available.
         */
        private suspend fun buildRelayInfo(
            contact: ContactEntity?,
            isAutoSelect: Boolean,
        ): RelayInfo? {
            if (contact == null) return null
            val announce = announceRepository.getAnnounce(contact.destinationHash)
            return RelayInfo(
                destinationHash = contact.destinationHash,
                displayName =
                    announce?.peerName
                        ?: contact.customNickname
                        ?: contact.destinationHash.take(12),
                // -1 = unknown
                hops = announce?.hops ?: -1,
                isAutoSelected = isAutoSelect,
                lastSeenTimestamp =
                    announce?.lastSeenTimestamp
                        ?: contact.lastInteractionTimestamp,
            )
        }

        /**
         * Current relay state with loading indicator.
         * Starts as Loading, transitions to Loaded once database query completes.
         * This allows distinguishing "loading" from "no relay configured".
         */
        val currentRelayState: StateFlow<RelayLoadState> =
            contactRepository
                .getMyRelayFlow()
                .combine(settingsRepository.autoSelectPropagationNodeFlow) { contact, isAutoSelect ->
                    RelayLoadState.Loaded(
                        relay = buildRelayInfo(contact, isAutoSelect),
                        ownerIdentityHash = contact?.identityHash,
                    )
                }.stateIn(scope, SharingStarted.WhileSubscribed(5000L), RelayLoadState.Loading)

        /**
         * Current relay derived from database (single source of truth).
         * Automatically stays in sync with database changes.
         * Returns null if loading or no relay configured.
         */
        val currentRelay: StateFlow<RelayInfo?> =
            currentRelayState
                .map { state -> (state as? RelayLoadState.Loaded)?.relay }
                .stateIn(scope, SharingStarted.WhileSubscribed(5000L), null)

        /**
         * Set of destination hashes currently in the preferred propagation-nodes list.
         * Used by the Node Details screen to show "In priority list" vs "Add to priority
         * list" for a relay, so the add affordance reflects the live list state.
         *
         * Built with the lazy [flow] builder so that `observeOrdered()` is only invoked when
         * the flow is actually collected (by the Node Details screen), not at manager
         * construction. An eager `stateIn` — or even an eagerly-built pipeline — would call
         * `observeOrdered()` while constructing the manager, which breaks unit tests that
         * build the manager with a minimal repository mock.
         */
        val preferredRelayHashes: Flow<Set<String>> = flow {
            preferredPropagationNodeRepository
                .observeOrdered()
                .map { nodes -> nodes.map { it.destinationHash }.toSet() }
                .collect { emit(it) }
        }

        /** Enabled candidates used by the effective relay-selection policy. */
        val effectivePreferredRelayHashes: Flow<Set<String>> = flow {
            preferredPropagationNodeRepository
                .observeEnabled()
                .map { nodes -> nodes.map { it.destinationHash }.toSet() }
                .collect { emit(it) }
        }

        private val _isSyncing = MutableStateFlow(false)
        val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

        private val routerMutex = Mutex()
        @Volatile private var retrievalJob: Job? = null

        private val _lastSyncTimestamp = MutableStateFlow<Long?>(null)
        val lastSyncTimestamp: StateFlow<Long?> = _lastSyncTimestamp.asStateFlow()

        /** The periodic scheduler's actual next deadline, never a health cooldown expiry. */
        private val _nextScheduledRetrievalAtMs = MutableStateFlow<Long?>(null)
        val nextScheduledRetrievalAtMs: StateFlow<Long?> = _nextScheduledRetrievalAtMs.asStateFlow()
        private val periodicSyncGeneration = AtomicLong()

        // Emits results only for manually triggered syncs (not periodic syncs)
        private val _manualSyncResult = MutableSharedFlow<SyncResult>()
        val manualSyncResult: SharedFlow<SyncResult> = _manualSyncResult.asSharedFlow()

        // Attempt-scoped progress and results for projections that can change relay/identity.
        private val _syncAttemptUpdates = MutableStateFlow<SyncAttemptUpdate?>(null)
        val syncAttemptUpdates: StateFlow<SyncAttemptUpdate?> = _syncAttemptUpdates.asStateFlow()
        private val syncAttemptIds = AtomicLong()

        // Sync progress for UI updates (loading spinner, status page)
        private val _syncProgress = MutableStateFlow<SyncProgress>(SyncProgress.Idle)
        val syncProgress: StateFlow<SyncProgress> = _syncProgress.asStateFlow()

        private val syncTimeoutMs = 5 * 60 * 1000L

        /**
         * How long a preferred relay that LXMF just reported unreachable (no path / no link /
         * failed) stays excluded from the selection policy before it is tried again. This is
         * the loop-avoidance: a down relay is not retried every sync cycle, but is re-attempted
         * once per cooldown (self-healing) — and immediately if a sync to it later succeeds
         * ([clearRelayFailure]).
         */
        private val unreachableCooldownMs = 10 * 60 * 1000L

        private var syncJob: Job? = null
        private var settingsObserverJob: Job? = null

        private var relayObserverJob: Job? = null

        private var preferredObserverJob: Job? = null

        // The startup auto-select one-shot. Captured so stop() cancels it — it has
        // suspension points (getAutoSelectPropagationNode / count / currentRelayState.first)
        // where a stale instance could otherwise outlive the manager and fire on the next
        // test's cleared mocks.
        private var startupSelectJob: Job? = null

        // Serializes relay/preferred-list selection mutations and autonomous commits so a
        // stale reconciliation can never overwrite a newer user choice after its read phase.
        private val relaySelectionMutex = Mutex()

        // True while the preferred-list writer is authoritative (the enabled list was
        // non-empty). Used to detect the non-empty → empty transition: when the user
        // removes the last preferred node, the writer must actively re-resolve to the
        // legacy nearest relay rather than leaving the (now removed) node active — the
        // startup one-shot already ran and the periodic auto-select only fires when
        // currentRelay is null, so without this the removed node would stay selected.
        private var preferredListActive = false

        /**
         * The operations to re-drive automatically once the writer fails over to a *different*
         * relay after a relay-unreachable failure. Each entry is the relay it failed on
         * (so a stale retry — where the failed relay is re-selected — is dropped rather than
         * re-driven against the relay that just failed) paired with a closure that re-runs the
         * failed action: a sync re-runs [triggerSync], a propagation-method send re-drives its
         * captured message.
         *
         * A *queue*, not a single slot: if two propagation sends fail (or a send and a sync
         * fail) before the replacement relay is pushed, both retries must survive — a single
         * slot would let the second failure overwrite the first, and only the last would ever
         * be re-driven. [observeRelayChanges] drains this on a relay change: every entry whose
         * failed relay is no longer active is re-driven, and entries whose failed relay came
         * back are dropped. Bounded: each relay is excluded by the 10-minute cooldown, so a
         * failing action walks the list at most once rather than hammering a dead relay.
         *
         * Synchronized because a `recordUnreachableOn` DB write emits on the preferred-list
         * observer, which can drive [firePendingRelayRetryIfDue] from another coroutine before
         * the recording coroutine resumes — so entries can be added and drained concurrently.
         * Guarded by [retryQueueLock] (a dedicated lock, since add and drain happen on
         * different coroutines).
         */
        private val retryQueueLock = Any()
        private val pendingRelayRetries = mutableListOf<Pair<String, suspend () -> Unit>>()

        init {
            MemoryDiagnostics.registerCounter(MemoryDiagnosticCounter.PENDING_RELAY_RETRIES) {
                synchronized(retryQueueLock) { pendingRelayRetries.size }
            }
        }

        /**
         * Recheck token for the preferred-list writer. The writer's `combine(enabled,
         * transport, recheck)` re-evaluates when the saved list, the transport, OR this token
         * changes. A relay marked unreachable (and thus skipped) recovers when its failure's
         * cooldown elapses — but that writes nothing to the DB, so neither the list nor the
         * transport changes and the writer would never re-evaluate, leaving the user on a
         * lower-priority relay forever. [schedulePreferredRelayRecheck] bumps this token
         * (a new value each time, so [distinctUntilChanged] lets it through) exactly when the
         * soonest-excluded relay's cooldown is about to expire; the writer then re-evaluates
         * with the current list + transport and re-picks the recovered relay.
         *
         * [kotlinx.coroutines.flow.MutableStateFlow] (not a SharedFlow) so [combine] receives
         * an initial value at subscription and the writer emits its first triple immediately.
         */
        private val preferredRelayRecheck = MutableStateFlow(0L)

        private var recheckJob: Job? = null

        /**
         * Initialize the manager - start observing database for relay changes.
         * Call this when the Reticulum service becomes ready.
         */
        fun start() {
            // Guard against multiple starts - jobs are already running
            if (relayObserverJob != null) {
                Log.d(TAG, "PropagationNodeManager already started, skipping")
                return
            }
            Log.d(TAG, "Starting PropagationNodeManager")

            // Debug: Log nodeType distribution on startup
            scope.launch {
                try {
                    val nodeTypeCounts = announceRepository.getNodeTypeCounts()
                    Log.i(TAG, "📊 Database nodeType distribution:")
                    nodeTypeCounts.forEach { (nodeType, count) ->
                        Log.i(TAG, "   $nodeType: $count")
                    }
                    val propagationCount = nodeTypeCounts.find { it.first == "PROPAGATION_NODE" }?.second ?: 0
                    if (propagationCount == 0) {
                        Log.w(TAG, "⚠️ No PROPAGATION_NODE entries in database! Relay modal will be empty.")
                        Log.w(TAG, "   This is expected if no LXMF propagation nodes have announced with aspect 'lxmf.propagation'")
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error getting nodeType counts", e)
                }
            }

            // Load last sync timestamp
            scope.launch {
                _lastSyncTimestamp.value = settingsRepository.getLastSyncTimestamp()
            }

            // Observe relay changes from database and sync to Python layer
            relayObserverJob =
                scope.launch {
                    observeRelayChanges()
                }

            // Restart the timer on re-enable and on a new ready service, not only on interval changes.
            settingsObserverJob = scope.launch {
                combine(
                    settingsRepository.retrievalIntervalSecondsFlow,
                    settingsRepository.autoRetrieveEnabledFlow,
                    rnsCore.networkStatus,
                ) { interval, enabled, status -> interval to (enabled && status is NetworkStatus.READY) }
                    .distinctUntilChanged()
                    .collect { (interval, ready) ->
                        cancelPeriodicSync()
                        if (rnsCore.networkStatus.value !is NetworkStatus.READY) retrievalJob?.cancel()
                        if (ready) startPeriodicSync(interval)
                    }
            }

            // Observe preferred-node list + transport, resolving the active relay (Ticket 03).
            // Active only when the list is non-empty; empty list leaves legacy auto in charge.
            preferredObserverJob =
                scope.launch {
                    observePreferredNodes()
                }

            // One-shot auto-select on startup (legacy path). Skipped when the preferred list
            // is non-empty — the writer above owns relay selection in ordered mode, so this
            // would fight it. Empty list = legacy mode, reconciled against propagation-node
            // eligibility (keep an eligible relay, replace an ineligible one, clear if none).
            startupSelectJob =
                scope.launch {
                    val isAutoSelect = settingsRepository.getAutoSelectPropagationNode()
                    val listEmpty = preferredPropagationNodeRepository.count() == 0
                    if (isAutoSelect && listEmpty) {
                        reconcileLegacyAutoSelection()
                    }
                }
        }

        /**
         * Observe relay changes from database and sync to Python layer.
         * This is the reactive replacement for restoreLastRelay().
         */
        private suspend fun observeRelayChanges() {
            // Use distinctUntilChanged to only update Python when relay actually changes
            currentRelay
                .map { it?.destinationHash }
                .distinctUntilChanged()
                .collect { destinationHash ->
                    if (!syncRelayToPython(destinationHash)) return@collect
                    // Once the new relay is active in the Python layer, re-drive the operation
                    // that failed against the previous (now-unreachable) relay, if there is
                    // one pending. No-op when the relay did not change away from the failed
                    // relay or no retry is pending.
                    firePendingRelayRetryIfDue(destinationHash)
                }
        }

        /**
         * Sync relay to Python with retry logic.
         * Python may not be initialized when PropagationNodeManager starts early,
         * so we retry with backoff until successful.
         */
        private suspend fun syncRelayToPython(destinationHash: String?): Boolean {
            val maxRetries = 10
            val baseDelayMs = 500L

            for (attempt in 1..maxRetries) {
                val result = routerMutex.withLock {
                    if (currentRelayHashFromDb() != destinationHash) return false
                    rnsLxmf.setOutboundPropagationNode(destinationHash?.let { HexCodec.decodeChunkedPadded(it) })
                }

                if (result.isSuccess) {
                    if (destinationHash != null) {
                        Log.i(TAG, "Python layer synced with relay: $destinationHash")
                    } else {
                        Log.i(TAG, "Python layer cleared - no relay configured")
                    }
                    return true
                }

                val error = result.exceptionOrNull()?.message ?: "Unknown error"
                if (attempt < maxRetries) {
                    val delayMs = baseDelayMs * attempt
                    Log.w(TAG, "Failed to sync relay to Python (attempt $attempt/$maxRetries): $error. Retrying in ${delayMs}ms...")
                    kotlinx.coroutines.delay(delayMs.coerceAtLeast(baseDelayMs))
                } else {
                    Log.e(TAG, "Failed to sync relay to Python after $maxRetries attempts: $error")
                }
            }
            return false
        }

        /**
         * Record the unreachable relay for a *sync* failure and register a retry of that sync
         * to be re-driven once the writer fails over to a different relay.
         *
         * The retry is registered only when the failure would actually be recorded (the active
         * relay is in the preferred list), so a non-preferred/legacy relay neither records nor
         * retries. The retry re-runs [triggerSync] silently — the user already saw the manual
         * sync's failure toast (if any); the auto-retry should not surface a second toast. The
         * retry fires only when the active relay has changed away from the one that failed
         * (see [firePendingRelayRetryIfDue]).
         */
        private suspend fun recordSyncFailureAndScheduleRetry(activeHash: String, state: PropagationState) {
            // Only retry (and only record) for an *unreachable* relay failure — a generic
            // "failed" that is not a no-path/no-link condition is not a reason to fail over.
            if (!PropagationFailureReason.isUnreachable(state)) return
            if (!preferredPropagationNodeRepository.contains(activeHash)) return
            // Register the retry *before* the DB write: recordUnreachableOn's write can emit on
            // the preferred-list observer and drive firePendingRelayRetryIfDue from another
            // coroutine before this one resumes, so the action must already be queued. Build the
            // suspend lambda outside the critical section, then enqueue it.
            val retry: suspend () -> Unit = { triggerSync(silent = true) }
            synchronized(retryQueueLock) {
                pendingRelayRetries.add(activeHash to retry)
            }
            recordUnreachableOn(activeHash, state)
        }

        /**
         * Record [state] as an unreachable failure on [destinationHash]. Shared by the sync
         * terminals (which key off the captured relay) and [reportRelayUnreachable] (which
         * keys off whatever relay the caller — a send or a sync — was using). No-op when the
         * relay is not in the preferred list.
         */
        private suspend fun recordUnreachableOn(destinationHash: String, state: PropagationState) {
            if (!PropagationFailureReason.isUnreachable(state)) return
            if (!preferredPropagationNodeRepository.contains(destinationHash)) return
            val reason = PropagationFailureReason.explanation(state)
            Log.i(TAG, "Recording unreachable relay $destinationHash: ${reason.storageToken()} (code ${state.state})")
            preferredPropagationNodeRepository.recordFailure(
                destinationHash = destinationHash,
                code = state.state,
                explanation = reason.storageToken(),
                timestamp = nowMs(),
            )
        }

        /**
         * Clear a preferred relay's recorded failure after a successful sync to it, so it is
         * re-eligible for selection immediately rather than waiting out the cooldown. No-op for
         * a non-preferred relay.
         *
         * @param destinationHash The relay that started the (now-completed) sync, captured by the
         *   caller before the sync gate opened — so a mid-sync relay switch or a concurrent sync
         *   can't redirect the clear to a different relay.
         */
        private suspend fun clearRelayFailureOnSuccess(destinationHash: String?) {
            val activeHash = destinationHash ?: return
            if (!preferredPropagationNodeRepository.contains(activeHash)) return
            Log.d(TAG, "Clearing recorded failure for recovered relay $activeHash")
            preferredPropagationNodeRepository.clearFailure(activeHash)
        }

        /**
         * Mark the active relay unreachable (recording *why*) and register [retryAction] to be
         * re-driven automatically once the writer fails over to a *different* relay.
         *
         * This is the single entry point for "an operation against the active relay failed
         * because the relay is unreachable, so record the failure, fail over, and retry the
         * operation on the next relay." Both a propagation-method *send* failure (surfaced via
         * the delivery-status callback) and a *sync* failure route here. The DB write drives the
         * immediate failover (the writer re-evaluates on the live `observeOrdered` emission and
         * skips the now-unreachable relay); [retryAction] is fired by [observeRelayChanges] the
         * first time the active relay becomes a relay other than the one that failed.
         *
         * [retryAction] is a closure that re-runs the failed action against whatever relay is
         * active at fire time — a sync re-runs [triggerSync], a send re-drives its captured
         * message. It is enqueued (not replaced) so multiple failed operations survive until the
         * relay changes, and fired only when the active relay actually changed away from the
         * relay each failed against, so a retry never re-runs against the very relay that just
         * failed.
         *
         * [destinationHash] is the relay the operation was actually using. It is required for a
         * *send* because a send must NOT be attributed to the captured relay — that variable
         * is sync-specific and lingers from the last sync, so after "sync on A, switch to B,
         * send on B fails" it would wrongly blame A. The send path passes the relay it was
         * routing through (the active relay at failure time); a null falls back to the current
         * relay. No-op (no record, no retry) when there is no relay or it is not in the
         * preferred list — a legacy auto-selected relay has no preferred row to record on.
         */
        suspend fun reportRelayUnreachable(
            state: PropagationState,
            retryAction: suspend () -> Unit,
            destinationHash: String? = null,
        ) {
            // A send is attributed to the relay it was routing through (the caller's
            // destinationHash, else the current relay) — never to the stale sync variable.
            val activeHash = destinationHash ?: currentRelay.value?.destinationHash ?: return
            // Only fail over (and only record) for an *unreachable* relay failure.
            if (!PropagationFailureReason.isUnreachable(state)) return
            if (!preferredPropagationNodeRepository.contains(activeHash)) return
            // Enqueue the retry *before* the DB write: recordUnreachableOn's write can emit on
            // the preferred-list observer and drive firePendingRelayRetryIfDue from another
            // coroutine before this one resumes, so the action must already be queued (and it
            // must not displace any earlier failure's retry — this is a queue).
            synchronized(retryQueueLock) {
                pendingRelayRetries.add(activeHash to retryAction)
            }
            recordUnreachableOn(activeHash, state)
            Log.i(
                TAG,
                "Relay $activeHash unreachable (${state.stateName}); scheduling retry of the failed action on the next relay",
            )
        }

        /**
         * Re-drive the queued retries whose failed relay is no longer the active one. Called
         * from [observeRelayChanges] after a relay change. For each pending entry, if the
         * relay it failed on is no longer active, re-drive it; if the same (recovered) relay
         * came back, drop the entry rather than re-driving against the relay that just failed.
         * A transient null is the *middle* of a failover: setAsMyRelay(clearOther = true)
         * clears the old relay before setting the new one, so currentRelay emits null between
         * the failed relay and the replacement — hold the queue through the null; the real
         * next relay arrives right after and fires them.
         */
        private fun firePendingRelayRetryIfDue(newRelayHash: String?) {
            // Hold through a transient null (mid-failover); nothing to fire yet.
            if (newRelayHash == null) return
            // Snapshot + clear under the lock so a concurrent add (a new failure recorded while
            // we drain) is not lost: it stays queued for the next relay change.
            val toFire: List<Pair<String, suspend () -> Unit>>
            synchronized(retryQueueLock) {
                toFire = pendingRelayRetries.filter { (failedHash, _) -> failedHash != newRelayHash }
                pendingRelayRetries.removeAll { (failedHash, _) -> failedHash != newRelayHash }
            }
            toFire.forEach { (failedHash, action) ->
                Log.i(TAG, "Relay changed to $newRelayHash (was $failedHash) — retrying the previously failed action")
                scope.launch {
                    try {
                        action()
                    } catch (e: Exception) {
                        Log.w(TAG, "Pending relay retry failed: ${e.message}", e)
                    }
                }
            }
        }

        /**
         * Stop the manager.
         */
        fun stop() {
            Log.d(TAG, "Stopping PropagationNodeManager")
            relayObserverJob?.cancel()
            preferredObserverJob?.cancel()
            recheckJob?.cancel()
            recheckJob = null
            cancelPeriodicSync()
            settingsObserverJob?.cancel()
            retrievalJob?.cancel()
            startupSelectJob?.cancel()
            relayObserverJob = null
            preferredObserverJob = null
            syncJob = null
            settingsObserverJob = null
            retrievalJob = null
            startupSelectJob = null
            // Drop any pending retries so a stale operation is not re-driven after a stop.
            synchronized(retryQueueLock) {
                pendingRelayRetries.clear()
            }
        }

        /**
         * Preferred-list writer. Combines the ordered preferred-node list with the device's
         * current transport and runs the pure [PreferredNodePolicy] ladder. When the policy
         * resolves to a list node, the contact is ensured to exist and marked as the active
         * relay (`isMyRelay`); when it falls through to [PropagationNodeSelection.LegacyAuto],
         * the existing automatic selection policy is used.
         *
         * This is the *only* thing that decides who `isMyRelay` points to when the preferred
         * list is non-empty. The rest of the pipeline (`currentRelay` →
         * `observeRelayChanges` → `syncRelayToPython`) is reused unchanged. When the list is
         * empty the writer stays idle and the legacy startup one-shot + periodic auto-select
         * keep full ownership, exactly as before.
         *
         * The `distinctUntilChanged` on the resolved hash means a transport blip that
         * resolves back to the same node does not re-push `setOutboundPropagationNode`.
         */
        private suspend fun observePreferredNodes() {
            preferredPropagationNodeRepository
                .observeEnabled()
                .combine(transportObserver.currentTransport) { enabled, transport -> enabled to transport }
                // Dedupe on the (list, transport) pair so a redundant re-emission of an
                // unchanged pair does not re-run the policy.
                .distinctUntilChanged()
                // The recheck token is the third source, combined AFTER the dedup on purpose:
                // a token bump (a recovered relay's cooldown about to expire) re-emits the
                // current pair even though the list and transport have not changed, which
                // forces a re-evaluation that the dedup above would otherwise swallow.
                .combine(preferredRelayRecheck) { enabledTransport, _ -> enabledTransport }
                .collect { (enabled, transport) ->
                    if (enabled.isEmpty()) {
                        // Empty list = legacy mode: the startup one-shot + periodic
                        // auto-select own the relay. But if the list *just* became empty
                        // (the user removed the last preferred node), actively re-resolve
                        // to the legacy nearest eligible relay now — otherwise the node that
                        // was active under ordered mode would stay selected, because the
                        // startup one-shot already ran and the periodic auto-select only
                        // fires when currentRelay is null. If no eligible replacement exists,
                        // clear the removed relay rather than leaving it active.
                        recheckJob?.cancel()
                        recheckJob = null
                        if (preferredListActive) {
                            Log.i(TAG, "Preferred list emptied — re-resolving to legacy auto-select")
                            resolveLegacyAfterPreferredListEmptied()
                        }
                        preferredListActive = false
                        return@collect
                    }
                    preferredListActive = true
                    // Exclude preferred relays LXMF recently reported unreachable (no path / no
                    // link / failed) so a down relay fails over to the next in the list. The
                    // set is derived purely from each node's most-recent recorded failure that
                    // is still inside the cooldown window — no new network activity.
                    val now = nowMs()
                    val excluded =
                        enabled.filter {
                            preferredPropagationNodeRepository.isCurrentlyUnreachable(it, now, unreachableCooldownMs)
                        }
                    val unreachableHashes = excluded.map { it.destinationHash }.toSet()
                    if (unreachableHashes.isNotEmpty()) {
                        Log.i(TAG, "Preferred relay(s) currently unreachable, failing over: $unreachableHashes")
                    }
                    // A relay that recovers only when its failure's cooldown ages out writes
                    // nothing to the DB, so the combine above would never re-fire and the user
                    // would stay on a lower-priority relay forever. Schedule a re-evaluation for
                    // the moment the soonest-excluded relay's cooldown expires.
                    schedulePreferredRelayRecheck(now, excluded)
                    val identity = contactRepository.activeIdentityHash() ?: return@collect
                    val selection = PreferredNodePolicy.resolve(
                        enabled.map { it.toPreferredNode() },
                        transport,
                        unreachableHashes + deletedPreferredHashes(identity, enabled),
                    )
                    when (selection) {
                        is PropagationNodeSelection.FromList -> applyPreferredRelay(identity, selection.destinationHash) {
                            // A deletion can finish while this observer waits for the selection lock.
                            selection.destinationHash !in deletedPreferredHashes(identity, enabled)
                        }
                        // Non-empty list but nothing matched the transport (or all are
                        // unreachable) → legacy nearest. Pass the excluded set through so the
                        // automatic fallback can't immediately re-pick the relay we just
                        // marked unreachable (that would bypass the cooldown).
                        PropagationNodeSelection.LegacyAuto -> selectBestRelay()
                    }
                }
        }

        /**
         * Schedule a single writer recheck for when the soonest-excluded preferred relay's
         * failure cooldown is about to expire, so a recovered relay is retried. The writer's
         * [observePreferredNodes] combine re-fires only when the list, transport, or the
         * recheck token changes; a failure aging out changes none of the first two (no DB
         * write), so without this the user stays on a lower-priority relay indefinitely.
         *
         * Cancels any in-flight schedule first, so only the soonest pending expiry is kept.
         * No-op when nothing is currently excluded (nothing to retry).
         */
        private fun schedulePreferredRelayRecheck(nowMs: Long, excluded: List<PreferredPropagationNodeEntity>) {
            recheckJob?.cancel()
            recheckJob = null
            // Re-eligible one millisecond past the (half-open) cooldown window, matching
            // [PreferredPropagationNodeRepository.isCurrentlyUnreachable]'s `0..cooldown` test.
            val soonestExpiry =
                excluded
                    .mapNotNull { it.lastFailureAt }
                    .minOrNull()
                    ?.let { it + unreachableCooldownMs + 1L }
                    ?: return
            val delayMs = soonestExpiry - nowMs
            if (delayMs <= 0L) {
                return // already at/past expiry — the current evaluation already handled it
            }
            recheckJob =
                scope.launch {
                    kotlinx.coroutines.delay(delayMs)
                    // A new token value each time so the writer's distinctUntilChanged lets the
                    // re-evaluation through.
                    preferredRelayRecheck.value = soonestExpiry
                }
        }

        /** Map a stored preferred node to the policy's view (enum-restriction by name). */
        private fun PreferredPropagationNodeEntity.toPreferredNode(): PreferredNode =
            PreferredNode(
                destinationHash = destinationHash,
                restriction = networkRestriction.toNetworkRestriction(),
            )

        /** Contact creation and assignment share the same identity and Room transaction. */
        private suspend fun applyPreferredRelay(
            identity: String,
            destinationHash: String,
            canCommit: suspend () -> Boolean,
        ) {
            try {
                relaySelectionMutex.withLock {
                    val expected = currentRelayHashFromDb()
                    val node = preferredPropagationNodeRepository.findByHash(destinationHash)
                    val key = announceRepository.getAnnounce(destinationHash)?.publicKey
                        ?: node?.publicKey?.let { HexCodec.decodeChunkedPadded(it) }
                    if (!canCommit()) return@withLock
                    contactRepository.commitPreferredRelay(identity, expected, destinationHash, key, node?.displayName)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "Could not apply preferred relay", e)
            }
        }

        /**
         * One-shot: query DB for the best eligible relay and set it.
         * Called on startup, when user enables auto-select, or after relay deletion.
         *
         * Autonomous selection is restricted to announce appData carrying the LXMF 1.3.0+
         * `lxmd` metadata contract. Exclusions are applied first, then eligibility is filtered,
         * then health, freshness and known hops determine the winner. When no eligible candidate remains, no
         * relay is written.
         *
         * @param excludeHashes Optional hashes to exclude (e.g., just-deleted relay, or the
         *   relays the preferred-list writer just marked unreachable). The automatic
         *   fallback must not re-pick a relay that is currently excluded.
         * @return The destination hash written as relay, or null when none was selected.
         */
        private suspend fun selectBestRelay(
            excludeHashes: Set<String> = emptySet(),
            canCommitSelection: suspend () -> Boolean = { true },
        ): String? {
            val identity = contactRepository.activeIdentityHash() ?: return null
            val expected = currentRelayHashFromDb()
            val excluded = automaticExclusions(excludeHashes) ?: return null
            val history = settingsRepository.automaticRelayHistory(identity)
            return bestCandidate(excludeHashes + excluded, history)?.let { candidate ->
                commitCandidate(identity, expected, candidate) {
                    canCommitSelection() && automaticExclusions(excludeHashes) == excluded
                }
            }
        }

        private suspend fun deletedPreferredHashes(
            identity: String,
            enabled: List<PreferredPropagationNodeEntity>,
        ): Set<String> {
            if (enabled.isEmpty()) return emptySet()
            val deleted = settingsRepository.deletedPreferredRelays(identity)
            return enabled.filter { "${it.id}:${it.destinationHash}" in deleted }.map { it.destinationHash }.toSet()
        }

        private fun preferredSelection(
            enabled: List<PreferredPropagationNodeEntity>,
            excluded: Set<String>,
        ): PropagationNodeSelection {
            val now = nowMs()
            val unreachable = enabled.filter {
                preferredPropagationNodeRepository.isCurrentlyUnreachable(it, now, unreachableCooldownMs)
            }.map { it.destinationHash }.toSet()
            return PreferredNodePolicy.resolve(
                enabled.map { it.toPreferredNode() },
                transportObserver.currentTransport.value,
                unreachable + excluded,
            )
        }

        // Null means manual or preferred selection owns the router. When the preferred
        // policy falls back, none of the transport-incompatible or cooling nodes may
        // re-enter through the announce list.
        private suspend fun automaticExclusions(excluded: Set<String> = emptySet()): Set<String>? {
            if (!settingsRepository.getAutoSelectPropagationNode()) return null
            val enabled = preferredPropagationNodeRepository.observeEnabled().first()
            val identity = contactRepository.activeIdentityHash() ?: return null
            val deleted = deletedPreferredHashes(identity, enabled)
            return when (preferredSelection(enabled, excluded + deleted)) {
                is PropagationNodeSelection.FromList -> null
                PropagationNodeSelection.LegacyAuto -> enabled.map { it.destinationHash }.toSet()
            }
        }

        private suspend fun bestCandidate(
            excluded: Set<String>,
            history: Map<String, AutomaticRelayHealth>,
        ): Announce? {
            val candidates = announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")).first()
                .filter { it.destinationHash !in excluded && AppDataParser.isPropagationNodeAutoSelectable(it.appData) }
            return AutomaticRelayHealth.choose(candidates, history, nowMs())
        }

        private suspend fun commitCandidate(
            identity: String,
            expected: String?,
            candidate: Announce,
            canCommitSelection: suspend () -> Boolean,
        ): String? = relaySelectionMutex.withLock {
            if (!canCommitSelection()) return@withLock null
            val committed = contactRepository.commitAutomaticRelay(
                identity,
                expected,
                candidate.destinationHash,
                candidate.publicKey,
            )
            candidate.destinationHash.takeIf { committed }
        }

        /** Read the active relay hash fresh from the repository flow, bypassing stateIn caching. */
        private suspend fun currentRelayHashFromDb(): String? =
            contactRepository.getMyRelayFlow().first()?.destinationHash

        private suspend fun preferredListEmptyNow(): Boolean =
            preferredPropagationNodeRepository.observeEnabled().first().isEmpty()

        /**
         * Re-check legacy ownership at commit time. The reconciliation may have suspended
         * while reading announces, during which the user could have saved a manual relay or
         * populated the preferred list. Both autonomous writes (replace and clear) run under
         * the selection mutex after this guard returns true.
         */
        private suspend fun legacyAutoSelectionStillOwned(expectedRelayHash: String?): Boolean =
            settingsRepository.getAutoSelectPropagationNode() &&
                preferredListEmptyNow() &&
                currentRelayHashFromDb() == expectedRelayHash

        /**
         * Reconcile legacy auto-selection (preferred list empty) with the LXMF 1.3.0+
         * propagation-node eligibility contract:
         *  - keep an existing relay only when its stored announce is auto-selectable;
         *  - otherwise replace it with the nearest eligible candidate;
         *  - clear the relay when no eligible candidate exists.
         *
         * Reads the current relay fresh (rather than trusting a caller snapshot) and guards
         * both writes against ownership changes that land during the announce read phase.
         */
        private suspend fun reconcileLegacyAutoSelection() {
            if (!settingsRepository.getAutoSelectPropagationNode() || !preferredListEmptyNow()) return
            val identity = contactRepository.activeIdentityHash() ?: return
            val existingRelayHash = currentRelayHashFromDb()
            if (existingRelayHash != null) {
                val existingAnnounce = announceRepository.getAnnounce(existingRelayHash)
                val eligibility =
                    AppDataParser.parsePropagationNodeEligibility(existingAnnounce?.appData)
                if (eligibility.autoSelectable) {
                    Log.i(
                        TAG,
                        "Keeping existing relay ${existingRelayHash.take(12)} " +
                            "(lxmd ${eligibility.version})",
                    )
                    return
                }
                Log.i(
                    TAG,
                    "Existing relay ${existingRelayHash.take(12)} is not auto-selectable " +
                        "(legacyFlag=${eligibility.legacyFlag}, implementation=${eligibility.implementationName}, " +
                        "version=${eligibility.version})",
                )
            }
            val guard: suspend () -> Boolean = {
                contactRepository.activeIdentityHash() == identity && legacyAutoSelectionStillOwned(existingRelayHash)
            }
            val selected = selectBestRelay(canCommitSelection = guard)
            if (selected == null) {
                relaySelectionMutex.withLock {
                    if (!guard()) {
                        Log.i(TAG, "Skipping stale relay clear: ownership changed during reconciliation")
                        return@withLock
                    }
                    if (existingRelayHash != null) {
                        Log.i(TAG, "No eligible relay candidates; clearing ineligible relay ${existingRelayHash.take(12)}")
                        contactRepository.clearAutomaticRelay(identity, existingRelayHash)
                    }
                }
            }
        }

        /**
         * Non-empty → empty preferred-list transition: resolve the legacy nearest eligible
         * relay, and clear the removed ordered-mode relay when no eligible replacement exists.
         * The guard prevents a concurrent manual selection or list refill from being overwritten.
         */
        private suspend fun resolveLegacyAfterPreferredListEmptied() {
            val identity = contactRepository.activeIdentityHash() ?: return
            val existingRelayHash = currentRelayHashFromDb()
            val guard: suspend () -> Boolean = {
                contactRepository.activeIdentityHash() == identity &&
                    settingsRepository.getAutoSelectPropagationNode() &&
                    preferredListEmptyNow() &&
                    currentRelayHashFromDb() == existingRelayHash
            }
            val selected = selectBestRelay(canCommitSelection = guard)
            if (selected == null) {
                relaySelectionMutex.withLock {
                    if (!guard()) {
                        Log.i(TAG, "Skipping stale relay clear: ownership changed during list-empty transition")
                        return@withLock
                    }
                    if (existingRelayHash != null) {
                        Log.i(
                            TAG,
                            "No eligible relay replacement; clearing removed relay ${existingRelayHash.take(12)}",
                        )
                        contactRepository.clearAutomaticRelay(identity, existingRelayHash)
                    }
                }
            }
        }

        /**
         * Manually set a specific propagation node as relay.
         * This disables auto-selection.
         *
         * Note: This method only updates settings and database. The currentRelay Flow
         * automatically picks up changes, and observeRelayChanges() syncs to Python layer.
         */
        suspend fun setManualRelay(destinationHash: String) {
            relaySelectionMutex.withLock {
                setManualRelayLocked(destinationHash)
            }
        }

        private suspend fun restoreDeletedPreference(hash: String): Boolean {
            val identity = contactRepository.activeIdentityHash() ?: return false
            if (settingsRepository.deletedPreferredRelays(identity).none { it.endsWith(":$hash") }) return false
            settingsRepository.setPreferredRelayDeleted(identity, hash, null)
            return true
        }

        private suspend fun saveManualSelection(destinationHash: String) {
            // Set active now bypasses priority order. Restore eligibility for the next
            // policy evaluation without immediately replacing this manual choice.
            restoreDeletedPreference(destinationHash)
            settingsRepository.saveAutoSelectPropagationNode(false)
            settingsRepository.saveManualPropagationNode(destinationHash)
        }

        private suspend fun setManualRelayLocked(destinationHash: String) {
            Log.i(TAG, "User manually selected relay: ${destinationHash.take(16)}")

            saveManualSelection(destinationHash)

            // Update contacts - add if needed and mark as relay.
            //
            // Create the contact from an announce when one is available, but fall back to a
            // PENDING contact when the node was added by raw hash with no announce. Without
            // this fallback, setting a hash-only node as active would clear the previous
            // relay (setAsMyRelay) while leaving no contact behind, i.e. no active relay at
            // all — and the relay observer would hex-decode a hash with nothing to back it.
            val announce = announceRepository.getAnnounce(destinationHash)
            if (!contactRepository.hasContact(destinationHash)) {
                if (announce != null) {
                    contactRepository.addContactFromAnnounce(destinationHash, announce.publicKey)
                } else {
                    contactRepository.addPendingContact(destinationHash, null)
                }
            }

            // This updates the database, which triggers currentRelay Flow,
            // which triggers observeRelayChanges() to sync Python layer
            contactRepository.setAsMyRelay(destinationHash, clearOther = true)
        }

        /**
         * Switch back to auto-selection mode.
         *
         * **Ordered mode (non-empty preferred list):** the transport-aware policy writer
         * already owns the active relay and re-resolves from the list + transport on every
         * emission. We must NOT bypass it with `selectBestRelay()` (automatic) here —
         * that would replace a working transport-specific preferred node with an unrelated
         * nearest relay (and the writer would then only re-correct on the next list/transport
         * emission, causing a flap). Enabling auto-select in this mode simply restores the
         * writer's authority by leaving it in place.
         *
         * **Legacy mode (empty preferred list):** the writer is idle, so fall back to the
         * immediate automatic selection.
         */
        suspend fun enableAutoSelect() {
            Log.i(TAG, "Enabling auto-select for propagation node")

            relaySelectionMutex.withLock {
                settingsRepository.saveAutoSelectPropagationNode(true)
                settingsRepository.saveManualPropagationNode(null)
            }

            // The writer is authoritative iff the enabled preferred list is non-empty.
            val orderedMode = preferredPropagationNodeRepository.observeEnabled().first().isNotEmpty()
            if (orderedMode) {
                Log.i(TAG, "enableAutoSelect: ordered mode — policy writer owns the relay")
            } else {
                reconcileLegacyAutoSelection()
            }
        }

        /**
         * Clear the current relay (no propagation node selected).
         */
        suspend fun clearRelay() {
            relaySelectionMutex.withLock {
                Log.i(TAG, "Clearing relay selection")

                settingsRepository.saveManualPropagationNode(null)
                // Database update triggers currentRelay Flow → observeRelayChanges() → Python sync
                contactRepository.clearMyRelay()
            }
        }

        /**
         * Manually set a propagation node by destination hash only.
         * Used when user enters a hash directly without having received an announce.
         * Creates a contact if needed and sets as relay.
         *
         * @param destinationHash 32-character hex destination hash (already validated)
         * @param nickname Optional display name for this relay
         */
        suspend fun setManualRelayByHash(
            destinationHash: String,
            nickname: String?,
        ) {
            relaySelectionMutex.withLock {
                Log.i(TAG, "User manually entered relay hash: $destinationHash")

                saveManualSelection(destinationHash)

                // Add contact if it doesn't exist
                // addPendingContact handles both cases:
                // - If announce exists, creates full contact with public key
                // - If no announce, creates pending contact
                if (!contactRepository.hasContact(destinationHash)) {
                    val result = contactRepository.addPendingContact(destinationHash, nickname)
                    result
                        .onSuccess { addResult ->
                            Log.d(TAG, "Added contact for manual relay: $addResult")
                        }.onFailure { error ->
                            Log.e(TAG, "Failed to add contact for manual relay: ${error.message}")
                        }
                }

                // This updates the database, which triggers currentRelay Flow,
                // which triggers observeRelayChanges() to sync Python layer
                contactRepository.setAsMyRelay(destinationHash, clearOther = true)
            }
        }

        /**
         * User "set as relay" intent from the announces screen, contacts list, or the
         * settings card (ticket 06). Branches on the preferred list:
         *
         * - **Non-empty preferred list (ordered mode):** add the node to the list
         *   (denormalizing its public key + nickname for contact creation), reset any saved
         *   transport restriction to ANY so the pick is eligible on every connection,
         *   promote it to the head of the priority order, and clear any failover failure
         *   record so the ticket-03 transport-aware policy writer selects it as the active
         *   relay. We do NOT bypass the writer with a raw `setAsMyRelay` here, because when
         *   the list is non-empty the writer owns the active relay and a raw write would be
         *   reverted on the next transport emission (flap).
         * - **Empty list (legacy mode):** fall back to the legacy direct set so a first-time
         *   user who hasn't adopted the preferred list yet still gets immediate behavior.
         *
         * The `setActiveNow` action on the propagation-nodes screen uses the raw
         * hard-set path (`setManualRelay`), not this method.
         */
        suspend fun addPreferredRelay(destinationHash: String, nickname: String?) {
            relaySelectionMutex.withLock {
                // Ensure a contact exists (the relay observer / writer both expect a contact
                // to back the active relay), mirroring setManualRelay's contact handling.
                if (!contactRepository.hasContact(destinationHash)) {
                    val announce = announceRepository.getAnnounce(destinationHash)
                    if (announce != null) {
                        contactRepository.addContactFromAnnounce(destinationHash, announce.publicKey)
                    } else {
                        contactRepository.addPendingContact(destinationHash, nickname)
                    }
                }

                if (preferredPropagationNodeRepository.count() == 0) {
                    // Legacy mode: no preferred list yet, so use the existing direct-set path.
                    Log.i(TAG, "addPreferredRelay: empty list -> legacy direct set ${destinationHash.take(16)}")
                    setManualRelayLocked(destinationHash)
                    return@withLock
                }

                // Ordered mode: append to the preferred list and let the policy writer resolve.
                Log.i(TAG, "addPreferredRelay: appending to preferred list ${destinationHash.take(16)}")
                if (restoreDeletedPreference(destinationHash)) preferredRelayRecheck.value++
                val storedNode = preferredPropagationNodeRepository.findByHash(destinationHash)
                val publicKeyHex =
                    storedNode?.publicKey
                        ?: announceRepository.getAnnounce(destinationHash)?.publicKey?.toHexString()
                preferredPropagationNodeRepository.add(
                    destinationHash = destinationHash,
                    networkRestriction = NetworkRestriction.ANY.name,
                    displayName = nickname,
                    publicKey = publicKeyHex,
                )
                // add() is idempotent and preserves a saved row's restriction. An explicit
                // Set as My Relay pick must not be silently skipped by the policy writer when
                // that saved restriction doesn't match the current connection, so reset it to
                // ANY and make the node eligible on every transport.
                if (storedNode != null && storedNode.networkRestriction != NetworkRestriction.ANY.name) {
                    preferredPropagationNodeRepository.setRestriction(destinationHash, NetworkRestriction.ANY.name)
                }
                // The user explicitly picked this node as their relay: promote it above every
                // existing priority row so the policy writer resolves it as active, and clear a
                // stale failover failure so its cooldown does not keep excluding a node the user
                // just re-selected.
                preferredPropagationNodeRepository.promoteToTop(destinationHash)
                preferredPropagationNodeRepository.clearFailure(destinationHash)
            }
        }

        /**
         * Unconditionally add a node to the preferred propagation-nodes (priority) list,
         * creating a backing contact first if needed. Unlike [addPreferredRelay], this never
         * falls back to the legacy direct-set path: a "Add to priority list" action (e.g. from
         * the Node Details screen) must always create a list row, even when the list is empty,
         * so the user's intent to build a priority list is preserved. Once the row is added the
         * transport-aware policy writer resolves the active relay from the (now non-empty)
         * list — auto-select is left untouched.
         */
        suspend fun addToPriorityList(destinationHash: String, nickname: String?) {
            relaySelectionMutex.withLock {
                if (preferredPropagationNodeRepository.contains(destinationHash)) {
                    return@withLock
                }
                Log.i(TAG, "addToPriorityList: adding to preferred list ${destinationHash.take(16)}")
                if (!contactRepository.hasContact(destinationHash)) {
                    val announce = announceRepository.getAnnounce(destinationHash)
                    if (announce != null) {
                        contactRepository.addContactFromAnnounce(destinationHash, announce.publicKey)
                    } else {
                        contactRepository.addPendingContact(destinationHash, nickname)
                    }
                }
                val publicKeyHex =
                    announceRepository.getAnnounce(destinationHash)?.publicKey?.toHexString()
                preferredPropagationNodeRepository.add(
                    destinationHash = destinationHash,
                    networkRestriction = NetworkRestriction.ANY.name,
                    displayName = nickname,
                    publicKey = publicKeyHex,
                )
            }
        }

        /**
         * Called when the current relay contact is deleted by the user.
         * Optionally triggers auto-selection of a new relay.
         *
         * @param autoSelectNew If true, auto-select a new relay after deletion
         * @param excludeHash Optional hash to exclude from auto-selection (e.g., just-deleted relay)
         */
        suspend fun onRelayDeleted(
            autoSelectNew: Boolean,
            excludeHash: String? = null,
        ) {
            Log.i(TAG, "Relay deleted, autoSelectNew=$autoSelectNew")
            val identity = contactRepository.activeIdentityHash() ?: return
            relaySelectionMutex.withLock {
                if (contactRepository.activeIdentityHash() != identity) return
                val row = preferredPropagationNodeRepository.observeEnabled().first().find { it.destinationHash == excludeHash }
                if (row != null) settingsRepository.setPreferredRelayDeleted(identity, row.destinationHash, row.id)
                settingsRepository.saveManualPropagationNode(null)
                if (autoSelectNew) {
                    settingsRepository.saveAutoSelectPropagationNode(true)
                } else {
                    // Disable auto-select so periodic sync doesn't re-select a relay,
                    // which would contradict the user's "Remove Only" intent
                    settingsRepository.saveAutoSelectPropagationNode(false)
                }
            }

            if (autoSelectNew) selectAfterDeletion(identity, setOfNotNull(excludeHash))
        }

        // Deleting a contact changes neither input to observePreferredNodes. Resolve
        // explicitly, excluding the deleted destination from both selection paths.
        private suspend fun selectAfterDeletion(identity: String, excluded: Set<String>) {
            suspend fun currentChoice(): PropagationNodeSelection {
                val enabled = preferredPropagationNodeRepository.observeEnabled().first()
                return preferredSelection(enabled, excluded + deletedPreferredHashes(identity, enabled))
            }
            val choice = currentChoice()
            val stillOwned: suspend () -> Boolean = {
                settingsRepository.getAutoSelectPropagationNode() && contactRepository.activeIdentityHash() == identity
            }
            when (choice) {
                is PropagationNodeSelection.FromList -> applyPreferredRelay(identity, choice.destinationHash) {
                    stillOwned() && currentChoice() == choice
                }
                PropagationNodeSelection.LegacyAuto -> selectBestRelay(excluded, stillOwned)
            }
        }

        /**
         * Get an alternative propagation node, excluding specified relays.
         *
         * Used when the current relay is unreachable and message needs retry via a different relay.
         * Returns the nearest available relay by hop count that is not in the exclude list.
         *
         * @param excludeHashes List of relay destination hashes to exclude (already tried)
         * @return RelayInfo for nearest available relay, or null if none available
         */
        suspend fun getAlternativeRelay(excludeHashes: List<String>): RelayInfo? {
            val propagationNodes = announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")).first()

            // Filter out excluded relays first, then keep only autonomously eligible announces.
            val nonExcluded =
                propagationNodes.filter { node ->
                    node.destinationHash !in excludeHashes
                }
            val availableNodes =
                nonExcluded.filter { node ->
                    AppDataParser.isPropagationNodeAutoSelectable(node.appData)
                }
            val rejectedCount = nonExcluded.size - availableNodes.size

            // Find the nearest eligible available relay by hop count
            val nearest = availableNodes.minByOrNull { it.hops }

            return if (nearest != null) {
                Log.i(
                    TAG,
                    "Found alternative relay: ${nearest.peerName} (${nearest.destinationHash}) at ${nearest.hops} hops " +
                        "(excluded ${excludeHashes.size} relays, rejected $rejectedCount ineligible announces)",
                )
                RelayInfo(
                    destinationHash = nearest.destinationHash,
                    displayName = nearest.peerName,
                    hops = nearest.hops,
                    isAutoSelected = true,
                    lastSeenTimestamp = nearest.lastSeenTimestamp,
                )
            } else {
                Log.w(
                    TAG,
                    "No eligible alternative relays available (excluded ${excludeHashes.size} relays, " +
                        "rejected $rejectedCount/${nonExcluded.size} candidates: require legacy flag false, " +
                        "lxmd metadata, version >= ${VersionComparator.MIN_PROPAGATION_NODE_VERSION})",
                )
                null
            }
        }

        /**
         * Map a stored `networkRestriction` string (the `NetworkRestriction` enum NAME) to the
         * enum, defaulting to [NetworkRestriction.ANY] for any unrecognized/legacy value so a
         * malformed row never drops the node from the policy.
         */
        private fun String.toNetworkRestriction(): NetworkRestriction =
            NetworkRestriction.entries.firstOrNull { it.name == this } ?: NetworkRestriction.ANY

        // ==================== PROPAGATION NODE SYNC ====================

        /**
         * Start periodic sync with the propagation node.
         * This downloads messages that were sent via propagation.
         * Respects the autoRetrieveEnabled setting and uses configurable interval.
         */
        private fun startPeriodicSync(intervalSeconds: Int) {
            val generation = periodicSyncGeneration.incrementAndGet()
            _nextScheduledRetrievalAtMs.value = null
            syncJob = scope.launch {
                val interval = (intervalSeconds * 1_000L).coerceAtLeast(1_000L)
                val wakeup = WakeupGate()
                // ExpiryDeadlineWorker uses a strict end < now boundary.
                val due = java.util.concurrent.atomic.AtomicLong(nowMs() + 5_000L)
                var discovery: Job? = null
                ExpiryDeadlineWorker(timeProvider, wakeup, WALL_CLOCK_RECHECK_BOUND_MS).run(
                    readState = {
                        if (periodicSyncGeneration.get() == generation) {
                            _nextScheduledRetrievalAtMs.value = due.get()
                        }
                        ExpiryScheduleState(due.get() - 1, nowMs())
                    },
                    execute = {
                        discovery?.cancelAndJoin()
                        try {
                            if (settingsRepository.getAutoRetrieveEnabled()) {
                                syncWithPropagationNode()
                                retrievalJob?.join()
                            }
                            due.set(nowMs() + interval)
                            val stranded = strandedRelayHistory()
                            if (stranded != null) {
                                val now = nowMs()
                                val retry = stranded.values.filter { it.paused(now) }.minOfOrNull { it.retryAt }
                                if (retry != null) due.set(minOf(due.get(), retry))
                                discovery = launch {
                                    if (!awaitNewCandidate(stranded)) return@launch
                                    due.set(nowMs())
                                    wakeup.signal()
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (e: Exception) {
                            Log.w(TAG, "Could not schedule relay check", e)
                            due.set(nowMs() + interval)
                        }
                    },
                )
            }
            syncJob?.invokeOnCompletion {
                if (periodicSyncGeneration.get() == generation) {
                    _nextScheduledRetrievalAtMs.value = null
                }
            }
        }

        private fun cancelPeriodicSync() {
            periodicSyncGeneration.incrementAndGet()
            _nextScheduledRetrievalAtMs.value = null
            syncJob?.cancel()
        }

        private suspend fun strandedRelayHistory(): Map<String, AutomaticRelayHealth>? {
            val current = currentRelayHashFromDb()
            val identity = contactRepository.activeIdentityHash()
            if (identity == null) return null
            val excluded = automaticExclusions() ?: return null
            val history = settingsRepository.automaticRelayHistory(identity)
            return history.takeIf { current == null || current in excluded || it[current]?.paused(nowMs()) == true }
        }

        // Observe only while stranded. Unsubscribe before selection writes to avoid Room feedback.
        private suspend fun awaitNewCandidate(history: Map<String, AutomaticRelayHealth>): Boolean {
            val excluded = automaticExclusions() ?: return false
            var firstSnapshot = true
            val found = announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")).firstOrNull { candidates ->
                val available = candidates.any {
                    it.destinationHash !in excluded && history[it.destinationHash]?.paused(nowMs()) != true &&
                        AppDataParser.isPropagationNodeAutoSelectable(it.appData)
                }
                // An already available candidate means the prior round exhausted its budget
                // or the router was unavailable. Avoid a tight retry loop on the same snapshot.
                if (firstSnapshot && available) delay(30_000L)
                firstSnapshot = false
                available
            }
            return found != null
        }

        /** Manual and scheduled triggers share one bounded, manager-owned retrieval. */
        suspend fun syncWithPropagationNode() {
            if (rnsCore.networkStatus.value !is NetworkStatus.READY) return
            executeSync(manual = false, scheduled = true)
        }

        suspend fun triggerSync(silent: Boolean = false) {
            val relay = awaitRelayOrEmitError(silent) ?: return
            executeSync(manual = !silent, scheduled = false, expected = relay.destinationHash)
        }

        private fun executeSync(manual: Boolean, scheduled: Boolean, expected: String? = null) {
            if (!_isSyncing.compareAndSet(false, true)) return
            _syncProgress.value = SyncProgress.Starting
            val attemptId = syncAttemptIds.incrementAndGet()
            val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                var attempt: SyncAttempt? = null
                var preferredFailure: Pair<String, PropagationState>? = null
                val result = try {
                    var currentAttempt =
                        SyncAttempt(
                            id = attemptId,
                            identity = contactRepository.activeIdentityHash(),
                            relayHash = expected ?: currentRelayHashFromDb(),
                            manual = manual,
                        )
                    attempt = currentAttempt
                    publishSyncProgress(currentAttempt, SyncProgress.Starting)
                    retrieve(
                        scheduled = scheduled,
                        expected = expected,
                        attempt = currentAttempt,
                        preferredFailure = { hash, state ->
                            preferredFailure = hash to state
                        },
                        onCandidate = { hash ->
                            currentAttempt = currentAttempt.copy(relayHash = hash)
                            attempt = currentAttempt
                        },
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.w(TAG, "Propagation retrieval failed", e)
                    SyncResult.Error(e.toUiMessage(R.string.error_unknown))
                } finally {
                    val finalProgress =
                        if (_syncProgress.value is SyncProgress.Complete) {
                            _syncProgress.value
                        } else {
                            SyncProgress.Idle
                        }
                    publishSyncProgress(attempt, finalProgress)
                    _isSyncing.value = false
                }
                // The preferred writer can immediately start a new retrieval on its replacement.
                preferredFailure?.let { (hash, state) -> recordSyncFailureAndScheduleRetry(hash, state) }
                if (manual) _manualSyncResult.emit(result)
                attempt?.let { currentAttempt ->
                    val finalProgress =
                        if (_syncProgress.value is SyncProgress.Complete) {
                            _syncProgress.value
                        } else {
                            SyncProgress.Idle
                        }
                    _syncAttemptUpdates.value =
                        SyncAttemptUpdate(
                            attempt = currentAttempt,
                            progress = finalProgress,
                            result = result,
                        )
                }
            }
            retrievalJob = job
        }

        private suspend fun publishSyncProgress(
            attempt: SyncAttempt?,
            progress: SyncProgress,
        ) {
            _syncProgress.value = progress
            if (attempt != null) {
                _syncAttemptUpdates.value = SyncAttemptUpdate(attempt, progress)
            }
        }

        private suspend fun retrieve(
            scheduled: Boolean,
            expected: String?,
            attempt: SyncAttempt,
            preferredFailure: (String, PropagationState) -> Unit,
            onCandidate: (String) -> Unit,
        ): SyncResult {
            // SyncAttempt owns the identity for the whole retrieval. A later read must not
            // transfer ownership to a different identity.
            val identity = attempt.identity
            if (identity == null || contactRepository.activeIdentityHash() != identity) return SyncResult.NoRelay
            val current = currentRelayHashFromDb()
            if (expected != null && expected != current) return SyncResult.NoRelay
            val excluded = automaticExclusions()
            return when {
                excluded != null && (excluded.isNotEmpty() || current == null || !preferredPropagationNodeRepository.contains(current)) ->
                    recoverAutomaticRelay(identity, current, scheduled, excluded, attempt, onCandidate)
                current == null -> SyncResult.NoRelay
                else -> {
                    onCandidate(current)
                    val directAttempt = attempt.copy(relayHash = current)
                    val state = requestAndPoll(current, identity, attempt = directAttempt)
                    when {
                        contactRepository.activeIdentityHash() != identity -> SyncResult.NoRelay
                        state == null -> SyncResult.Timeout
                        state.stateName == "complete" -> completeSync(current, state.messagesReceived, directAttempt)
                        else -> syncFailure(state).also { preferredFailure(current, state) }
                    }
                }
            }
        }

        private suspend fun ownsAutomaticRelay(identity: String, hash: String?, excluded: Set<String>): Boolean =
            rnsCore.networkStatus.value is NetworkStatus.READY &&
                contactRepository.activeIdentityHash() == identity &&
                currentRelayHashFromDb() == hash && automaticExclusions() == excluded

        private suspend fun canAttemptRelay(count: Int, scheduled: Boolean): Boolean =
            count == 0 || (scheduled && count < AutomaticRelayHealth.MAX_ATTEMPTS && settingsRepository.getAutoRetrieveEnabled())

        private suspend fun recoverAutomaticRelay(
            identity: String,
            initial: String?,
            scheduled: Boolean,
            excluded: Set<String>,
            attempt: SyncAttempt,
            onCandidate: (String) -> Unit,
        ): SyncResult {
            val tried = mutableSetOf<String>()
            var result: SyncResult = SyncResult.NoRelay
            while (canAttemptRelay(tried.size, scheduled) && ownsAutomaticRelay(identity, initial, excluded)) {
                val history = settingsRepository.automaticRelayHistory(identity)
                val useCurrent = initial != null && initial !in excluded && tried.isEmpty() &&
                    (!scheduled || history[initial]?.paused(nowMs()) != true)
                val candidate = if (useCurrent) null else bestCandidate(tried + excluded, history) ?: break
                val hash = candidate?.destinationHash ?: requireNotNull(initial)
                tried.add(hash)
                onCandidate(hash)
                val candidateAttempt = attempt.copy(relayHash = hash)
                val state =
                    requestAndPoll(
                        hash,
                        identity,
                        initial,
                        candidate,
                        excluded,
                        attempt = candidateAttempt,
                    )
                currentCoroutineContext().ensureActive()
                val success = state?.stateName == "complete"
                if (!ownsAutomaticRelay(identity, if (success) hash else initial, excluded)) {
                    return SyncResult.Error(UiMessage.Text(R.string.propagation_relay_config_unavailable))
                }
                settingsRepository.saveAutomaticRelayHealth(
                    AutomaticRelayHealth.result(identity, hash, nowMs(), history[hash], state),
                )
                if (state?.stateName == "complete") {
                    return completeSync(hash, state.messagesReceived, candidateAttempt)
                }
                result = if (state == null) SyncResult.Timeout else syncFailure(state)
            }
            return result
        }

        /**
         * Keep the observer from changing the router during a trial. Persist a replacement
         * contact only after a confirmed retrieval. On failure restore the latest DB choice.
         */
        private suspend fun requestAndPoll(
            hash: String,
            identity: String,
            expected: String? = hash,
            candidate: Announce? = null,
            excluded: Set<String>? = null,
            attempt: SyncAttempt? = null,
        ): PropagationState? = routerMutex.withLock {
            check(contactRepository.activeIdentityHash() == identity && currentRelayHashFromDb() == expected)
            if (excluded != null) check(ownsAutomaticRelay(identity, expected, excluded))
            rnsLxmf.setOutboundPropagationNode(HexCodec.decodeChunkedPadded(hash)).getOrThrow()
            try {
                val state = runTransfer(attempt)
                if (candidate != null && state?.stateName == "complete") {
                    checkNotNull(commitCandidate(identity, expected, candidate) {
                        ownsAutomaticRelay(identity, expected, requireNotNull(excluded))
                    })
                }
                state
            } finally {
                if (candidate != null) withContext(NonCancellable) {
                    val selected = currentRelayHashFromDb()
                    if (selected != hash && contactRepository.activeIdentityHash() == identity) {
                        rnsLxmf.setOutboundPropagationNode(selected?.let { HexCodec.decodeChunkedPadded(it) }).getOrThrow()
                    }
                }
            }
        }

        // Shared progress replays terminal states without an attempt ID. Only use fresh reads.
        private suspend fun runTransfer(attempt: SyncAttempt?): PropagationState? {
            var terminal: PropagationState? = null
            try {
                terminal = withTimeoutOrNull(syncTimeoutMs) {
                    pollUntilTerminal(rnsLxmf.requestMessagesFromPropagationNode().getOrThrow(), attempt)
                }
                return terminal
            } finally {
                if (terminal == null) withContext(NonCancellable) {
                    rnsLxmf.cancelMessageSync().getOrThrow()
                }
            }
        }

        private suspend fun pollUntilTerminal(
            initial: PropagationState,
            attempt: SyncAttempt?,
        ): PropagationState? {
            var idlePolls = 0
            var state = initial
            while (state.stateName != "complete" && !PropagationFailureReason.isUnreachable(state)) {
                // LXMF resets to idle after cancellation or link cleanup. Allow a short
                // startup grace period but never translate an idle snapshot into success.
                idlePolls = if (state.state == PropagationState.STATE_IDLE) idlePolls + 1 else 0
                if (idlePolls > 6) return null
                publishSyncProgress(attempt, SyncProgress.InProgress(state.stateName, state.progress))
                delay(500L)
                state = rnsLxmf.getPropagationState().getOrThrow()
            }
            return state
        }

        private suspend fun completeSync(
            hash: String,
            received: Int,
            attempt: SyncAttempt? = null,
        ): SyncResult {
            if (received > 0) {
                publishSyncProgress(attempt, SyncProgress.Complete)
                scope.launch {
                    delay(2_000)
                    _syncProgress.compareAndSet(SyncProgress.Complete, SyncProgress.Idle)
                }
            }
            val timestamp = nowMs()
            _lastSyncTimestamp.value = timestamp
            settingsRepository.saveLastSyncTimestamp(timestamp)
            clearRelayFailureOnSuccess(hash)
            return SyncResult.Success(received)
        }

        private fun syncFailure(state: PropagationState): SyncResult.Error {
            val explanation = PropagationFailureReason.explanation(state)
            return SyncResult.Error(UiMessage.Text(explanation.reason.messageResource(), explanation.args), state.state)
        }

        private suspend fun awaitRelayOrEmitError(silent: Boolean): RelayInfo? {
            val state =
                withContext(defaultDispatcher) {
                    withTimeoutOrNull(10_000L) {
                        currentRelayState.first { it is RelayLoadState.Loaded }
                    }
                }
            if (state == null) {
                Log.w(TAG, "Timed out waiting for relay state to load from database")
                if (!silent) {
                    emitManualResultWithoutAttempt(
                        SyncResult.Error(UiMessage.Text(R.string.propagation_relay_config_unavailable)),
                        relayHash = null,
                    )
                }
                return null
            }
            val relay = (state as RelayLoadState.Loaded).relay
            if (relay == null) {
                Log.d(TAG, "No relay configured, cannot sync")
                if (!silent) emitManualResultWithoutAttempt(SyncResult.NoRelay, relayHash = null)
            }
            return relay
        }

        private suspend fun emitManualResultWithoutAttempt(
            result: SyncResult,
            relayHash: String?,
        ) {
            val attempt =
                SyncAttempt(
                    id = syncAttemptIds.incrementAndGet(),
                    identity = contactRepository.activeIdentityHash(),
                    relayHash = relayHash,
                    manual = true,
                )
            _syncAttemptUpdates.value = SyncAttemptUpdate(attempt, SyncProgress.Idle, result)
            _manualSyncResult.emit(result)
        }
    }
