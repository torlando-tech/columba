package network.columba.app.test

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeTestRule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import network.columba.app.data.repository.Conversation
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import network.columba.app.ui.model.ChatCardThreadsUi
import network.columba.app.ui.screens.ChatsScreen
import network.columba.app.viewmodel.CallHistoryNavigation
import network.columba.app.viewmodel.ChatsSegment
import network.columba.app.viewmodel.ChatsState
import network.columba.app.viewmodel.ContactToggleResult
import network.columba.app.viewmodel.InterfaceManagementState
import network.columba.app.viewmodel.NetworkStatusUiState
import network.columba.app.viewmodel.VoiceHistoryState

/**
 * State the [ChatsScreen] harness renders with.
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are
 * wired at the navigation call site), so a harness test renders it with the
 * state it wants to characterize instead of a live object graph; the defaults
 * here are the states the screen's own tests already use (`ChatsScreenTest`).
 * Everything the screen reads is explicit; per-card flows return these values
 * for any peer.
 */
data class ChatsScreenFixture(
    val conversations: List<Conversation> = emptyList(),
    val isLoading: Boolean = false,
    val searchQuery: String = "",
    val isSyncing: Boolean = false,
    val threadsEnabled: Boolean = false,
    val cardThreads: ChatCardThreadsUi = ChatCardThreadsUi(),
    val expandedCards: Set<String> = emptySet(),
    val isContactSaved: Boolean = false,
    val savedPeers: Set<String> = emptySet(),
    val contactLocations: Map<String, Pair<Double, Double>> = emptyMap(),
    val voiceOnly: Boolean = false,
    val callHistoryNavigation: Flow<CallHistoryNavigation> = emptyFlow(),
    val manualSyncResult: Flow<SyncResult> = emptyFlow(),
    val networkStatusState: NetworkStatusUiState = NetworkStatusUiState(),
    val interfaceManagementState: InterfaceManagementState = InterfaceManagementState(),
    val isSharedInstance: Boolean = false,
    val sharedInstanceOnline: Boolean = true,
) {
    /**
     * Deterministic recomposition trigger the rendered composition reads; see
     * [RecompositionChurn]. Call [churn] between interactions (the default)
     * or suppress with `churn.withoutChurn { }`.
     */
    val churn = RecompositionChurn()

    /** Times `Render` ran; a churn must increment it (tests assert this). */
    var renderRuns: Int = 0

    /**
     * Forces one recomposition of the rendered screen and waits for it to
     * settle: the churn contract — recomposition must be observationally
     * silent except for changes the state itself requires. No-op inside
     * `churn.withoutChurn { }`.
     */
    fun churn(rule: ComposeTestRule) = rule.churn(churn)

    /**
     * Render the screen with this fixture's state. The callbacks the tests
     * record against are parameters; everything else gets the neutral value
     * the screen's own tests use.
     */
    @Composable
    fun Render(
        onChatClick: (peerHash: String, peerName: String) -> Unit = { _, _ -> },
        onThreadClick: (peerHash: String, peerName: String, threadIdHex: String, threadTitle: String?) -> Unit = { _, _, _, _ -> },
        onCallHistoryClick: (callAttemptId: String) -> Unit = {},
        onActiveCallHistoryClick: (callAttemptId: String, localIdentityHash: String, remoteIdentityHash: String, profileCode: Int) -> Unit = { _, _, _, _ -> },
        onViewPeerDetails: (peerHash: String) -> Unit = {},
        onLocateOnMap: (peerHash: String) -> Unit = {},
        onNavigateToQrScanner: () -> Unit = {},
        showFirstChatPanel: Boolean = false,
        onFirstChatPanelAction: () -> Unit = {},
        onExploreNetwork: () -> Unit = {},
        onNewCallClick: () -> Unit = {},
        onNewMessageClick: () -> Unit = {},
        onSyncNow: () -> Unit = {},
        onManageInterfaces: () -> Unit = {},
        onManageRelays: () -> Unit = {},
        onConnectionDiagnostics: () -> Unit = {},
        onSearchQueryChange: (String) -> Unit = {},
        onVoiceSearchQueryChange: (String) -> Unit = {},
        onSaveToContacts: (Conversation) -> Unit = {},
        onRemoveFromContacts: (String) -> Unit = {},
        onDeleteConversation: (String) -> Unit = {},
        onBlockUser: (
            peerHash: String,
            peerIdentityHash: String?,
            displayName: String?,
            deleteConversation: Boolean,
            blackholeEnabled: Boolean,
        ) -> Unit = { _, _, _, _, _ -> },
    ) {
        // Read so a churn bump recomposes the whole Render body, rebuilding
        // every parameter object the screen receives — the shape of the
        // ordinary state change a real caller's recomposition produces.
        @Suppress("UNUSED_EXPRESSION")
        churn.tick
        renderRuns++
        ChatsScreen(
            onChatClick = onChatClick,
            onCallHistoryClick = onCallHistoryClick,
            onActiveCallHistoryClick = onActiveCallHistoryClick,
            onThreadClick = onThreadClick,
            onViewPeerDetails = onViewPeerDetails,
            onLocateOnMap = onLocateOnMap,
            onNavigateToQrScanner = onNavigateToQrScanner,
            showFirstChatPanel = showFirstChatPanel,
            onFirstChatPanelAction = onFirstChatPanelAction,
            onExploreNetwork = onExploreNetwork,
            onNewCallClick = onNewCallClick,
            onNewMessageClick = onNewMessageClick,
            voiceOnly = voiceOnly,
            chatsState = ChatsState(conversations = conversations, isLoading = isLoading),
            searchQuery = searchQuery,
            selectedSegment = ChatsSegment.TEXT,
            voiceHistoryState = VoiceHistoryState(isLoading = false),
            isSyncing = isSyncing,
            syncProgress = SyncProgress.Idle,
            networkStatusState = networkStatusState,
            interfaceManagementState = interfaceManagementState,
            isSharedInstance = isSharedInstance,
            sharedInstanceOnline = sharedInstanceOnline,
            isTransportEnabled = false,
            threadsEnabled = threadsEnabled,
            expandedCards = expandedCards,
            callHistoryNavigation = callHistoryNavigation,
            manualSyncResult = manualSyncResult,
            contactToggleResult = emptyFlow<ContactToggleResult>(),
            isContactSaved = { MutableStateFlow(this.isContactSaved || it in this.savedPeers) },
            cardThreads = { MutableStateFlow(this.cardThreads) },
            getContactLocation = { this.contactLocations[it] },
            onSearchQueryChange = onSearchQueryChange,
            onVoiceSearchQueryChange = onVoiceSearchQueryChange,
            onSyncNow = onSyncNow,
            onManageInterfaces = onManageInterfaces,
            onManageRelays = onManageRelays,
            onConnectionDiagnostics = onConnectionDiagnostics,
            onSaveToContacts = onSaveToContacts,
            onRemoveFromContacts = onRemoveFromContacts,
            onDeleteConversation = onDeleteConversation,
            onBlockUser = onBlockUser,
        )
    }
}

