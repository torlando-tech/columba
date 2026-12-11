package network.columba.app.viewmodel

import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.data.repository.Conversation

/**
 * UI state for the Chats tab, including loading status.
 */
data class ChatsState(
    val conversations: List<Conversation> = emptyList(),
    val isLoading: Boolean = true,
)

enum class ChatsSegment {
    TEXT,
    VOICE,
}

data class VoiceHistoryState(
    val records: List<CallHistoryRecord> = emptyList(),
    val isLoading: Boolean = true,
    val hasError: Boolean = false,
    val activeCallAttemptId: String? = null,
)

sealed interface CallHistoryNavigation {
    data class Details(val callAttemptId: String) : CallHistoryNavigation

    data class ActiveCall(
        val callAttemptId: String,
        val localIdentityHash: String,
        val remoteIdentityHash: String,
        val profileCode: Int,
    ) : CallHistoryNavigation
}
