package network.columba.app.navigation

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import network.columba.app.viewmodel.DebugViewModel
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
    debugViewModel: DebugViewModel,
) {
    val context = LocalContext.current
    val chatsViewModel: ChatsViewModel = hiltViewModel()
    val sharedTextViewModel: SharedTextViewModel = viewModel(viewModelStoreOwner = context as ComponentActivity)
    val sharedImageViewModel: SharedImageViewModel = viewModel(viewModelStoreOwner = context as ComponentActivity)
    val chatsState by chatsViewModel.chatsState.collectAsState()
    val searchQuery by chatsViewModel.searchQuery.collectAsState()
    val voiceSearchQuery by chatsViewModel.voiceSearchQuery.collectAsState()
    val selectedSegment by chatsViewModel.selectedSegment.collectAsState()
    val voiceHistoryState by chatsViewModel.voiceHistoryState.collectAsState()
    val isSyncing by chatsViewModel.isSyncing.collectAsState()
    val syncProgress by chatsViewModel.syncProgress.collectAsState()
    val draftsMap by chatsViewModel.draftsMap.collectAsState()
    val isTransportEnabled by chatsViewModel.isTransportEnabled.collectAsState()
    val threadsEnabled by chatsViewModel.threadsEnabled.collectAsState()
    val expandedCards by chatsViewModel.expandedCards.collectAsState()
    val pendingSharedText by sharedTextViewModel.sharedText.collectAsStateWithLifecycle()
    val pendingSharedImages by sharedImageViewModel.sharedImages.collectAsStateWithLifecycle()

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
        voiceOnly = voiceOnly,
        chatsState = chatsState,
        searchQuery = searchQuery,
        voiceSearchQuery = voiceSearchQuery,
        selectedSegment = selectedSegment,
        voiceHistoryState = voiceHistoryState,
        isSyncing = isSyncing,
        syncProgress = syncProgress,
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
            val qrCodeData by debugViewModel.qrCodeData.collectAsState()
            val identityHash by debugViewModel.identityHash.collectAsState()
            val destinationHash by debugViewModel.destinationHash.collectAsState()
            if (identityHash != null) {
                IdentityQrCodeDialog(
                    displayName = displayName,
                    identityHash = identityHash,
                    destinationHash = destinationHash,
                    qrCodeData = qrCodeData,
                    onDismiss = onDismiss,
                    onShareClick = {
                        val shareText = debugViewModel.generateShareText(displayName)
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
