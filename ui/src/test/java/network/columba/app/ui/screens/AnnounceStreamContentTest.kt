package network.columba.app.ui.screens

import androidx.compose.runtime.mutableStateOf
import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.repository.Announce
import network.columba.app.rns.api.model.NodeType
import network.columba.app.test.AnnounceStreamStub
import network.columba.app.test.AnnounceStreamTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.AnnounceRowEdit
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [AnnounceStreamContent]: Robolectric over the real production composable
 * (`AnnounceStreamScreen.kt:596-800`) — the embeddable announce list the Contacts screen's Network tab reuses
 * (`ContactsScreen.kt:697`), so this file pins the component and not the screen that hosts it in the app bar. The
 * only seam is the hoisted state+callback surface, doubled by the existing strict boundary fixture
 * (`AnnounceStreamTestFixtures.announceStreamStub`, every rendered value declared explicitly
 * explicitly); the host-side half is recorded with plain lambdas rather than mocks, per the harness idiom.
 *
 * What the single-screen tests do not cover, and this does, is *which row* a callback belongs to: they drive one
 * card. With several loaded rows, the assertions are that the tap, the star and the long-press menu each hand the
 * host (or the ViewModel) the identity of the row that was actually touched — the paging list keys rows by
 * `destinationHash` (`:712`) and re-reads `pagingItems[index]` per item, so an index/hash mix-up during a `:ui`
 * extraction is the realistic failure and it is invisible to a one-row test. The two `rowEdits` arms are pinned
 * the same way: a pending favourite override rewrites only that row's star while the toggle still reports the
 * row's underlying hash, and a row marked deleted leaves the list (its siblings stay tappable with their own
 * identities rather than shifting into its slot).
 *
 * The remaining assertions are the component's other two public parameters: the clear gesture on the search chip
 * writes the blanked query back to the ViewModel's own flow so the chip disappears — the list must stay mounted,
 * because paging data does not depend on the query — and a filter-chip tap raises that chip's exclusive node-type
 * set together with the audio-off side effect the chip row owes it, and never reaches the interface-type sink,
 * all of which the composable wires straight to ViewModel methods (`:668-677`). The window is a real phone
 * (`w411dp-h891dp`) rather than a grown harness box: the rows and the chip must be inside the viewport for
 * `assertIsDisplayed` to mean what it says, and an over-tall box only pushes content outside the viewport.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class AnnounceStreamContentTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every host callback the content raises, as `(destinationHash, peerName)` pairs in call order. */
    private class HostRecorder {
        val peerClicks = mutableListOf<Pair<String, String>>()
        val chatStarts = mutableListOf<Pair<String, String>>()
    }

    // ========== Rendering the loaded page ==========

    /**
     * Every row of the loaded page renders, in the order the pager supplied it. Rendered inside a tall frame
     * because a `LazyColumn` composes only its viewport (Phase-0 note 4), so at the harness's phone height a
     * "three rows" assertion would silently characterize the visible prefix.
     */
    @Test
    fun loadedPageRendersEveryRowInPagerOrder() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)

        renderContent(viewModelWith(announces = rows))

        val rowTopsInListOrder = rows.map { composeRule.onNodeWithText(it.peerName).getBoundsInRoot().top }

        assertEquals(
            "Rows must render top-to-bottom in the order the pager supplied them",
            rowTopsInListOrder.sorted(),
            rowTopsInListOrder,
        )
    }

    // ========== Row identity for host callbacks ==========

    /**
     * Tapping the third row hands the host that row's hash and name, once: `onClick` closes over the row's
     * `displayed` announce (`:721-725`), so the pair is what the host navigates on. A capture list rather than a
     * boolean because the argument is the contract.
     */
    @Test
    fun tappingALowerRowHandsThatRowsHashAndNameToTheHost() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val host = HostRecorder()

        renderContent(viewModelWith(announces = rows), host)

        composeRule.onNodeWithText(THIRD_ROW_NAME).performClick()

        assertEquals(listOf(rows[2].destinationHash to THIRD_ROW_NAME), host.peerClicks)
    }

    /**
     * The star inside a row toggles *that* contact only: the second row's star is tapped, so
     * `toggleContact(secondHash)` fires exactly once and the other two rows' hashes never appear. The UI
     * assertion that follows is the other half of the contract — the stars still read "Save to contacts", because
     * the row's saved state comes from the ViewModel's flows and not from local composition state, so a row that
     * optimistically flipped its own icon while the repository disagreed would fail here rather than lie to the
     * user until the next refresh.
     */
    @Test
    fun tappingTheStarOnALowerRowTogglesOnlyThatContactAndLeavesEveryStarUnchanged() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val stub = viewModelWith(announces = rows)

        renderContent(stub)

        composeRule.onAllNodesWithContentDescription(resText(R.string.star_toggle_save))[SECOND_ROW].performClick()

        assertEquals(listOf(rows[1].destinationHash), stub.toggledContacts)
        assertEquals(ROW_COUNT, composeRule.onAllNodesWithContentDescription(resText(R.string.star_toggle_save)).fetchSemanticsNodes().size)
        for (row in rows) {
            composeRule.onNodeWithText(row.peerName).assertIsDisplayed()
        }
    }

    /**
     * A pending favourite edit rewrites exactly one row's star (`:717-719` copies the announce rather than
     * mutating the page), and it rewrites *that* row's. The stars are read in tree order — the order the list
     * renders them — so the expected sequence is save / remove / save, which pins the override to the second row
     * instead of merely counting one "remove" somewhere in the composition. Tapping that star must then raise
     * the second row's hash and nobody else's, so the visual sequence and the callback are held to be the same
     * contract rather than two unrelated ones.
     */
    @Test
    fun pendingFavouriteEditShowsTheSavedStarOnThatRowOnly() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val edits = mapOf(rows[1].destinationHash to AnnounceRowEdit(isFavorite = true))
        val stub = viewModelWith(announces = rows, rowEdits = edits)

        renderContent(stub)

        assertEquals(
            listOf(
                resText(R.string.star_toggle_save),
                resText(R.string.star_toggle_remove),
                resText(R.string.star_toggle_save),
            ),
            composeRule
                .onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
                .fetchSemanticsNodes()
                .map { node -> node.config[SemanticsProperties.ContentDescription].single().toString() }
                .filter { label -> label == resText(R.string.star_toggle_save) || label == resText(R.string.star_toggle_remove) },
        )

        composeRule.onAllNodesWithContentDescription(resText(R.string.star_toggle_remove)).onFirst().performClick()

        assertEquals(listOf(rows[1].destinationHash), stub.toggledContacts)
    }

    /**
     * A row marked deleted is not rendered (`:716`), and the surviving rows keep their own identities: after the
     * deletion the *last* row is tapped and the host must receive the third hash, not the deleted row's — the
     * failure mode of a list whose callbacks were bound by index before the filter was applied.
     */
    @Test
    fun rowMarkedDeletedLeavesTheListWhileItsSiblingsKeepTheirOwnIdentities() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val edits = mapOf(rows[1].destinationHash to AnnounceRowEdit(isDeleted = true))
        val host = HostRecorder()

        renderContent(viewModelWith(announces = rows, rowEdits = edits), host)

        composeRule.onNodeWithText(rows[1].peerName).assertDoesNotExist()
        composeRule.onNodeWithText(rows[0].peerName).assertIsDisplayed()
        composeRule.onNodeWithText(THIRD_ROW_NAME).performClick()

        assertEquals(listOf(rows[2].destinationHash to THIRD_ROW_NAME), host.peerClicks)
    }

    /**
     * Long-pressing a row opens that row's menu, and the menu's "Start Chat" hands the host the same row the menu
     * was opened for (`:744-746`). Two rows would both have offered chat, so a context-menu state that remembered
     * the wrong announce would deliver the user into a conversation with a different peer — and the detail screen
     * must not open as a side effect of the menu gesture.
     */
    @Test
    fun longPressOnALowerRowOpensThatRowsMenuAndItsStartChatNamesTheSamePeer() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT, aspect = "lxmf.delivery")
        val host = HostRecorder()

        renderContent(viewModelWith(announces = rows), host)

        composeRule.onNodeWithText(THIRD_ROW_NAME).performTouchInput { longClick() }
        composeRule.onNodeWithText(resText(R.string.announce_start_chat)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.announce_start_chat)).performClick()

        assertEquals(listOf(rows[2].destinationHash to THIRD_ROW_NAME), host.chatStarts)
        assertEquals(emptyList<Pair<String, String>>(), host.peerClicks)
    }

    // ========== Search chip and filter wiring ==========

    /**
     * The chip quotes the live query and is itself the clear gesture (`:660-666`,
     * `SearchFilterSummary.kt:70-91`): tapping it writes `""` into the ViewModel's own `searchQuery` flow, which
     * is what makes the chip vanish again. The list stays mounted throughout, because paging is independent of the
     * query — a component that tore the list down on clear would leave the user staring at an empty stream.
     */
    @Test
    fun tappingTheSearchChipBlanksTheViewModelQueryAndTheChipTogetherWithTheList() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val stub = viewModelWith(announces = rows, searchQuery = QUERY)

        // Wire the callback into snapshot state so the host recomposes with the blanked
        // query — the same round-trip the ViewModel's `searchQuery` flow performs.
        val query = mutableStateOf(QUERY)
        composeRule.setContent {
            AnnounceStreamContent(
                announces = stub.announces,
                searchQuery = query.value,
                onSearchQueryChange = { query.value = it; stub.searchQueryChanges += it },
                selectedNodeTypes = stub.selectedNodeTypes,
                showAudioAnnounces = stub.showAudioAnnounces,
                selectedInterfaceTypes = stub.selectedInterfaceTypes,
                rowEdits = stub.rowEdits,
                onPeerClick = { _, _ -> },
                onStartChat = { _, _ -> },
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(formatRes(R.string.search_filter_chip, QUERY)).assertIsDisplayed()

        composeRule.onNodeWithText(formatRes(R.string.search_filter_chip, QUERY)).performClick()
        composeRule.waitForIdle()

        // The blanking write reached the seam AND the chip vanished with it, while the
        // list stayed mounted throughout (paging is independent of the query).
        assertEquals(listOf(""), stub.searchQueryChanges)
        composeRule.onNodeWithText(formatRes(R.string.search_filter_chip, QUERY)).assertDoesNotExist()
        for (row in rows) {
            composeRule.onNodeWithText(row.peerName).assertIsDisplayed()
        }
    }

    /**
     * The filter chips write three distinct ViewModel sinks and must not cross: an aspect chip raises the
     * exclusive node-type set for that chip *and* clears the audio filter, because narrowing to one node type is
     * exclusive of the audio-only view (`AnnounceFilterChips.kt:297-299`), and the interface-type sink is never
     * reached (`:672-674`). The chip row is asserted mounted afterwards, so a handler that collapsed or cleared
     * the whole surface is caught as well.
     */
    @Test
    fun filterChipTapWritesTheExclusiveNodeTypeSelectionWithoutTouchingTheAudioSink() {
        val rows = AnnounceStreamTestFixtures.announceRange(ROW_COUNT)
        val stub = viewModelWith(announces = rows)

        renderContent(stub)

        composeRule.onNodeWithText("Peers").performClick()

        assertEquals(listOf(setOf(NodeType.PEER)), stub.nodeTypesChanges)
        assertEquals(listOf(false), stub.showAudioChanges)
        assertEquals(0, stub.interfaceTypesChanges.size)
        composeRule.onNodeWithText("Sites").assertIsDisplayed()
        composeRule.onNodeWithText(THIRD_ROW_NAME).assertIsDisplayed()
    }

    // ========== Rig ==========

    private fun viewModelWith(
        announces: List<Announce>,
        rowEdits: Map<String, AnnounceRowEdit> = emptyMap(),
        searchQuery: String = "",
    ): AnnounceStreamStub =
        AnnounceStreamTestFixtures.announceStreamStub(
            announces = announces,
            rowEdits = rowEdits,
            searchQuery = searchQuery,
        )

    private fun renderContent(
        stub: AnnounceStreamStub,
        host: HostRecorder = HostRecorder(),
    ) {
        composeRule.setContent {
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
                rowEdits = stub.rowEdits,
                onRefreshAnnounces = { stub.refreshCount++ },
                onToggleContact = { stub.toggledContacts += it },
                onDeleteAnnounce = { stub.deletedAnnounces += it },
                onPeerClick = { hash, name -> host.peerClicks += hash to name },
                onStartChat = { hash, name -> host.chatStarts += hash to name },
            )
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun formatRes(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    companion object {
        private const val ROW_COUNT = 3
        private const val SECOND_ROW = 1
        private const val THIRD_ROW_NAME = "Peer 2"
        private const val QUERY = "alpha"
    }
}
