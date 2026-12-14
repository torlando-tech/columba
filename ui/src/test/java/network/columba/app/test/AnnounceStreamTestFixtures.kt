package network.columba.app.test

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.rns.api.model.NodeType
import network.columba.app.ui.screens.AnnounceStreamContent
import network.columba.app.ui.screens.AnnounceStreamScreen
import network.columba.app.viewmodel.AnnounceError
import network.columba.app.viewmodel.AnnounceRowEdit

/**
 * Boundary fakes for the announce-stream harness tasks
 * (`.scratch/ui-extraction-harness/plan-harness.md` §0.5).
 *
 * Only the screen's state seam — the boundary `AnnounceStreamScreenTest` already
 * fakes — is doubled here; the composables the harness tests are always the real
 * production ones. The builder mirrors the hoisted state surface 1:1 (one
 * parameter per value the screen renders), so a new rendered value has to be
 * added deliberately instead of silently falling back to a default.
 */
object AnnounceStreamTestFixtures {
    /**
     * One loaded announce row. [aspect] is what the harness pins the context menu and
     * the card badge on: `lxmf.delivery` rows get "Start Chat", anything outside the
     * known set renders the generic "Other" badge.
     *
     * `lastSeenTimestamp` defaults to now, so the card's "Just now" line is the same
     * text on every run instead of an ageing "3 hours ago" that drifts across an
     * hour boundary.
     */
    fun announce(
        destinationHash: String = "0".repeat(31) + "1",
        peerName: String = "Test Peer",
        aspect: String? = null,
        nodeType: String = "PEER",
        isFavorite: Boolean = false,
        hops: Int = 1,
        lastSeenTimestamp: Long = System.currentTimeMillis(),
    ): Announce =
        Announce(
            destinationHash = destinationHash,
            peerName = peerName,
            publicKey = ByteArray(32),
            appData = null,
            hops = hops,
            lastSeenTimestamp = lastSeenTimestamp,
            nodeType = nodeType,
            aspect = aspect,
            isFavorite = isFavorite,
        )

    /** [count] distinct rows named `Peer 0..N`, oldest-first hashes. */
    fun announceRange(
        count: Int,
        aspect: String? = null,
    ): List<Announce> =
        (0 until count).map { index ->
            announce(
                destinationHash = "%032x".format(index.toLong()),
                peerName = "Peer $index",
                aspect = aspect,
            )
        }

    /**
     * Recorded stand-in for the hoisted [network.columba.app.ui.screens.AnnounceStreamScreen]
     * state seam. The parameter list mirrors the collected flow surface on purpose;
     * grouping it into a config object would obscure that mirror (same call the
     * existing AnnounceStreamScreenTest builder documents). Callback invocations are
     * recorded, so tests assert on the lists instead of a mocked ViewModel.
     */
    @Suppress("detekt:LongParameterList")
    fun announceStreamStub(
        reachableCount: Int = 0,
        isAnnouncing: Boolean = false,
        announceSuccess: Boolean = false,
        announceError: AnnounceError? = null,
        // Canonical "All": every node type plus audio, matching the screen's default filter.
        selectedNodeTypes: Set<NodeType> =
            setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
        showAudioAnnounces: Boolean = true,
        selectedInterfaceTypes: Set<InterfaceType> = emptySet(),
        searchQuery: String = "",
        announces: List<Announce> = emptyList(),
        rowEdits: Map<String, AnnounceRowEdit> = emptyMap(),
        newAnnouncesCount: Int = 0,
        windowRefreshPending: Boolean = false,
    ): AnnounceStreamStub =
        AnnounceStreamStub(
            announces = announceFlow(announces),
            reachableCount = reachableCount,
            isAnnouncing = isAnnouncing,
            announceSuccess = announceSuccess,
            announceError = announceError,
            selectedNodeTypes = selectedNodeTypes,
            showAudioAnnounces = showAudioAnnounces,
            selectedInterfaceTypes = selectedInterfaceTypes,
            searchQuery = searchQuery,
            rowEdits = rowEdits,
            newAnnouncesCount = newAnnouncesCount,
            windowRefreshPending = windowRefreshPending,
        )

    fun announceFlow(announces: List<Announce>): Flow<PagingData<Announce>> =
        flowOf(if (announces.isEmpty()) PagingData.empty() else PagingData.from(announces))

