package network.columba.app.startup

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.DeliveryStatus
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.TransferPhase
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.service.InterfaceConfigManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles a startup [network.columba.app.rns.api.RnsError.RunningConfigConflict]:
 * another initializer already owns a different interface configuration.
 * Reconciles through one supported apply (full shutdown + fresh initialize)
 * under the shared apply lock, skipped while an explicit apply is queued or
 * running, a newer apply revision already completed, or a call / propagation
 * transfer is active or cannot be confirmed idle.
 */
@Singleton
class StartupConfigReconciler
    @Inject
    constructor(
        private val interfaceConfigManager: InterfaceConfigManager,
        private val configApplyFlagManager: ConfigApplyFlagManager,
        private val rnsTelephony: RnsTelephony,
        private val rnsLxmf: RnsLxmf,
    ) {
        companion object {
            private const val STATUS_TIMEOUT_MS = 5_000L
            private const val DEFAULT_DEFERRED_ATTEMPTS = 8
            private const val DEFAULT_DEFERRED_RETRY_INTERVAL_MS = 30_000L
            private val FINISHED_CALL_STATUSES = setOf("idle", "ended", "busy", "rejected")
        }

        enum class Outcome {
            /** Corrective apply ran and published the desired live config. */
            APPLIED,

            /** Explicit Apply & Restart owns the in-flight configuration. */
            SKIPPED_APPLY_IN_PROGRESS,

            /** A newer successful apply already replaced the startup snapshot. */
            SKIPPED_NEWER_APPLY,

            /** A call, transfer, or unknown session state blocks a safe restart. */
            SKIPPED_ACTIVE_SESSION,

            /**
             * Corrective apply failed; depending on the stage, the previous stack
             * may already have been shut down, so the backend can be offline.
             */
            FAILED,
        }

        suspend fun reconcile(
            expectedRevision: Long,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)? = null,
        ): Outcome {
            var skipOutcome: Outcome? = null
            val guardedOutcome =
                interfaceConfigManager.applyInterfaceChangesIfAllowed(
                    allow = {
                        when {
                            interfaceConfigManager.currentApplyRevision() != expectedRevision -> {
                                skipOutcome = Outcome.SKIPPED_NEWER_APPLY
                                false
                            }
                            configApplyFlagManager.isApplyingConfig() -> {
                                skipOutcome = Outcome.SKIPPED_APPLY_IN_PROGRESS
                                false
                            }
                            hasActiveOrUnknownSession() -> {
                                skipOutcome = Outcome.SKIPPED_ACTIVE_SESSION
                                false
                            }
                            else -> true
                        }
                    },
                    onAppliedConfig = onAppliedConfig,
                )
            return when (guardedOutcome) {
                InterfaceConfigManager.GuardedApplyOutcome.APPLIED -> Outcome.APPLIED
                InterfaceConfigManager.GuardedApplyOutcome.SKIPPED ->
                    skipOutcome ?: Outcome.SKIPPED_APPLY_IN_PROGRESS
                InterfaceConfigManager.GuardedApplyOutcome.FAILED -> Outcome.FAILED
            }
        }

        /**
         * Drop a SharedFlow's current replay state so subscribing only emits
         * future boundary transitions, never historical values already accounted
         * for by the immediate reconcile.
         */
        private fun <T> Flow<T>.afterInitialReplay(): Flow<T> {
            val replaySize = (this as? SharedFlow<T>)?.replayCache?.size ?: 0
            return if (replaySize > 0) drop(replaySize) else this
        }

        /**
         * Reconsider a deferred correction on event boundaries, with a bounded
         * number of attempts and an infrequent timeout fallback for backends that
         * publish no transfer-progress flow. Returns the terminal outcome, or
         * [Outcome.SKIPPED_ACTIVE_SESSION] when attempts are exhausted.
         *
         * Boundary collectors subscribe before the immediate reconcile and stay
         * active through it. A call ending between the session probe and event
         * subscription is buffered instead of being lost, so the next reconcile
         * applies the saved configuration; when no event arrives, the timeout
         * probes again after [retryIntervalMs] and stops after the bounded
         * attempts instead of waiting indefinitely.
         *
         * Known limitation: a call or transfer that remains active across every
         * attempt (by default eight attempts over roughly four minutes) leaves
         * this deferred correction giving up with [Outcome.SKIPPED_ACTIVE_SESSION].
         * The saved configuration stays pending until the next startup or an
         * explicit apply; giving up is preferable to interrupting the session.
         */
        suspend fun reconcileDeferred(
            expectedRevision: Long,
            maxAttempts: Int = DEFAULT_DEFERRED_ATTEMPTS,
            retryIntervalMs: Long = DEFAULT_DEFERRED_RETRY_INTERVAL_MS,
            onAppliedConfig: ((count: Int, mode: String?) -> Unit)? = null,
        ): Outcome {
            val completionBaseline = interfaceConfigManager.currentApplyCompletionSequence()
            return coroutineScope {
                val boundaryEvents = Channel<Unit>(Channel.CONFLATED)
                val boundaryJobs = mutableListOf<Job>()

                fun subscribe(boundaryFlow: Flow<Unit>) {
                    boundaryJobs +=
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            boundaryFlow.collect { boundaryEvents.trySend(Unit) }
                        }
                }
                subscribe(
                    rnsTelephony.callState
                        .afterInitialReplay()
                        .filter { !it.isLiveCallState() }
                        .map { },
                )
                val propagationFlow = rnsLxmf.propagationStateFlow
                val initialPropagationState = propagationFlow.replayCache.lastOrNull()
                boundaryJobs +=
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        var previousState = initialPropagationState
                        propagationFlow.collect { update ->
                            val previous = previousState
                            previousState = update
                            if (update.isNewBoundary(previous)) {
                                boundaryEvents.trySend(Unit)
                            }
                        }
                    }
                subscribe(
                    rnsLxmf
                        .observeTransferProgress()
                        .afterInitialReplay()
                        .filter { it.phase == TransferPhase.COMPLETE || it.phase == TransferPhase.FAILED }
                        .map { },
                )
                subscribe(
                    rnsLxmf
                        .observeDeliveryStatus()
                        .afterInitialReplay()
                        .filter {
                            it.status == DeliveryStatus.DELIVERED ||
                                it.status == DeliveryStatus.FAILED ||
                                it.status == DeliveryStatus.PROPAGATED
                        }.map { },
                )
                subscribe(
                    interfaceConfigManager.applyCompletions
                        .afterInitialReplay()
                        .filter { it.sequence > completionBaseline }
                        .map { },
                )
                try {
                    val immediateOutcome = reconcile(expectedRevision, onAppliedConfig)
                    if (immediateOutcome.isTerminal()) return@coroutineScope immediateOutcome
                    var outcome = immediateOutcome
                    repeat(maxAttempts.coerceAtLeast(1)) {
                        withTimeoutOrNull(retryIntervalMs.coerceAtLeast(1L)) {
                            boundaryEvents.receive()
                        }
                        outcome = reconcile(expectedRevision, onAppliedConfig)
                        if (outcome.isTerminal()) return@coroutineScope outcome
                    }
                    outcome
                } finally {
                    boundaryJobs.forEach { it.cancel() }
                }
            }
        }

        private fun PropagationState.isBoundaryState(): Boolean = state == PropagationState.STATE_IDLE || state == PropagationState.STATE_COMPLETE

        private fun PropagationState.isNewBoundary(previous: PropagationState?): Boolean {
            if (!isBoundaryState()) return false
            if (this == previous) return false
            return previous != null || state == PropagationState.STATE_COMPLETE
        }

        private fun Outcome.isTerminal(): Boolean =
            this == Outcome.APPLIED ||
                this == Outcome.SKIPPED_NEWER_APPLY ||
                this == Outcome.FAILED

        private suspend fun hasActiveOrUnknownSession(): Boolean = hasActiveOrUnknownPropagation() || hasActiveOrUnknownTransfers() || hasLiveOrUnknownCall()

        private suspend fun hasActiveOrUnknownPropagation(): Boolean {
            val result =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsLxmf.getPropagationState()
                }
            val state = result?.getOrNull() ?: return true
            return state.state != PropagationState.STATE_IDLE &&
                state.state != PropagationState.STATE_COMPLETE
        }

        private suspend fun hasActiveOrUnknownTransfers(): Boolean {
            val result =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsLxmf.hasActiveTransfers()
                }
            return result?.getOrNull() ?: true
        }

        private fun CallState.isLiveCallState(): Boolean =
            when (this) {
                is CallState.Connecting,
                is CallState.Ringing,
                is CallState.Incoming,
                is CallState.Active,
                -> true
                else -> false
            }

        private suspend fun hasLiveOrUnknownCall(): Boolean {
            val result =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsTelephony.getCallState()
                }
            val call = result?.getOrNull() ?: return true
            return call.isLiveOrUnknown()
        }

        private fun VoiceCallState.isLiveOrUnknown(): Boolean = isActive || status.trim().lowercase() !in FINISHED_CALL_STATUSES
    }
