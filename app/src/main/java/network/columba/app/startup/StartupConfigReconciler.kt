package network.columba.app.startup

import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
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

        private suspend fun hasActiveOrUnknownSession(): Boolean =
            hasActiveOrUnknownPropagation() || hasLiveOrUnknownCall()

        private suspend fun hasActiveOrUnknownPropagation(): Boolean {
            val result =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsLxmf.getPropagationState()
                }
            val state = result?.getOrNull() ?: return true
            return state.state != PropagationState.STATE_IDLE &&
                state.state != PropagationState.STATE_COMPLETE
        }

        private suspend fun hasLiveOrUnknownCall(): Boolean {
            val result =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsTelephony.getCallState()
                }
            val call = result?.getOrNull() ?: return true
            return call.isLiveOrUnknown()
        }

        private fun VoiceCallState.isLiveOrUnknown(): Boolean =
            isActive || status.trim().lowercase() !in FINISHED_CALL_STATUSES
    }