    @Composable
    fun AnnounceStreamScreenWithStub(
        stub: AnnounceStreamStub,
        initialFilterType: String? = null,
        newAnnouncesCount: Int = stub.newAnnouncesCount,
        rowEdits: Map<String, AnnounceRowEdit> = stub.rowEdits,
        onPeerClick: (destinationHash: String, peerName: String) -> Unit = { _, _ -> },
        onStartChat: (destinationHash: String, peerName: String) -> Unit = { _, _ -> },
    ) {
        AnnounceStreamScreen(
            onPeerClick = onPeerClick,
            onStartChat = onStartChat,
            initialFilterType = initialFilterType,
            announces = stub.announces,
            searchQuery = stub.searchQuery,
            onSearchQueryChange = { stub.searchQueryChanges += it },
            selectedNodeTypes = stub.selectedNodeTypes,
            showAudioAnnounces = stub.showAudioAnnounces,
            selectedInterfaceTypes = stub.selectedInterfaceTypes,
            onNodeTypesChange = { stub.nodeTypesChanges += it },
            onShowAudioChange = { stub.showAudioChanges += it },
            onInterfaceTypesChange = { stub.interfaceTypesChanges += it },
            reachableCount = stub.reachableCount,
            newAnnouncesCount = newAnnouncesCount,
            windowRefreshPending = stub.windowRefreshPending,
            rowEdits = rowEdits,
            isAnnouncing = stub.isAnnouncing,
            announceSuccess = stub.announceSuccess,
            announceError = stub.announceError,
            onTriggerAnnounce = { stub.triggeredAnnouncements++ },
            onRefreshAnnounces = { stub.refreshCount++ },
            onToggleContact = { stub.toggledContacts += it },
            onDeleteAnnounce = { stub.deletedAnnounces += it },
            onDeleteAllAnnounces = { stub.deletedAllAnnounces++ },
        )
    }

    @Composable
    fun AnnounceStreamContentWithStub(
        stub: AnnounceStreamStub,
        filtersExpanded: Boolean = true,
        onExpandFiltersRequest: () -> Unit = {},
        showSearchFilter: Boolean = true,
        newAnnouncesCount: Int = stub.newAnnouncesCount,
        rowEdits: Map<String, AnnounceRowEdit> = stub.rowEdits,
        modifier: Modifier = Modifier,
    ) {
        AnnounceStreamContent(
            announces = stub.announces,
            searchQuery = stub.searchQuery,
            onSearchQueryChange = { stub.searchQueryChanges += it },
            selectedNodeTypes = stub.selectedNodeTypes,
            showAudioAnnounces = stub.showAudioAnnounces,
            selectedInterfaceTypes = stub.selectedInterfaceTypes,
            onNodeTypesChange = { stub.nodeTypesChanges += it },
            onShowAudioChange = { stub.showAudioChanges += it },
            onInterfaceTypesChange = { stub.interfaceTypesChanges += it },
            newAnnouncesCount = newAnnouncesCount,
            windowRefreshPending = stub.windowRefreshPending,
            rowEdits = rowEdits,
            onRefreshAnnounces = { stub.refreshCount++ },
            onToggleContact = { stub.toggledContacts += it },
            onDeleteAnnounce = { stub.deletedAnnounces += it },
            filtersExpanded = filtersExpanded,
            onExpandFiltersRequest = onExpandFiltersRequest,
            showSearchFilter = showSearchFilter,
            modifier = modifier,
        )
    }
}

/**
 * Recorded state + callbacks for the announce-stream screen seam. See
 * [AnnounceStreamTestFixtures.announceStreamStub] for the 1:1 mirror rationale.
 */
@Suppress("detekt:LongParameterList")
class AnnounceStreamStub(
    val announces: Flow<PagingData<Announce>>,
    val reachableCount: Int,
    val isAnnouncing: Boolean,
    val announceSuccess: Boolean,
    val announceError: AnnounceError?,
    val selectedNodeTypes: Set<NodeType>,
    val showAudioAnnounces: Boolean,
    val selectedInterfaceTypes: Set<InterfaceType>,
    val searchQuery: String,
    val rowEdits: Map<String, AnnounceRowEdit>,
    val newAnnouncesCount: Int,
    val windowRefreshPending: Boolean,
) {
    val searchQueryChanges = mutableListOf<String>()
    val nodeTypesChanges = mutableListOf<Set<NodeType>>()
    val showAudioChanges = mutableListOf<Boolean>()
    val interfaceTypesChanges = mutableListOf<Set<InterfaceType>>()
    val toggledContacts = mutableListOf<String>()
    val deletedAnnounces = mutableListOf<String>()
    var triggeredAnnouncements = 0
    var refreshCount = 0
    var deletedAllAnnounces = 0
}
