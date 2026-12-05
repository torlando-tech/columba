package network.columba.app.test

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.viewmodel.BlockLookupState
import network.columba.app.viewmodel.CallDetailsState
import network.columba.app.viewmodel.CallDetailsViewModel

/**
 * Boundary fakes for the call-details harness tasks
 * (`.scratch/ui-extraction-harness/plan-harness.md` §0.5).
 *
 * Only the screen's collaborators are doubled — the finished attempt the screen shows and
 * the ViewModel it collects from. The composables under test are always the real production
 * ones. The ViewModel fake is non-relaxed and stubs exactly the flows `CallDetailsScreen`
 * collects, so a flow the screen starts collecting later has to be added here deliberately
 * instead of silently resolving to a mock default.
 *
 * Every timestamp is a fixed epoch value: the detail rows format them with
 * `DateFormat.getDateTimeInstance`, and the recorded semantics goldens have to mean the same
 * instants on every machine (the semantics test pins the default time zone for that reason).
 */
object CallDetailsTestFixtures {
    const val REMOTE_HASH = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    const val LOCAL_HASH = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
    const val DESTINATION_HASH = "cccccccccccccccccccccccccccccccc"

    /**
     * A finished outgoing attempt that connected, so the duration row and the delete action
     * are both present. [endedAt] `null` models an attempt that is still live or never
     * finished, which is what the delete action is gated on.
     */
    fun record(
        codecProfileCode: Int? = 2,
        currentDestinationHash: String? = DESTINATION_HASH,
        displayName: String? = "Alice",
        endedAt: Long? = 63_000L,
    ): CallHistoryRecord =
        CallHistoryRecord(
            callAttemptId = "attempt-details",
            localIdentityHash = LOCAL_HASH,
            direction = "OUTGOING",
            remoteIdentityHash = REMOTE_HASH,
            codecProfileCode = codecProfileCode,
            peerDisplayNameSnapshot = "Snapshot",
            attemptedAt = 1_000L,
            ringingAt = 2_000L,
            connectedAt = 3_000L,
            endedAt = endedAt,
            outcome = "CONNECTED_ENDED",
            inferredEnding = false,
            failureReason = null,
            displayName = displayName,
            currentDestinationHash = currentDestinationHash,
        )

    /**
     * A loaded, callable record by default. [localIdentityMatches] and [blockState] are the
     * two guards the block action reads; [canStartCall] plus them gate "Call again".
     */
    fun state(
        record: CallHistoryRecord? = record(),
        isLoading: Boolean = false,
        blockState: BlockLookupState = BlockLookupState.UNBLOCKED,
        canStartCall: Boolean = true,
        localIdentityMatches: Boolean = true,
        hasError: Boolean = false,
    ): CallDetailsState =
        CallDetailsState(
            record = record,
            isLoading = isLoading,
            blockState = blockState,
            hasError = hasError,
            canStartCall = canStartCall,
            localIdentityMatches = localIdentityMatches,
        )

    /**
     * [CallDetailsViewModel] doubled for the screen-level composable: the two state flows it
     * collects, the deletion signal whose emission routes it to `onBack`, and the one
     * consumption it performs. Anything else the screen starts calling fails the test loudly
     * instead of returning a default.
     */
    fun viewModel(state: CallDetailsState): CallDetailsViewModel {
        val viewModel = mockk<CallDetailsViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.callAgainFailure } returns MutableStateFlow(null)
        every { viewModel.deleted } returns MutableSharedFlow()
        every { viewModel.consumeCallAgainFailure() } just Runs
        return viewModel
    }
}
