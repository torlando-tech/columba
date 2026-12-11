package network.columba.app.test

import androidx.compose.runtime.Composable
import network.columba.app.data.model.EnrichedContact
import network.columba.app.rns.api.model.NodeType
import network.columba.app.service.RelayInfo
import network.columba.app.ui.screens.ContactsScreen
import network.columba.app.viewmodel.AddContactResult
import network.columba.app.viewmodel.AnnounceError
import network.columba.app.viewmodel.ContactsState

/**
 * State the [ContactsScreen] harness renders with, plus the recorded calls
 * the screen's interaction contract asserts against.
 *
 * The screen takes state + callbacks only (its ViewModels stay in :app and are
 * wired at the navigation call site), so a harness test renders it with the
 * state it wants to characterize instead of a live object graph. The callbacks
 * mutate this fixture's fields and record into the `*Calls` lists, mirroring
 * the flow-backed mock VMs the tests used before the seam: typing updates
 * [searchQuery], chip taps update [selectedContactTypes], and triggering an
 * announce flips [announceSuccess] only when [announceSuccessOnTrigger] is set
 * (the explicit wiring the old mock test performed).
 */
class ContactsScreenFixture(
    var contactsState: ContactsState = ContactsState(),
    var contactCount: Int = 0,
    var searchQuery: String = "",
    var selectedContactTypes: Set<NodeType> = emptySet(),
    var currentRelayInfo: RelayInfo? = null,
    var announceSearchQuery: String = "",
    var announceCount: Int = 0,
    var isAnnouncing: Boolean = false,
    var announceSuccess: Boolean = false,
    var announceError: AnnounceError? = null,
    var hasPendingSharedText: Boolean = false,
    var hasPendingSharedImages: Boolean = false,
    /** Decoded deep link, keyed by the raw lxma:// input; null decodes to nothing. */
    var decodeQrCodeResults: Map<String, Pair<String, ByteArray>> = emptyMap(),
    /** Known existing contacts, keyed by destination hash. */
    var existingContacts: Map<String, EnrichedContact> = emptyMap(),
    /** Result the manual-entry dialog's confirm resolves to. */
    var addContactFromInputResult: AddContactResult = AddContactResult.Success,
    /** When true, triggering an announce flips [announceSuccess] (toast path). */
    var announceSuccessOnTrigger: Boolean = false,
    /** Optional extra behavior for pin toggles; recorded first, then invoked. */
    var togglePinBehavior: ((String) -> Unit)? = null,
) {
    val onSearchQueryChangedCalls = mutableListOf<String>()
    val updateSelectedContactTypesCalls = mutableListOf<Set<NodeType>>()
    val togglePinCalls = mutableListOf<String>()
    val deleteContactCalls = mutableListOf<String>()
    val updateNicknameCalls = mutableListOf<Pair<String, String?>>()
    val retryIdentityResolutionCalls = mutableListOf<String>()
    val unsetRelayAndDeleteCalls = mutableListOf<Pair<String, Boolean>>()
    val getContactLocationCalls = mutableListOf<String>()
    val addContactFromInputCalls = mutableListOf<Pair<String, String?>>()
    val addContactFromQrCodeCalls = mutableListOf<Pair<String, String?>>()
    val onAnnounceSearchQueryChangeCalls = mutableListOf<String>()
    val triggerAnnounceCalls = mutableListOf<Unit>()
    val deleteAllAnnouncesCalls = mutableListOf<Unit>()
    val assignSharedTextCalls = mutableListOf<String>()
    val assignSharedImagesCalls = mutableListOf<String>()

    @Composable
    fun Render(
        onContactClick: (destinationHash: String, displayName: String) -> Unit = { _, _ -> },
        onViewPeerDetails: (destinationHash: String) -> Unit = {},
        onLocateOnMap: (destinationHash: String) -> Unit = {},
        onNavigateToQrScanner: () -> Unit = {},
        onDeepLinkContactProcessed: () -> Unit = {},
        onNavigateToConversation: (destinationHash: String) -> Unit = {},
        onStartChat: (destinationHash: String, peerName: String) -> Unit = { _, _ -> },
        pendingDeepLinkContact: String? = null,
    ) {
        ContactsScreen(
            onContactClick = onContactClick,
            onViewPeerDetails = onViewPeerDetails,
            onLocateOnMap = onLocateOnMap,
            onNavigateToQrScanner = onNavigateToQrScanner,
            pendingDeepLinkContact = pendingDeepLinkContact,
            onDeepLinkContactProcessed = onDeepLinkContactProcessed,
            onNavigateToConversation = onNavigateToConversation,
            onStartChat = onStartChat,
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
            hasPendingSharedText = hasPendingSharedText,
            hasPendingSharedImages = hasPendingSharedImages,
            onSearchQueryChange = { raw ->
                onSearchQueryChangedCalls += raw
                searchQuery = raw
            },
            onUpdateSelectedContactTypes = { types ->
                updateSelectedContactTypesCalls += types
                selectedContactTypes = types
            },
            onTogglePin = { hash ->
                togglePinCalls += hash
                togglePinBehavior?.invoke(hash)
            },
            onDeleteContact = { hash ->
                deleteContactCalls += hash
            },
            onUpdateNickname = { hash, nickname ->
                updateNicknameCalls.add(hash to nickname)
            },
            onRetryIdentityResolution = { hash ->
                retryIdentityResolutionCalls += hash
            },
            onUnsetRelayAndDelete = { hash, autoSelect ->
                unsetRelayAndDeleteCalls.add(hash to autoSelect)
            },
            onGetContactLocation = { hash ->
                getContactLocationCalls += hash
                null
            },
            onDecodeQrCode = { data -> decodeQrCodeResults[data]?.let { hash -> hash } },
            onCheckContactExists = { hash -> existingContacts[hash] },
            onAddContactFromInput = { identity, nickname ->
                addContactFromInputCalls.add(identity to nickname)
                addContactFromInputResult
            },
            onAddContactFromQrCode = { url, nickname ->
                addContactFromQrCodeCalls.add(url to nickname)
            },
            onAnnounceSearchQueryChange = { raw ->
                onAnnounceSearchQueryChangeCalls += raw
                announceSearchQuery = raw
            },
            onTriggerAnnounce = {
                triggerAnnounceCalls += Unit
                if (announceSuccessOnTrigger) {
                    announceSuccess = true
                }
            },
            onDeleteAllAnnounces = {
                deleteAllAnnouncesCalls += Unit
            },
            onAssignSharedText = { hash -> assignSharedTextCalls += hash },
            onAssignSharedImages = { hash -> assignSharedImagesCalls += hash },
            networkTab = { _, _, _, _, _, _ -> },
        )
    }
}
