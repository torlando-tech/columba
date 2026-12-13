package network.columba.app.viewmodel

import network.columba.app.data.model.CallHistoryRecord

data class CallDetailsState(
    val record: CallHistoryRecord? = null,
    val isLoading: Boolean = true,
    val blockState: BlockLookupState = BlockLookupState.LOADING,
    val hasError: Boolean = false,
    val actionError: Boolean = false,
    val canStartCall: Boolean = false,
    val recoveryPending: Boolean = false,
    val isActiveAttempt: Boolean = false,
    val runtimeBlockRecoveryRequired: Boolean = false,
    val localIdentityMatches: Boolean = false,
)
