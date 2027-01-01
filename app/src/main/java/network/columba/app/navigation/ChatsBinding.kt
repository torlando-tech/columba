package network.columba.app.navigation

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import network.columba.app.R
import network.columba.app.Screen
import network.columba.app.ui.screens.ChatsScreen
import network.columba.app.ui.screens.settings.dialogs.IdentityQrCodeDialog
import network.columba.app.viewmodel.ChatsViewModel
import network.columba.app.viewmodel.InterfaceManagementViewModel
import network.columba.app.viewmodel.NetworkStatusViewModel
import network.columba.app.viewmodel.IdentityUiState
import network.columba.app.viewmodel.IdentityViewModel
import network.columba.app.viewmodel.MapViewModel
import network.columba.app.viewmodel.SharedImageViewModel
import network.columba.app.viewmodel.SharedTextViewModel

/**
 * :app-resident binding for the Chats-family destinations (the regular Chats
 * tab and the dedicated Voice phone tab): collects the ViewModels' state and
 * wires [ChatsScreen]'s state+callbacks seam, exposing one bundled call.
 * Navigation callbacks are identical for both screen modes; only [voiceOnly]
 * differs, so both entries stay in lockstep automatically.
 */
@Composable
internal fun ChatsBinding(
    voiceOnly: Boolean,
    navController: NavHostController,
    mapViewModel: MapViewModel,
    displayName: String,
    identityViewModel: IdentityViewModel,
    isSharedInstance: Boolean = false,
    sharedInstanceOnline: Boolean = true,
) {
    val context = LocalContext.current
    val chatsViewModel: ChatsViewModel = hiltViewModel()
    val interfaceViewModel: InterfaceManagementViewModel = hiltViewModel()
    interfaceViewModel.presentation.Bind()
    val networkStatusViewModel: NetworkStatusViewModel = hiltViewModel()
    val sharedTextViewModel: SharedTextViewModel = viewModel(viewModelStoreOwner = context as ComponentActivity)
    val sharedImageViewModel: SharedImageViewModel = viewModel(viewModelStoreOwner = context as ComponentActivity)
    val chatsState by chatsViewModel.chatsState.collectAsStateWithLifecycle()
    val searchQuery by chatsViewModel.searchQuery.collectAsStateWithLifecycle()
    val voiceSearchQuery by chatsViewModel.voiceSearchQuery.collectAsStateWithLifecycle()
    val selectedSegment by chatsViewModel.selectedSegment.collectAsStateWithLifecycle()
    val voiceHistoryState by chatsViewModel.voiceHistoryState.collectAsStateWithLifecycle()
    val isSyncing by chatsViewModel.isSyncing.collectAsStateWithLifecycle()
    val syncProgress by chatsViewModel.syncProgress.collectAsStateWithLifecycle()
    val networkStatusState by networkStatusViewModel.state.collectAsStateWithLifecycle()
    val interfaceManagementState by interfaceViewModel.state.collectAsStateWithLifecycle()
    val draftsMap by chatsViewModel.draftsMap.collectAsStateWithLifecycle()
    val isTransportEnabled by chatsViewModel.isTransportEnabled.collectAsStateWithLifecycle()
    val threadsEnabled by chatsViewModel.threadsEnabled.collectAsStateWithLifecycle()
    val expandedCards by chatsViewModel.expandedCards.collectAsStateWithLifecycle()
    val firstChatIdentity by chatsViewModel.firstChatIdentity.collectAsStateWithLifecycle(initialValue = null)
    val pendingSharedText by sharedTextViewModel.sharedText.collectAsStateWithLifecycle()
    val pendingSharedImages by sharedImageViewModel.sharedImages.collectAsStateWithLifecycle()

    val choosingShareTarget = pendingSharedText != null || pendingSharedImages != null
    ChatsScreen(
        onChatClick = { destinationHash, peerName ->
            val encodedHash = Uri.encode(destinationHash)
            val encodedName = Uri.encode(peerName)
            navController.navigate("messaging/$encodedHash/$encodedName")
        },
        onThreadClick = { destinationHash, peerName, threadIdHex, threadTitle ->
            navController.navigate(
                network.columba.app.navigation.ConversationNavigation.routeFor(
                    encodedDestinationHash = Uri.encode(destinationHash),
                    encodedPeerName = Uri.encode(peerName),
                    fromNotification = false,
                    notificationEventId = 0L,
                    threadId = threadIdHex,
                    encodedThreadTitle = threadTitle?.let { Uri.encode(it) },
                ),
            )
        },
        onViewPeerDetails = { peerHash ->
            val encodedHash = Uri.encode(peerHash)
            navController.navigate("announce_detail/$encodedHash")
        },
        onLocateOnMap = { peerHash ->
            mapViewModel.focusOnContact(peerHash)
            navController.navigate(Screen.Map.route) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
        },
        onCallHistoryClick = { callAttemptId ->
            navController.navigate(callDetailsRoute(callAttemptId))
        },
        onActiveCallHistoryClick = { callAttemptId, localIdentityHash, remoteIdentityHash, profileCode ->
            navController.navigate(
                activeCallRoute(callAttemptId, remoteIdentityHash, profileCode, localIdentityHash),
            )
        },
        onNavigateToQrScanner = {
            navController.navigate("qr_scanner")
        },
        onNewCallClick = {
            navController.navigate("new_call")
        },
        onNewMessageClick = {
            navController.navigate("new_message")
        },
        showFirstChatPanel = firstChatIdentity != null,
        firstUseCard = if (!voiceOnly && selectedSegment == network.columba.app.viewmodel.ChatsSegment.TEXT && !choosingShareTarget) {
            rememberChatPrompt { navController.navigate("identity_manager") }
        } else {
            null
        },
        onFirstChatPanelAction = {
            firstChatIdentity?.let { hash ->
                chatsViewModel.dismissFirstChatPanel(hash)
            }
        },
        onExploreNetwork = {
            navController.navigate(Screen.Contacts.route) {
                popUpTo(navController.graph.startDestinationId) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            // Use the destination's SavedStateHandle as a one-shot tab request;
            // ContactsBinding consumes it and selects the Network tab explicitly.
            val contactsEntry = navController.currentBackStackEntry
            if (contactsEntry?.destination?.route == Screen.Contacts.route) {
                contactsEntry.savedStateHandle.set(OPEN_NETWORK_TAB_KEY, true)
            }
        },
        voiceOnly = voiceOnly,
        chatsState = chatsState,
        isSharedInstance = isSharedInstance,
        sharedInstanceOnline = sharedInstanceOnline,
        searchQuery = searchQuery,
        voiceSearchQuery = voiceSearchQuery,
        selectedSegment = selectedSegment,
        voiceHistoryState = voiceHistoryState,
        isSyncing = isSyncing,
        syncProgress = syncProgress,
        networkStatusState = networkStatusState,
        interfaceManagementState = interfaceManagementState,
        draftsMap = draftsMap,
        isTransportEnabled = isTransportEnabled,
        threadsEnabled = threadsEnabled,
        expandedCards = expandedCards,
        hasPendingSharedText = pendingSharedText != null,
        hasPendingSharedImages = pendingSharedImages != null,
        callHistoryNavigation = chatsViewModel.callHistoryNavigation,
        manualSyncResult = chatsViewModel.manualSyncResult,
        contactToggleResult = chatsViewModel.contactToggleResult,
        isContactSaved = chatsViewModel::isContactSaved,
        cardThreads = chatsViewModel::cardThreads,
        getContactLocation = chatsViewModel::getContactLocation,
        onSearchQueryChange = { chatsViewModel.searchQuery.value = it },
        onVoiceSearchQueryChange = { chatsViewModel.voiceSearchQuery.value = it },
        onSegmentSelected = { chatsViewModel.selectedSegment.value = it },
        onSyncNow = chatsViewModel::syncFromPropagationNode,
        onManageInterfaces = {
            navController.navigate(AppDestination.INTERFACE_MANAGEMENT.routePattern) {
                launchSingleTop = true
            }
        },
        onManageRelays = {
            navController.navigate(AppDestination.PROPAGATION_NODES.routePattern) {
                launchSingleTop = true
            }
        },
        onConnectionDiagnostics = {
            navController.navigate(AppDestination.NETWORK_STATUS.routePattern) {
                launchSingleTop = true
            }
        },
        onRecordClick = chatsViewModel::openCallHistory,
        onRetryVoiceHistory = chatsViewModel::retryVoiceHistory,
        onSaveToContacts = chatsViewModel::saveToContacts,
        onRemoveFromContacts = chatsViewModel::removeFromContacts,
        onMarkAsUnread = chatsViewModel::markAsUnread,
        onDeleteConversation = chatsViewModel::deleteConversation,
        onClearCallHistory = chatsViewModel::clearCallHistory,
        onBlockUser = { peerHash, peerIdentityHash, displayName, deleteConversation, blackholeEnabled ->
            chatsViewModel.blockUser(
                peerHash = peerHash,
                peerIdentityHash = peerIdentityHash,
                displayName = displayName,
                deleteConversation = deleteConversation,
                blackholeEnabled = blackholeEnabled,
            )
        },
        onSetCardExpanded = chatsViewModel::setCardExpanded,
        onRenameThread = chatsViewModel::renameThread,
        onMarkThreadRead = chatsViewModel::markThreadRead,
        onArchiveThreads = chatsViewModel::archiveThreads,
        onUnarchiveThreads = chatsViewModel::unarchiveThreads,
        onDeleteThread = chatsViewModel::deleteThread,
        onAssignSharedText = sharedTextViewModel::assignToDestination,
        onAssignSharedImages = sharedImageViewModel::assignToDestination,
        identityQrDialog = { onDismiss ->
            val uiState by identityViewModel.uiState.collectAsStateWithLifecycle()
            val readyIdentity = uiState as? IdentityUiState.Ready
            // NoIdentity routes to the unlock screen via needsIdentityUnlock;
            // there is no identity to show here.
            if (uiState != IdentityUiState.NoIdentity) {
                IdentityQrCodeDialog(
                    displayName = displayName,
                    identityHash = readyIdentity?.identityHash,
                    destinationHash = readyIdentity?.destinationHash,
                    qrCodeData = readyIdentity?.qrCodeData,
                    isLoading = uiState is IdentityUiState.Loading,
                    error = (uiState as? IdentityUiState.Error)?.message,
                    onRetry = identityViewModel::retry,
                    onDismiss = onDismiss,
                    onShareClick = {
                        val shareText = identityViewModel.shareText(displayName)
                        if (shareText != null) {
                            val sendIntent =
                                Intent().apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                    type = "text/plain"
                                }
                            context.startActivity(Intent.createChooser(sendIntent, context.getString(R.string.chats_share_identity)))
                        }
                    },
                )
            }
        },
    )
}
