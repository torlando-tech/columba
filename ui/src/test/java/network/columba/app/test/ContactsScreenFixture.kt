package network.columba.app.test

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.ComposeTestRule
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
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
class ContactsScreenFixture(
    contactsState: ContactsState = ContactsState(),
    contactCount: Int = 0,
    searchQuery: String = "",
    selectedContactTypes: Set<NodeType> = emptySet(),
    currentRelayInfo: RelayInfo? = null,
    announceSearchQuery: String = "",
    announceCount: Int = 0,
    isAnnouncing: Boolean = false,
    announceSuccess: Boolean = false,
    announceError: AnnounceError? = null,
    hasPendingSharedText: Boolean = false,
    hasPendingSharedImages: Boolean = false,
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

    // Compose-observable so a callback that mutates the fixture recomposes the
    // rendered screen (the flow-backed mock VMs the tests replaced).
    var contactsState: ContactsState by mutableStateOf(contactsState)
    var contactCount: Int by mutableStateOf(contactCount)
    var searchQuery: String by mutableStateOf(searchQuery)
    var selectedContactTypes: Set<NodeType> by mutableStateOf(selectedContactTypes)
    var currentRelayInfo: RelayInfo? by mutableStateOf(currentRelayInfo)
    var announceSearchQuery: String by mutableStateOf(announceSearchQuery)
    var announceCount: Int by mutableStateOf(announceCount)
    var isAnnouncing: Boolean by mutableStateOf(isAnnouncing)
    var announceSuccess: Boolean by mutableStateOf(announceSuccess)
    var announceError: AnnounceError? by mutableStateOf(announceError)
    var hasPendingSharedText: Boolean by mutableStateOf(hasPendingSharedText)
    var hasPendingSharedImages: Boolean by mutableStateOf(hasPendingSharedImages)
    /** Decoded deep link, keyed by the raw lxma:// input; null decodes to nothing. */
    var decodeQrCodeResults: Map<String, Pair<String, ByteArray>> = emptyMap()
    /** Known existing contacts, keyed by destination hash. */
    var existingContacts: Map<String, EnrichedContact> = emptyMap()
    /** Result the manual-entry dialog's confirm resolves to. */
    var addContactFromInputResult: AddContactResult = AddContactResult.Success
    /** When true, triggering an announce flips [announceSuccess] (toast path). */
    var announceSuccessOnTrigger: Boolean = false
    /** Optional extra behavior for pin toggles; recorded first, then invoked. */
    var togglePinBehavior: ((String) -> Unit)? = null
    /**
     * When true, a search-query callback also updates [searchQuery] so the UI
     * follows it (the flow-bound mock the chip/filter tests replaced); the
     * unbound mock left the query untouched so the field's internal state
     * survived across keystrokes.
     */
    var updateSearchQueryOnType: Boolean = false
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
        // Read so a churn bump recomposes the whole Render body, rebuilding
        // every parameter object the screen receives — the shape of the
        // ordinary state change a real caller's recomposition produces.
        @Suppress("UNUSED_EXPRESSION")
        churn.tick
        renderRuns++
        ContactsScreen(
            onContactClick = onContactClick,
            onViewPeerDetails = onViewPeerDetails,
            onLocateOnMap = onLocateOnMap,
            onNavigateToQrScanner = onNavigateToQrScanner,
            pendingDeepLinkContact = pendingDeepLinkContact,
            onDeepLinkContactProcessed = onDeepLinkContactProcessed,
            onNavigateToConversation = onNavigateToConversation,
            onStartChat = onStartChat,
            // Fresh instance of unstable-typed state: Compose compares unstable
            // parameters by reference, so a copied-but-otherwise-equal state
            // guarantees a churn re-enters the screen's own body instead of
            // skipping the call.
            contactsState = contactsState.copy(),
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
                if (updateSearchQueryOnType) {
                    searchQuery = raw
                }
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
