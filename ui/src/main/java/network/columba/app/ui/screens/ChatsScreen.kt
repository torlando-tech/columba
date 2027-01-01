package network.columba.app.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import network.columba.app.ui.R
import network.columba.app.domain.util.HexCodec
import network.columba.app.data.repository.Conversation
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.service.SyncProgress
import network.columba.app.viewmodel.CallHistoryNavigation
import network.columba.app.viewmodel.ChatsState
import network.columba.app.viewmodel.InterfaceManagementState
import network.columba.app.viewmodel.NetworkIndicatorState
import network.columba.app.viewmodel.NetworkStatusUiState
import network.columba.app.viewmodel.networkIndicatorState
import network.columba.app.viewmodel.VoiceHistoryState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import network.columba.app.ui.components.NetworkStatusBottomSheet
import network.columba.app.ui.components.ScrollableAlertDialog
import network.columba.app.ui.model.ChatCardThreadsUi
import network.columba.app.navigation.NEW_THREAD_ARG
import androidx.compose.ui.res.pluralStringResource
import network.columba.app.rns.api.util.toHex
import network.columba.app.service.SyncResult
import network.columba.app.ui.components.ProfileIcon
import network.columba.app.ui.components.SearchFilterSummary
import network.columba.app.ui.components.SearchNoResultsState
import network.columba.app.ui.components.SearchableTopAppBar
import network.columba.app.ui.components.StarToggleButton
import network.columba.app.ui.components.SyncStatusBottomSheet
import network.columba.app.ui.components.simpleVerticalScrollbar
import network.columba.app.viewmodel.ChatsSegment
import network.columba.app.viewmodel.ContactToggleResult
import network.columba.app.viewmodel.messageResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatsScreen(
    onChatClick: (peerHash: String, peerName: String) -> Unit = { _, _ -> },
    onCallHistoryClick: (callAttemptId: String) -> Unit = {},
    onActiveCallHistoryClick: (
        callAttemptId: String,
        localIdentityHash: String,
        remoteIdentityHash: String,
        profileCode: Int,
    ) -> Unit = { _, _, _, _ -> },
    onThreadClick: (peerHash: String, peerName: String, threadIdHex: String, threadTitle: String?) -> Unit =
        { _, _, _, _ -> },
    onViewPeerDetails: (peerHash: String) -> Unit = {},
    onLocateOnMap: (peerHash: String) -> Unit = {},
    onNavigateToQrScanner: () -> Unit = {},
    onNewCallClick: () -> Unit = {},
    onNewMessageClick: () -> Unit = {},
    // First-chat guidance (first-message plan §3): shown only for the active
    // identity's first-use Text state after loading. Any panel action marks
    // the panel used so it never replays after chats are deleted.
    showFirstChatPanel: Boolean = false,
    firstUseCard: (@Composable () -> Unit)? = null,
    onFirstChatPanelAction: () -> Unit = {},
    onExploreNetwork: () -> Unit = {},
    // Dedicated phone-tab mode: renders the Voice view directly, without the
    // Text|Voice segment selector (see NavTab.VOICE / AppDestination.VOICE_CALLS).
    voiceOnly: Boolean = false,
    // ---- state (collected from :app ViewModels at the call site) ----
    chatsState: ChatsState = ChatsState(),
    searchQuery: String = "",
    voiceSearchQuery: String = "",
    selectedSegment: ChatsSegment = ChatsSegment.TEXT,
    voiceHistoryState: VoiceHistoryState = VoiceHistoryState(),
    isSyncing: Boolean = false,
    syncProgress: SyncProgress = SyncProgress.Idle,
    networkStatusState: NetworkStatusUiState = NetworkStatusUiState(),
    interfaceManagementState: InterfaceManagementState = InterfaceManagementState(),
    isSharedInstance: Boolean = false,
    sharedInstanceOnline: Boolean = true,
    draftsMap: Map<String, String> = emptyMap(),
    isTransportEnabled: Boolean = false,
    threadsEnabled: Boolean = false,
    expandedCards: Set<String> = emptySet(),
    hasPendingSharedText: Boolean = false,
    hasPendingSharedImages: Boolean = false,
    // ---- event flows (side effects stay in the screen; call site forwards the VM flows) ----
    callHistoryNavigation: Flow<CallHistoryNavigation> = emptyFlow(),
    manualSyncResult: Flow<SyncResult> = emptyFlow(),
    contactToggleResult: Flow<ContactToggleResult> = emptyFlow(),
    // ---- per-card flows (call site forwards the VM's per-peer flows) ----
    isContactSaved: (String) -> StateFlow<Boolean> = { MutableStateFlow(false) },
    cardThreads: (String) -> StateFlow<ChatCardThreadsUi> = { MutableStateFlow(ChatCardThreadsUi()) },
    getContactLocation: suspend (String) -> Pair<Double, Double>? = { null },
    // ---- actions (call site forwards to the ChatsViewModel) ----
    onSearchQueryChange: (String) -> Unit = {},
    onVoiceSearchQueryChange: (String) -> Unit = {},
    onSegmentSelected: (ChatsSegment) -> Unit = {},
    onSyncNow: () -> Unit = {},
    onManageInterfaces: () -> Unit = {},
    onManageRelays: () -> Unit = {},
    onConnectionDiagnostics: () -> Unit = {},
    onRecordClick: (CallHistoryRecord) -> Unit = {},
    onRetryVoiceHistory: () -> Unit = {},
    onSaveToContacts: (Conversation) -> Unit = {},
    onRemoveFromContacts: (String) -> Unit = {},
    onMarkAsUnread: (String) -> Unit = {},
    onDeleteConversation: (String) -> Unit = {},
    onClearCallHistory: () -> Unit = {},
    onBlockUser: (
        peerHash: String,
        peerIdentityHash: String?,
        displayName: String?,
        deleteConversation: Boolean,
        blackholeEnabled: Boolean,
    ) -> Unit = { _, _, _, _, _ -> },
    onSetCardExpanded: (peerHash: String, expanded: Boolean) -> Unit = { _, _ -> },
    onRenameThread: (peerHash: String, threadIdHex: String, title: String?) -> Unit = { _, _, _ -> },
    onMarkThreadRead: (peerHash: String, threadIdHex: String) -> Unit = { _, _ -> },
    onArchiveThreads: (peerHash: String, threadIdHexes: List<String>) -> Unit = { _, _ -> },
    onUnarchiveThreads: (peerHash: String, threadIdHexes: List<String>) -> Unit = { _, _ -> },
    onDeleteThread: (peerHash: String, threadIdHex: String) -> Unit = { _, _ -> },
    onAssignSharedText: (peerHash: String) -> Unit = {},
    onAssignSharedImages: (peerHash: String) -> Unit = {},
    // The identity QR dialog is still :app-resident (IdentityQrCodeDialogContent);
    // the screen owns *when* it shows, the call site supplies *what* renders.
    identityQrDialog: @Composable (onDismiss: () -> Unit) -> Unit = { _ -> },
) {
    val effectiveSegment = if (voiceOnly) ChatsSegment.VOICE else selectedSegment
    var isSearching by remember { mutableStateOf(false) }

    // M3: back collapses the search surface before it can pop the tab. The
    // query stays live (and stays visible via SearchFilterSummary below the
    // segment selector), matching a collapsed search bar that keeps its text.
    BackHandler(enabled = isSearching) { isSearching = false }

    val context = LocalContext.current

    val listState = rememberLazyListState()
    val voiceListState = rememberLazyListState()

    // Delete/Block dialog state (context menu state is now per-card)
    var selectedConversation by remember { mutableStateOf<Conversation?>(null) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showBlockDialog by remember { mutableStateOf(false) }
    var showVoiceActions by remember { mutableStateOf(false) }
    var showClearCallHistoryDialog by remember { mutableStateOf(false) }

    // Sync status bottom sheet state
    var showSyncStatusSheet by remember { mutableStateOf(false) }
    val syncStatusSheetState = rememberModalBottomSheetState()
    var showNetworkStatusSheet by remember { mutableStateOf(false) }
    val networkStatusSheetState = rememberModalBottomSheetState()

    // Threads P2: thread sheet opened from a card ("View all")
    var threadSheetConversation by remember { mutableStateOf<Conversation?>(null) }

    // QR code state
    var showQrBottomSheet by remember { mutableStateOf(false) }
    var showQrCodeDialog by remember { mutableStateOf(false) }

    // A real conversation is proof that first-use guidance is no longer needed,
    // including conversations arriving from other devices and the first send.
    LaunchedEffect(chatsState.conversations, showFirstChatPanel) {
        if (showFirstChatPanel && chatsState.conversations.isNotEmpty()) {
            onFirstChatPanelAction()
        }
    }

    LaunchedEffect(callHistoryNavigation) {
        callHistoryNavigation.collect { destination ->
            when (destination) {
                is network.columba.app.viewmodel.CallHistoryNavigation.Details ->
                    onCallHistoryClick(destination.callAttemptId)
                is network.columba.app.viewmodel.CallHistoryNavigation.ActiveCall ->
                    onActiveCallHistoryClick(
                        destination.callAttemptId,
                        destination.localIdentityHash,
                        destination.remoteIdentityHash,
                        destination.profileCode,
                    )
            }
        }
    }

    // Observe manual sync results and show Toast
    LaunchedEffect(Unit) {
        manualSyncResult.collect { result ->
            val message =
                when (result) {
                    is SyncResult.Success ->
                        if (result.messagesReceived > 0) {
                            context.getString(R.string.messaging_sync_complete_count, result.messagesReceived)
                        } else {
                            context.getString(R.string.messaging_sync_complete)
                        }
                    is SyncResult.Error -> context.getString(R.string.messaging_sync_failed, result.message.resolve(context))
                    is SyncResult.NoRelay -> context.getString(R.string.messaging_sync_no_relay)
                    is SyncResult.Timeout -> context.getString(R.string.messaging_sync_timeout)
                }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        contactToggleResult.collect { result ->
            val message =
                when (result) {
                    ContactToggleResult.Added -> context.getString(R.string.chats_saved_contact)
                    ContactToggleResult.Removed -> context.getString(R.string.chats_removed_contact)
                    is ContactToggleResult.Error ->
                        result.detail ?: context.getString(result.reason.messageResource())
                }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }

    Scaffold(
        topBar = {
            Column {
                SearchableTopAppBar(
                title = stringResource(
                    if (voiceOnly) R.string.chats_segment_voice else R.string.chats_title,
                ),
                subtitle = null,
                isSearching = isSearching,
                searchQuery = if (effectiveSegment == ChatsSegment.TEXT) searchQuery else voiceSearchQuery,
                onSearchQueryChange = {
                    if (effectiveSegment == ChatsSegment.TEXT) onSearchQueryChange(it) else onVoiceSearchQueryChange(it)
                },
                onSearchToggle = { isSearching = !isSearching },
                searchPlaceholder =
                    stringResource(
                        if (effectiveSegment == ChatsSegment.TEXT) {
                            R.string.search_conversations_placeholder
                        } else {
                            R.string.search_call_history_placeholder
                        },
                    ),
                additionalActions = {
                    if (effectiveSegment == ChatsSegment.TEXT) {
                        val indicator = networkIndicatorState(networkStatusState.readiness, interfaceManagementState)
                        val indicatorIcon =
                            when (indicator) {
                                NetworkIndicatorState.ONLINE -> Icons.Default.Wifi
                                NetworkIndicatorState.LORA_ONLY ->
                                    ImageVector.vectorResource(com.composables.icons.lucide.R.drawable.lucide_ic_antenna)
                                NetworkIndicatorState.STARTING, NetworkIndicatorState.CONNECTING -> Icons.Default.Sync
                                NetworkIndicatorState.UNKNOWN, NetworkIndicatorState.OFFLINE -> Icons.Default.WifiOff
                            }
                        val indicatorDescription =
                            when (indicator) {
                                NetworkIndicatorState.UNKNOWN -> stringResource(R.string.network_status_readiness_unknown)
                                NetworkIndicatorState.STARTING -> stringResource(R.string.network_status_readiness_initializing)
                                NetworkIndicatorState.CONNECTING -> stringResource(R.string.network_status_readiness_connecting)
                                NetworkIndicatorState.ONLINE -> stringResource(R.string.network_status_indicator_online)
                                NetworkIndicatorState.LORA_ONLY -> stringResource(R.string.network_status_indicator_lora_only)
                                NetworkIndicatorState.OFFLINE -> stringResource(R.string.network_status_indicator_offline)
                            }
                        IconButton(onClick = { showNetworkStatusSheet = true }) {
                            Icon(
                                imageVector = indicatorIcon,
                                contentDescription = stringResource(R.string.network_status_open),
                                modifier =
                                    Modifier.semantics {
                                        stateDescription = indicatorDescription
                                    },
                            )
                        }
                    // QR Code button
                    IconButton(onClick = { showQrBottomSheet = true }) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = stringResource(R.string.chats_qr_code),
                        )
                    }
                    // Sync button - shows spinner during sync, tapping opens status sheet
                    IconButton(
                        onClick = {
                            if (isSyncing) {
                                showSyncStatusSheet = true
                            } else {
                                onSyncNow()
                            }
                        },
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(24.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.messaging_sync_messages),
                            )
                        }
                    }
                    } else {
                        // New call button — manual destination entry (Voice subtab only)
                        IconButton(onClick = onNewCallClick) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = stringResource(R.string.new_call_title),
                            )
                        }
                        IconButton(onClick = { showVoiceActions = true }) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = stringResource(R.string.call_history_more_actions),
                            )
                        }
                        DropdownMenu(
                            expanded = showVoiceActions,
                            onDismissRequest = { showVoiceActions = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.call_history_clear)) },
                                onClick = {
                                    showVoiceActions = false
                                    showClearCallHistoryDialog = true
                                },
                            )
                        }
                    }
                },
            )
                if (!voiceOnly) {
                    ChatsSegmentSelector(
                        selected = selectedSegment,
                        onSelected = {
                            onSegmentSelected(it)
                            isSearching = false
                        },
                    )
                }
                // Dismissing the search bar must not strand the filter: the
                // query outlives the bar in the view model (and survives process
                // death for the voice segment), so surface it as a removable
                // chip next to the list it filters.
                if (!isSearching) {
                    val activeQuery =
                        if (effectiveSegment == ChatsSegment.TEXT) searchQuery else voiceSearchQuery
                    SearchFilterSummary(
                        query = activeQuery.trim(),
                        matchCount =
                            if (effectiveSegment == ChatsSegment.TEXT) {
                                chatsState.conversations.size.takeUnless { chatsState.isLoading }
                            } else {
                                voiceHistoryState.records.size.takeUnless { voiceHistoryState.isLoading }
                            },
                        onClearSearch = {
                            if (effectiveSegment == ChatsSegment.TEXT) {
                                onSearchQueryChange("")
                            } else {
                                onVoiceSearchQueryChange("")
                            }
                        },
                    )
                }
            }
        },
    ) { paddingValues ->
        val isVoiceSegment = effectiveSegment == ChatsSegment.VOICE
        // The Scaffold FAB slot misplaces the FAB in this nested-nav
        // layout (the Contacts FAB lands in the top bar too), so overlay
        // it manually in the bottom corner, clear of the bottom bar.
        Box(modifier = Modifier.fillMaxSize()) {
            if (isVoiceSegment) {
                VoiceHistoryContent(
                    state = voiceHistoryState,
                    onRecordClick = onRecordClick,
                    onRetry = onRetryVoiceHistory,
                    searchQuery = voiceSearchQuery.trim(),
                    onClearSearch = { onVoiceSearchQueryChange("") },
                    listState = voiceListState,
                    modifier =
                        Modifier
                            .padding(paddingValues)
                            .consumeWindowInsets(paddingValues)
                )
            } else {
        // Only show loading spinner when loading AND list is empty
        // This prevents flickering when data updates while content is displayed
        when {
            chatsState.isLoading && chatsState.conversations.isEmpty() -> {
                LoadingConversationsState(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                )
            }
            !chatsState.isLoading && chatsState.conversations.isEmpty() && searchQuery.isNotBlank() -> {
                SearchNoResultsState(
                    query = searchQuery.trim(),
                    titleRes = R.string.search_no_results_title_conversations,
                    onClearSearch = { onSearchQueryChange("") },
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                )
            }
            !chatsState.isLoading && chatsState.conversations.isEmpty() && showFirstChatPanel -> {
                FirstChatPanel(
                    onScanQrCode = {
                        onFirstChatPanelAction()
                        onNavigateToQrScanner()
                    },
                    onEnterAddress = {
                        onFirstChatPanelAction()
                        onNewMessageClick()
                    },
                    onShareMyAddress = {
                        onFirstChatPanelAction()
                        showQrCodeDialog = true
                    },
                    onExploreNetwork = {
                        onFirstChatPanelAction()
                        onExploreNetwork()
                    },
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                )
            }
            !chatsState.isLoading && chatsState.conversations.isEmpty() -> {
                EmptyChatsState(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues),
                )
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                            .consumeWindowInsets(paddingValues)
                            .simpleVerticalScrollbar(listState),
                    // Bottom clearance is owned by MainActivity's NavHost inset;
                    // only content spacing remains here.
                    contentPadding =
                        PaddingValues(
                            start = 16.dp,
                            top = 16.dp,
                            end = 16.dp,
                            bottom = 16.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    val browsing = !isSearching && searchQuery.isBlank()
                    items(chatsState.conversations, key = { it.peerHash }) { conversation ->
                        // Keep the first key stable when first-use evidence arrives after the list.
                        // Otherwise LazyColumn anchors to the old row and hides the card above it.
                        if (firstUseCard != null && browsing &&
                            conversation.peerHash == chatsState.conversations.first().peerHash
                        ) {
                            firstUseCard()
                            Spacer(Modifier.height(12.dp))
                        }
                        // Per-card state for context menu
                        val hapticFeedback = LocalHapticFeedback.current
                        var showMenu by remember { mutableStateOf(false) }
                        val isSaved by isContactSaved(conversation.peerHash).collectAsStateWithLifecycle()
                        var contactLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }

                        // Fetch contact location when menu opens; clear on close
                        LaunchedEffect(showMenu) {
                            if (showMenu) {
                                contactLocation = getContactLocation(conversation.peerHash)
                            } else {
                                contactLocation = null
                            }
                        }

                        val draftText = draftsMap[conversation.peerHash]

                        // Threads P2: per-card thread bundle (expanding card + sheet).
                        val threadsUi: ChatCardThreadsUi? =
                            if (threadsEnabled) {
                                cardThreads(conversation.peerHash).collectAsStateWithLifecycle().value
                            } else {
                                null
                            }
                        val isCardExpanded = conversation.peerHash in expandedCards

                        // The card preview is the conversation row's `lastMessage`,
                        // and that row records which thread the previewed message
                        // came from, so a tap opens the surface the preview belongs
                        // to. A Main draft replaces the preview (the chat list only
                        // previews Main drafts), so a draft opens Main where the user
                        // left it. With threads off the app has one flat list, so the
                        // card names no thread.
                        val cardTargetThreadHex =
                            if (threadsEnabled && draftText == null) {
                                conversation.lastMessageThreadId?.toHex()
                            } else {
                                null
                            }
                        // Title of the tapped thread, carried through the route so
                        // the messaging screen's pill can name it from the very
                        // first frame instead of flashing "Main"/"New thread".
                        val threadTitleFor: (String) -> String? = { threadIdHex ->
                            threadsUi?.sheet?.allRows?.firstOrNull { it.threadIdHex == threadIdHex }?.displayTitle
                        }
                        val openConversation: (threadIdHex: String?) -> Unit = { threadIdHex ->
                            if (hasPendingSharedText) {
                                onAssignSharedText(conversation.peerHash)
                            }
                            if (hasPendingSharedImages) {
                                onAssignSharedImages(conversation.peerHash)
                            }
                            if (threadIdHex != null) {
                                onThreadClick(
                                    conversation.peerHash,
                                    conversation.displayName,
                                    threadIdHex,
                                    threadTitleFor(threadIdHex),
                                )
                            } else {
                                onChatClick(conversation.peerHash, conversation.displayName)
                            }
                        }

                        // Wrap card and menu in Box to anchor menu to card
                        Box(modifier = Modifier.fillMaxWidth()) {
                            ConversationCard(
                                conversation = conversation,
                                isSaved = isSaved,
                                draftText = draftText,
                                onClick = { openConversation(cardTargetThreadHex) },
                                onMainRowClick = { openConversation(null) },
                                onLongPress = {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    showMenu = true
                                },
                                onStarClick = {
                                    if (isSaved) {
                                        onRemoveFromContacts(conversation.peerHash)
                                    } else {
                                        onSaveToContacts(conversation)
                                    }
                                    showMenu = false
                                },
                                threadsUi = threadsUi,
                                isExpanded = isCardExpanded,
                                onToggleExpand = {
                                    onSetCardExpanded(
                                        conversation.peerHash,
                                        !isCardExpanded,
                                    )
                                },
                                onThreadRowClick = { threadIdHex ->
                                    onThreadClick(
                                        conversation.peerHash,
                                        conversation.displayName,
                                        threadIdHex,
                                        threadTitleFor(threadIdHex),
                                    )
                                },
                                onViewAllThreads = {
                                    threadSheetConversation = conversation
                                },
                            )

                            // Context menu anchored to this card
                            ConversationContextMenu(
                                expanded = showMenu,
                                onDismiss = { showMenu = false },
                                isSaved = isSaved,
                                onSaveToContacts = {
                                    onSaveToContacts(conversation)
                                    showMenu = false
                                },
                                onRemoveFromContacts = {
                                    onRemoveFromContacts(conversation.peerHash)
                                    showMenu = false
                                },
                                onMarkAsUnread = {
                                    onMarkAsUnread(conversation.peerHash)
                                    showMenu = false
                                    Toast.makeText(context, context.getString(R.string.chats_marked_unread), Toast.LENGTH_SHORT).show()
                                },
                                onDeleteConversation = {
                                    showMenu = false
                                    selectedConversation = conversation
                                    showDeleteDialog = true
                                },
                                onViewDetails = {
                                    showMenu = false
                                    onViewPeerDetails(conversation.peerHash)
                                },
                                hasLocation = contactLocation != null,
                                onLocateOnMap = {
                                    showMenu = false
                                    onLocateOnMap(conversation.peerHash)
                                },
                                onBlockUser = {
                                    showMenu = false
                                    selectedConversation = conversation
                                    showBlockDialog = true
                                },
                            )
                        }
                    }

                    // Bottom spacing for navigation bar (fixed height since M3 NavigationBar consumes the insets)
                    item {
                        Spacer(modifier = Modifier.height(100.dp))
                    }
                }
            }
        }
        }

            if (showFirstChatPanel && !isVoiceSegment) {
                // First use: extended FAB names the action (mockup `chats.png`).
                // Collapses to the plain + once the panel is used.
                ExtendedFloatingActionButton(
                    onClick = {
                        onFirstChatPanelAction()
                        onNewMessageClick()
                    },
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(paddingValues)
                            .padding(end = 16.dp, bottom = 16.dp),
                    text = { Text(stringResource(R.string.new_message_title)) },
                    icon = {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                        )
                    },
                )
            } else {
                FloatingActionButton(
                    onClick = if (isVoiceSegment) onNewCallClick else onNewMessageClick,
                    modifier =
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(paddingValues)
                            // FAB clearance only: the NavHost inset ends at the
                            // bottom bar's top edge.
                            .padding(end = 16.dp, bottom = 16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription =
                            stringResource(
                                if (isVoiceSegment) R.string.new_call_title else R.string.new_message_title,
                            ),
                    )
                }
            }
        }

        if (showClearCallHistoryDialog) {
            ScrollableAlertDialog(
                onDismissRequest = { showClearCallHistoryDialog = false },
                title = { Text(stringResource(R.string.call_history_clear_title)) },
                text = { Text(stringResource(R.string.call_history_clear_message)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            onClearCallHistory()
                            showClearCallHistoryDialog = false
                        },
                    ) { Text(stringResource(R.string.delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { showClearCallHistoryDialog = false }) {
                        Text(stringResource(R.string.cancel))
                    }
                },
            )
        }

        // Delete confirmation dialog
        val conversationToDelete = selectedConversation
        if (showDeleteDialog && conversationToDelete != null) {
            DeleteConversationDialog(
                peerName = conversationToDelete.displayName,
                onConfirm = {
                    val deletedName = conversationToDelete.displayName
                    onDeleteConversation(conversationToDelete.peerHash)
                    showDeleteDialog = false
                    selectedConversation = null
                    Toast.makeText(context, context.getString(R.string.chats_deleted_conversation, deletedName), Toast.LENGTH_SHORT).show()
                },
                onDismiss = {
                    showDeleteDialog = false
                },
            )
        }

        // Block user confirmation dialog
        val conversationToBlock = selectedConversation
        if (showBlockDialog && conversationToBlock != null) {
            BlockUserDialog(
                peerName = conversationToBlock.displayName,
                isTransportEnabled = isTransportEnabled,
                onConfirm = { deleteMessages, blackholeEnabled ->
                    onBlockUser(
                        conversationToBlock.peerHash,
                        conversationToBlock.peerPublicKey?.let {
                            network.columba.app.data.util.HashUtils
                                .computeIdentityHash(it)
                        },
                        conversationToBlock.displayName,
                        deleteMessages,
                        blackholeEnabled,
                    )
                    showBlockDialog = false
                    selectedConversation = null
                    Toast.makeText(context, context.getString(R.string.messaging_blocked_user, conversationToBlock.displayName), Toast.LENGTH_SHORT).show()
                },
                onDismiss = {
                    showBlockDialog = false
                },
            )
        }

        // Sync status bottom sheet - shows real-time propagation sync progress
        if (showSyncStatusSheet) {
            SyncStatusBottomSheet(
                syncProgress = syncProgress,
                onDismiss = { showSyncStatusSheet = false },
                sheetState = syncStatusSheetState,
            )
        }

        if (showNetworkStatusSheet) {
            NetworkStatusBottomSheet(
                state = networkStatusState,
                interfaceState = interfaceManagementState,
                manageInterfacesEnabled = !(isSharedInstance && sharedInstanceOnline),
                sheetState = networkStatusSheetState,
                onDismiss = { showNetworkStatusSheet = false },
                onCheckNow = onSyncNow,
                onManageInterfaces = onManageInterfaces,
                onManageRelays = onManageRelays,
                onConnectionDiagnostics = onConnectionDiagnostics,
            )
        }

        // Threads P2: thread sheet ("View all (N)" from an expanding card).
        val sheetConversation = threadSheetConversation
        if (sheetConversation != null) {
            val sheetThreads by cardThreads(sheetConversation.peerHash).collectAsStateWithLifecycle()
            ThreadSheet(
                state = sheetThreads.sheet,
                onDismiss = { threadSheetConversation = null },
                onThreadClick = { threadIdHex ->
                    threadSheetConversation = null
                    val title = sheetThreads.sheet.allRows.firstOrNull { it.threadIdHex == threadIdHex }?.displayTitle
                    onThreadClick(sheetConversation.peerHash, sheetConversation.displayName, threadIdHex, title)
                },
                onMainClick = {
                    threadSheetConversation = null
                    // Empty thread id = conversation Main (no `threadId` route argument).
                    onThreadClick(sheetConversation.peerHash, sheetConversation.displayName, "", null)
                },
                onCreateThread = {
                    threadSheetConversation = null
                    onThreadClick(sheetConversation.peerHash, sheetConversation.displayName, NEW_THREAD_ARG, null)
                },
                onRename = { threadIdHex, newTitle ->
                    onRenameThread(sheetConversation.peerHash, threadIdHex, newTitle)
                },
                onMarkRead = { threadIdHex ->
                    onMarkThreadRead(sheetConversation.peerHash, threadIdHex)
                },
                onArchive = { threadIdHexes ->
                    onArchiveThreads(sheetConversation.peerHash, threadIdHexes)
                },
                onUnarchive = { threadIdHexes ->
                    onUnarchiveThreads(sheetConversation.peerHash, threadIdHexes)
                },
                // No message screen is open here: undo restores the archive
                // state only (there is nothing to re-open).
                onReopenThread = {},
                onDelete = { threadIdHex ->
                    onDeleteThread(sheetConversation.peerHash, threadIdHex)
                },
            )
        }

        // QR Code bottom sheet
        if (showQrBottomSheet) {
            network.columba.app.ui.components.QrCodeBottomSheet(
                onDismiss = { showQrBottomSheet = false },
                onScanQrCode = { onNavigateToQrScanner() },
                onShowQrCode = { showQrCodeDialog = true },
            )
        }

        // QR Code dialog - rendered by the :app call site (the dialog content is
        // still :app-resident); the screen only decides when it is shown.
        if (showQrCodeDialog) {
            identityQrDialog { showQrCodeDialog = false }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ConversationCard(
    conversation: Conversation,
    isSaved: Boolean = false,
    draftText: String? = null,
    onClick: () -> Unit = {},
    onMainRowClick: () -> Unit = onClick,
    onLongPress: () -> Unit = {},
    onStarClick: () -> Unit = {},
    threadsUi: ChatCardThreadsUi? = null,
    isExpanded: Boolean = false,
    onToggleExpand: () -> Unit = {},
    onThreadRowClick: (threadIdHex: String) -> Unit = {},
    onViewAllThreads: () -> Unit = {},
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors =
            CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
    ) {
        Box {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = onClick,
                            onLongClick = onLongPress,
                        )
                        .padding(16.dp)
                        .padding(end = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Profile icon with identicon fallback
                Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                    ProfileIcon(
                        iconName = conversation.iconName,
                        foregroundColor = conversation.iconForegroundColor,
                        backgroundColor = conversation.iconBackgroundColor,
                        size = 56.dp,
                        fallbackHash = conversation.peerPublicKey ?: HexCodec.decodeChunkedPadded(conversation.peerHash),
                    )
                    // Unread badge (top-right)
                    if (conversation.unreadCount > 0) {
                        Badge(
                            modifier =
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 4.dp, y = (-4).dp),
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        ) {
                            Text(
                                text = if (conversation.unreadCount > 99) "99+" else conversation.unreadCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    // Saved contact badge (bottom-right)
                    if (isSaved) {
                        Box(
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset(x = 4.dp, y = 4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.tertiaryContainer),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Star,
                                contentDescription = stringResource(R.string.chats_saved_contact),
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier =
                                    Modifier
                                        .size(16.dp)
                                        .align(Alignment.Center),
                            )
                        }
                    }
                }

                // Conversation info
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .align(Alignment.CenterVertically),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    // Display name (nickname > announce name > peer name > hash)
                    Text(
                        text = conversation.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (conversation.unreadCount > 0) FontWeight.Bold else FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )

                    // Last message preview (or draft indicator)
                    val draftPrefix = stringResource(R.string.chats_draft_prefix)
                    if (draftText != null) {
                        Text(
                            text =
                                buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            color = MaterialTheme.colorScheme.error,
                                            fontStyle = FontStyle.Italic,
                                        ),
                                    ) {
                                        append(draftPrefix)
                                    }
                                    withStyle(
                                        SpanStyle(
                                            fontStyle = FontStyle.Italic,
                                        ),
                                    ) {
                                        append(draftText)
                                    }
                                },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Text(
                            text = conversation.lastMessage,
                            style = MaterialTheme.typography.bodyMedium,
                            color =
                                if (conversation.unreadCount > 0) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            fontWeight = if (conversation.unreadCount > 0) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Timestamp
                Text(
                    text = formatTimestamp(context, conversation.lastMessageTimestamp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Top),
                )
            }

            // Star button overlay
            StarToggleButton(
                isStarred = isSaved,
                onClick = onStarClick,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
            )
        }

        // Threads P2: expanding card (spec §6.1). The toggle row shows when
        // the contact has threads; expansion state is a per-card preference.
        val bundle = threadsUi
        if (bundle != null && bundle.sheet.totalThreadCount > 0) {
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            if (isExpanded) {
                // Main first — always the anchor conversation of the card.
                ChatCardThreadRow(
                    title = stringResource(R.string.thread_row_main),
                    // Main's own preview/unread: the conversation row may carry a
                    // thread message, which opening Main cannot show.
                    preview = bundle.sheet.main.preview,
                    timestamp = bundle.sheet.main.timestamp,
                    unreadCount = bundle.sheet.main.unreadCount,
                    // Explicit Main row: the card body may target another thread.
                    onClick = onMainRowClick,
                )
                bundle.nonArchived.take(2).forEach { row ->
                    ChatCardThreadRow(
                        title = row.displayTitle ?: stringResource(R.string.thread_untitled),
                        preview = row.preview,
                        timestamp = row.timestamp,
                        unreadCount = row.unreadCount,
                        onClick = { onThreadRowClick(row.threadIdHex) },
                    )
                }
                if (bundle.sheet.totalThreadCount > bundle.nonArchived.take(2).size) {
                    TextButton(
                        onClick = onViewAllThreads,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.thread_view_all, bundle.sheet.totalThreadCount),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            // The card reveals active + dormant threads only, so its count
            // says the same. Counting archived rows here promised content the
            // control never shows (5 threads, 4 of them behind the sheet's
            // Archived footer); when nothing is unarchived the label names the
            // archive instead of reading "0 threads".
            val nonArchivedCount = bundle.nonArchived.size
            val archivedCount = bundle.sheet.archived.size
            val onlyArchived = nonArchivedCount == 0 && archivedCount > 0
            // An archive-only card has nothing to expand into, so the row opens
            // the sheet instead — unless it is already open, where collapse
            // must stay reachable (the rows on it can still be dismissed).
            val opensSheet = onlyArchived && !isExpanded
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable { if (opensSheet) onViewAllThreads() else onToggleExpand() }
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                        if (onlyArchived) {
                            pluralStringResource(
                                R.plurals.thread_card_archived_count,
                                archivedCount,
                                archivedCount,
                            )
                        } else {
                            pluralStringResource(
                                R.plurals.thread_card_thread_count,
                                nonArchivedCount,
                                nonArchivedCount,
                            )
                        },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector =
                        if (isExpanded) {
                            Icons.Default.ExpandLess
                        } else {
                            Icons.Default.ExpandMore
                        },
                    contentDescription =
                        stringResource(
                            when {
                                // Nothing to expand: the row opens the sheet,
                                // where the Archived section lives.
                                opensSheet -> R.string.thread_open_archived
                                isExpanded -> R.string.thread_collapse_threads
                                else -> R.string.thread_expand_threads
                            },
                        ),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** One row inside the expanding chat card (Main row or a thread row). */
@Composable
private fun ChatCardThreadRow(
    title: String,
    preview: String,
    timestamp: Long,
    unreadCount: Int,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (unreadCount > 0) {
            Box(
                modifier =
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
            )
        }
        Text(
            text = preview,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = formatTimestamp(context, timestamp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun ConversationContextMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    isSaved: Boolean,
    onSaveToContacts: () -> Unit,
    onRemoveFromContacts: () -> Unit,
    onMarkAsUnread: () -> Unit,
    onDeleteConversation: () -> Unit,
    onViewDetails: () -> Unit,
    hasLocation: Boolean = false,
    onLocateOnMap: () -> Unit = {},
    onBlockUser: () -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 3.dp,
        offset = DpOffset(x = 8.dp, y = 0.dp),
    ) {
        // Save/Remove from contacts
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = if (isSaved) Icons.Default.Star else Icons.Default.StarBorder,
                    contentDescription = null,
                    tint = if (isSaved) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            },
            text = {
                Text(if (isSaved) stringResource(R.string.chats_remove_from_contacts) else stringResource(R.string.chats_save_to_contacts))
            },
            onClick = {
                if (isSaved) {
                    onRemoveFromContacts()
                } else {
                    onSaveToContacts()
                }
            },
        )

        HorizontalDivider()

        // Mark as unread
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.MarkEmailUnread,
                    contentDescription = null,
                )
            },
            text = {
                Text(stringResource(R.string.chats_mark_unread))
            },
            onClick = onMarkAsUnread,
        )

        // View details
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Info,
                    contentDescription = null,
                )
            },
            text = {
                Text(stringResource(R.string.chats_view_peer_details))
            },
            onClick = onViewDetails,
        )

        // Locate on map (only shown if contact has a known location)
        if (hasLocation) {
            DropdownMenuItem(
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Map,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                text = {
                    Text(stringResource(R.string.locate_on_map))
                },
                onClick = onLocateOnMap,
            )
        }

        HorizontalDivider()

        // Delete conversation
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.chats_delete_conversation),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            onClick = onDeleteConversation,
        )

        // Block user
        DropdownMenuItem(
            leadingIcon = {
                Icon(
                    imageVector = Icons.Default.Block,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.messaging_block_user),
                    color = MaterialTheme.colorScheme.error,
                )
            },
            onClick = onBlockUser,
        )
    }
}

