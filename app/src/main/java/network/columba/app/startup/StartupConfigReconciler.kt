package network.columba.app.startup

import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.service.InterfaceConfigManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles a startup [network.columba.app.rns.api.RnsError.RunningConfigConflict]:
 * the service self-init (or another initializer) already owns a different
 * interface configuration. Reconcile through the supported apply path (full
 * shutdown + fresh initialize) unless an explicit apply is in flight or a live
 * call / propagation transfer must not be interrupted.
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
            private const val TAG = "StartupConfigReconciler"
            private const val STATUS_TIMEOUT_MS = 5_000L
        }

        enum class Outcome {
            /** Corrective apply ran and published the desired live config. */
            APPLIED,

            /** Explicit Apply & Restart owns the in-flight configuration. */
            SKIPPED_APPLY_IN_PROGRESS,

            /** A call or propagation transfer is live; do not restart Reticulum. */
            SKIPPED_ACTIVE_SESSION,

            /** Corrective apply failed; the running winner remains untouched. */
            FAILED,
        }

        suspend fun reconcile(): Outcome {
            if (configApplyFlagManager.isApplyingConfig()) {
                Log.i(TAG, "Explicit config apply in progress — not issuing corrective startup apply")
                return Outcome.SKIPPED_APPLY_IN_PROGRESS
            }
            if (hasActiveSession()) {
                Log.w(TAG, "Active call or propagation transfer — deferring config reconciliation")
                return Outcome.SKIPPED_ACTIVE_SESSION
            }
            val result = interfaceConfigManager.applyInterfaceChanges()
            return if (result.isSuccess) {
                Log.i(TAG, "Corrective apply completed — startup config reconciled")
                Outcome.APPLIED
            } else {
                Log.e(TAG, "Corrective startup apply failed: ${result.exceptionOrNull()?.message}", result.exceptionOrNull())
                Outcome.FAILED
            }
        }

        private suspend fun hasActiveSession(): Boolean {
            val call = rnsTelephony.callState.value
            val callInProgress =
                when (call) {
                    CallState.Idle,
                    CallState.Busy,
                    CallState.Rejected,
                    CallState.Ended -> false
                    is CallState.Connecting,
                    is CallState.Ringing,
                    is CallState.Incoming,
                    is CallState.Active -> true
                }
            if (callInProgress) return true
            val propagation =
                withTimeoutOrNull(STATUS_TIMEOUT_MS) {
                    rnsLxmf.getPropagationState().getOrNull()
                }
            return propagation != null &&
                propagation.state != PropagationState.STATE_IDLE &&
                propagation.state != PropagationState.STATE_COMPLETE
        }
    }
