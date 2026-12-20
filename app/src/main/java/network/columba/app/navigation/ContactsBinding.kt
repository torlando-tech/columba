package network.columba.app.navigation

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.paging.compose.collectAsLazyPagingItems
import network.columba.app.Screen
import network.columba.app.ui.screens.AnnounceStreamContent
import network.columba.app.ui.screens.ContactsScreen
import network.columba.app.viewmodel.AnnounceRowEdit
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.ContactsViewModel
import network.columba.app.viewmodel.MapViewModel
import network.columba.app.viewmodel.SharedImageViewModel
import network.columba.app.viewmodel.SharedTextViewModel

/**
 * :app-resident binding for the Contacts tab destination: collects the
 * :app-resident ViewModels and wires [ContactsScreen]'s state+callbacks seam.
 * The Network tab's announce stream stays :app-resident
 * ([AnnounceStreamViewModel] + paging), supplied as the screen's composable
 * slot.
 */
@Composable
internal fun ContactsBinding(
    pendingDeepLinkContact: String?,
    onDeepLinkContactProcessed: () -> Unit,
    navController: NavHostController,
    mapViewModel: MapViewModel,
) {
    val contactsViewModel: ContactsViewModel = hiltViewModel()
    val announceViewModel: AnnounceStreamViewModel = hiltViewModel()
    val sharedTextViewModel: SharedTextViewModel =
        viewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val sharedImageViewModel: SharedImageViewModel =
        viewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val contactsState by contactsViewModel.contactsState.collectAsState()
    val contactCount by contactsViewModel.contactCount.collectAsState()
    val searchQuery by contactsViewModel.searchQuery.collectAsState()
    val selectedContactTypes by contactsViewModel.selectedContactTypes.collectAsState()
    val currentRelayInfo by contactsViewModel.currentRelayInfo.collectAsState()
    val pendingSharedText by sharedTextViewModel.sharedText.collectAsState()
    val pendingSharedImages by sharedImageViewModel.sharedImages.collectAsState()
    val announceSearchQuery by announceViewModel.searchQuery.collectAsState()
    val announceCount by announceViewModel.announceCount.collectAsState()
    val isAnnouncing by announceViewModel.isAnnouncing.collectAsState()
    val announceSuccess by announceViewModel.announceSuccess.collectAsState()
    val announceError by announceViewModel.announceError.collectAsState()
    val announceSelectedNodeTypes by announceViewModel.selectedNodeTypes.collectAsState()
    val announceShowAudio by announceViewModel.showAudioAnnounces.collectAsState()
    val announceSelectedInterfaceTypes by announceViewModel.selectedInterfaceTypes.collectAsState()
    val announceNewCount by announceViewModel.newAnnounceCount.collectAsState()
    val announceWindowRefreshPending by announceViewModel.windowRefreshPending.collectAsState()
    val announceRowEdits by announceViewModel.rowEdits.collectAsState()

    ContactsScreen(
        onContactClick = { destinationHash, displayName ->
            val encodedHash = Uri.encode(destinationHash)
            navController.navigate("announce_detail/$encodedHash")
        },
        onViewPeerDetails = { destinationHash ->
            val encodedHash = Uri.encode(destinationHash)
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
        onNavigateToQrScanner = {
            navController.navigate("qr_scanner")
        },
        pendingDeepLinkContact = pendingDeepLinkContact,
        onDeepLinkContactProcessed = onDeepLinkContactProcessed,
        onNavigateToConversation = { destinationHash ->
            val contacts = contactsViewModel.contacts.value
            val contact = contacts.find { it.destinationHash == destinationHash }
            val peerName = contact?.displayName ?: destinationHash.take(16)
            val encodedHash = Uri.encode(destinationHash)
            val encodedName = Uri.encode(peerName)
            navController.navigate("messaging/$encodedHash/$encodedName")
        },
        onStartChat = { destinationHash, peerName ->
            val encodedHash = Uri.encode(destinationHash)
            val encodedName = Uri.encode(peerName)
            navController.navigate("messaging/$encodedHash/$encodedName")
        },
        contactsState = contactsState,
        contactCount = contactCount,
        searchQuery = searchQuery,
        selectedContactTypes = selectedContactTypes,
        currentRelayInfo = currentRelayInfo,
        announceSearchQuery = announceSearchQuery,
        announceCount = announceCount,
        isAnnouncing = isAnnouncing,
        announceSuccess = announceSuccess,
        announceError = announceError,
        hasPendingSharedText = pendingSharedText != null,
        hasPendingSharedImages = pendingSharedImages != null,
        onSearchQueryChange = { contactsViewModel.onSearchQueryChanged(it) },
        onUpdateSelectedContactTypes = contactsViewModel::updateSelectedContactTypes,
        onTogglePin = contactsViewModel::togglePin,
        onDeleteContact = contactsViewModel::deleteContact,
        onUpdateNickname = contactsViewModel::updateNickname,
        onRetryIdentityResolution = contactsViewModel::retryIdentityResolution,
        onUnsetRelayAndDelete = { hash, autoSelect ->
            contactsViewModel.unsetRelayAndDelete(hash, autoSelectNew = autoSelect)
        },
        onGetContactLocation = contactsViewModel::getContactLocation,
        onDecodeQrCode = contactsViewModel::decodeQrCode,
        onCheckContactExists = contactsViewModel::checkContactExists,
        onAddContactFromInput = contactsViewModel::addContactFromInput,
        onAddContactFromQrCode = contactsViewModel::addContactFromQrCode,
        onAnnounceSearchQueryChange = { announceViewModel.searchQuery.value = it },
        onTriggerAnnounce = announceViewModel::triggerAnnounce,
        onDeleteAllAnnounces = announceViewModel::deleteAllAnnounces,
        onAssignSharedText = sharedTextViewModel::assignToDestination,
        onAssignSharedImages = sharedImageViewModel::assignToDestination,
        networkTab = { filtersExpanded, onExpandFiltersRequest, showSearchFilter, onPeerClick, onStartChatSlot, modifier ->
            AnnounceStreamContent(
                announces = announceViewModel.announces,
                searchQuery = announceSearchQuery,
                onSearchQueryChange = { announceViewModel.searchQuery.value = it },
                selectedNodeTypes = announceSelectedNodeTypes,
                showAudioAnnounces = announceShowAudio,
                selectedInterfaceTypes = announceSelectedInterfaceTypes,
                onNodeTypesChange = announceViewModel::updateSelectedNodeTypes,
                onShowAudioChange = announceViewModel::updateShowAudioAnnounces,
                onInterfaceTypesChange = announceViewModel::updateSelectedInterfaceTypes,
                newAnnouncesCount = announceNewCount,
                windowRefreshPending = announceWindowRefreshPending,
                rowEdits = announceRowEdits,
                onRefreshAnnounces = announceViewModel::refreshAnnounces,
                onToggleContact = { hash -> announceViewModel.toggleContact(hash) },
                onDeleteAnnounce = announceViewModel::deleteAnnounce,
                filtersExpanded = filtersExpanded,
                onExpandFiltersRequest = onExpandFiltersRequest,
                showSearchFilter = showSearchFilter,
                onPeerClick = onPeerClick,
                onStartChat = onStartChatSlot,
                modifier = modifier,
            )
        },
    )
}