@Composable
fun DeleteConversationDialog(
    peerName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Delete,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(stringResource(R.string.chats_delete_conversation_confirm))
        },
        text = {
            Text(stringResource(R.string.chats_delete_conversation_body, peerName))
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.delete))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun BlockUserDialog(
    peerName: String,
    isTransportEnabled: Boolean = false,
    onConfirm: (deleteMessages: Boolean, blackholeEnabled: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var deleteMessages by remember { mutableStateOf(false) }
    var blackholeEnabled by remember { mutableStateOf(false) }

    ScrollableAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.Block,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
            )
        },
        title = {
            Text(stringResource(R.string.chats_block_title, peerName))
        },
        text = {
            Column {
                Text(stringResource(R.string.chats_block_body))
                Spacer(modifier = Modifier.height(16.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = deleteMessages,
                        onCheckedChange = { deleteMessages = it },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.chats_block_delete_messages),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Checkbox(
                        checked = blackholeEnabled,
                        onCheckedChange = { blackholeEnabled = it },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.chats_block_blackhole),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (blackholeEnabled && !isTransportEnabled) {
                    Text(
                        text = stringResource(R.string.chats_block_transport_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 48.dp, top = 4.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(deleteMessages, blackholeEnabled) },
                colors =
                    ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
            ) {
                Text(stringResource(R.string.chats_block_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
fun LoadingConversationsState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(48.dp),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.chats_loading_conversations),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * First-chat guidance panel (first-message plan §3, mockup `chats.png`).
 * Shown only for the active identity's first-use Text state after loading,
 * when there are no conversations yet. Routes: scan → QR scanner, enter
 * address → New message, share → active identity's address sheet, explore →
 * Contacts → Network. All actions work offline.
 */
@Composable
fun FirstChatPanel(
    onScanQrCode: () -> Unit,
    onEnterAddress: () -> Unit,
    onShareMyAddress: () -> Unit,
    onExploreNetwork: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier.verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = stringResource(R.string.first_chat_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.first_chat_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(16.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column {
                FirstChatActionRow(
                    icon = Icons.Default.QrCode2,
                    labelRes = R.string.first_chat_scan_qr,
                    onClick = onScanQrCode,
                )
                HorizontalDivider()
                FirstChatActionRow(
                    icon = Icons.Default.Chat,
                    labelRes = R.string.first_chat_enter_address,
                    onClick = onEnterAddress,
                )
                HorizontalDivider()
                FirstChatActionRow(
                    icon = Icons.Default.Share,
                    labelRes = R.string.first_chat_share_address,
                    onClick = onShareMyAddress,
                )
                HorizontalDivider()
                FirstChatActionRow(
                    icon = Icons.Default.Explore,
                    labelRes = R.string.first_chat_explore_network,
                    onClick = onExploreNetwork,
                )
            }
        }
        // Keep the overlaid extended FAB from covering the last action.
        Spacer(modifier = Modifier.height(fabClearance()))
    }
}

@Composable
private fun FirstChatActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    labelRes: Int,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun EmptyChatsState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Chat,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.chats_empty_title),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.chats_empty_body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        )
    }
}


// Reuse timestamp formatting from MessagingScreen
private fun formatTimestamp(context: Context, timestamp: Long): String {
    val now = System.currentTimeMillis()
    val diff = now - timestamp

    return when {
        diff < 60_000 -> context.getString(R.string.chats_now)
        diff < 3600_000 -> {
            val minutes = (diff / 60_000).toInt()
            "${minutes}m"
        }
        diff < 86400_000 -> {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))
        }
        diff < 604800_000 -> { // Less than a week
            SimpleDateFormat("EEE", Locale.getDefault()).format(Date(timestamp))
        }
        else -> {
            SimpleDateFormat("MMM dd", Locale.getDefault()).format(Date(timestamp))
        }
    }
}
