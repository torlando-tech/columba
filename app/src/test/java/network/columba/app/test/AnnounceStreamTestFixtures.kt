package network.columba.app.test

import androidx.paging.PagingData
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.rns.api.model.NodeType
import network.columba.app.viewmodel.AnnounceError
import network.columba.app.viewmodel.AnnounceRowEdit
import network.columba.app.viewmodel.AnnounceStreamViewModel

/**
 * Boundary fakes for the announce-stream harness tasks
 * (`.scratch/ui-extraction-harness/plan-harness.md` §0.5).
 *
 * Only the ViewModel — the boundary `AnnounceStreamScreenTest` already fakes — is
 * doubled here; the composables the harness tests are always the real production
 * ones. The builder mirrors the ViewModel's public flow surface 1:1 (one parameter
 * per `StateFlow` the screen collects), so a new collected flow has to be added
 * deliberately instead of silently falling back to a relaxed-mock default.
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
     * Strict fake of the screen's ViewModel. Every flow the screen collects and every
     * method its callbacks can reach is stubbed explicitly — an unstubbed call fails
     * the test instead of returning a default.
     *
     * The parameter list mirrors the ViewModel's flow surface on purpose; grouping it
     * into a config object would obscure that mirror (same call the existing
     * AnnounceStreamScreenTest builder documents).
     */
    @Suppress("detekt:LongParameterList")
    fun announceStreamViewModel(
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
        rowEditsState: MutableStateFlow<Map<String, AnnounceRowEdit>>? = null,
        newAnnounceCount: Int = 0,
        windowRefreshPending: Boolean = false,
    ): AnnounceStreamViewModel {
        val viewModel = mockk<AnnounceStreamViewModel>()

        every { viewModel.announces } returns announceFlow(announces)
        every { viewModel.reachableAnnounceCount } returns MutableStateFlow(reachableCount)
        every { viewModel.searchQuery } returns MutableStateFlow(searchQuery)
        every { viewModel.selectedNodeTypes } returns MutableStateFlow(selectedNodeTypes)
        every { viewModel.showAudioAnnounces } returns MutableStateFlow(showAudioAnnounces)
        every { viewModel.selectedInterfaceTypes } returns MutableStateFlow(selectedInterfaceTypes)
        every { viewModel.isAnnouncing } returns MutableStateFlow(isAnnouncing)
        every { viewModel.announceSuccess } returns MutableStateFlow(announceSuccess)
        every { viewModel.announceError } returns MutableStateFlow(announceError)
        every { viewModel.newAnnounceCount } returns MutableStateFlow(newAnnounceCount)
        every { viewModel.windowRefreshPending } returns MutableStateFlow(windowRefreshPending)
        every { viewModel.rowEdits } returns (rowEditsState ?: MutableStateFlow(rowEdits))

        every { viewModel.triggerAnnounce() } just Runs
        every { viewModel.updateSelectedNodeTypes(any()) } just Runs
        every { viewModel.updateShowAudioAnnounces(any()) } just Runs
        every { viewModel.updateSelectedInterfaceTypes(any()) } just Runs
        every { viewModel.refreshAnnounces() } just Runs
        every { viewModel.toggleContact(any()) } just Runs
        every { viewModel.deleteAnnounce(any()) } just Runs
        every { viewModel.deleteAllAnnounces() } just Runs
        every { viewModel.clearAnnounceStatus() } just Runs

        return viewModel
    }

    fun announceFlow(announces: List<Announce>): Flow<PagingData<Announce>> =
        flowOf(if (announces.isEmpty()) PagingData.empty() else PagingData.from(announces))
}
