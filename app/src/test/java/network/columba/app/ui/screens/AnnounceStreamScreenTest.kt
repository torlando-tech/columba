package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.rns.api.model.NodeType
import network.columba.app.test.AnnounceStreamTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.viewmodel.AnnounceError
import network.columba.app.viewmodel.AnnounceRowEdit
import network.columba.app.viewmodel.AnnounceStreamViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for AnnounceStreamScreen.kt.
 * Tests the announce button functionality added to the top bar.
 * Uses Robolectric + Compose for local testing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceStreamScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Top App Bar Tests ==========

    @Test
    fun announceStreamScreen_displaysTitle() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Discovered Nodes").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_displaysReachableCount() {
        val mockViewModel = createMockAnnounceStreamViewModel(reachableCount = 5)

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("5 nodes in range (active paths)").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_displaysAnnounceButton() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Announce now").assertIsDisplayed()
    }

    // ========== Announce Button Tests ==========

    @Test
    fun announceButton_whenNotAnnouncing_isEnabled() {
        val mockViewModel = createMockAnnounceStreamViewModel(isAnnouncing = false)

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Announce now").assertIsEnabled()
    }

    @Test
    fun announceButton_whenAnnouncing_showsProgressIndicator() {
        val mockViewModel = createMockAnnounceStreamViewModel(isAnnouncing = true)

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // When announcing, the Campaign icon is replaced with a progress indicator
        // so "Announce now" content description should not exist
        composeTestRule.onNodeWithContentDescription("Announce now").assertDoesNotExist()
    }

    @Test
    fun announceButton_click_triggersTriggerAnnounce() {
        var triggerAnnounceCalled = false
        val mockViewModel = createMockAnnounceStreamViewModel()
        every { mockViewModel.triggerAnnounce() } answers { triggerAnnounceCalled = true }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Announce now").performClick()

        verify { mockViewModel.triggerAnnounce() }
        assertTrue("triggerAnnounce() should be called when button is clicked", triggerAnnounceCalled)
    }

    // ========== Filter Toggle Button Tests (GH issue #922) ==========

    @Test
    fun filterToggle_defaultExpanded_showsHideFiltersIcon() {
        // Default LocalWindowSize is phone-portrait (Medium height) so the
        // standalone screen starts with filters expanded; the icon should
        // therefore be the "hide" (FilterAltOff) variant.
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Hide filters").assertIsDisplayed()
    }

    @Test
    fun filterToggle_tapping_collapsesChipRows() {
        // Start expanded (the default). Tap the Filter icon: the aspect
        // chip labels disappear because the row is now collapsed. With no
        // filter restricting the view, the pill row also stays hidden, so
        // collapsing yields maximum list real estate.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
                showAudioAnnounces = true,
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Peers").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Hide filters").performClick()

        composeTestRule.onNodeWithText("Peers").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Show filters").assertIsDisplayed()
    }

    @Test
    fun filterToggle_whenCollapsedWithFilterActive_pillRowSurfacesIt() {
        // Single aspect active → pill row shows that aspect label when collapsed.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.NODE),
                showAudioAnnounces = false,
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Initial state: expanded — chips visible, no pill row.
        composeTestRule.onNodeWithContentDescription("Hide filters").performClick()

        // After collapse the pill row should describe the active filter.
        composeTestRule
            .onNodeWithContentDescription("Active filters: Sites. Tap to edit.")
            .assertIsDisplayed()
    }

    // ========== Search Tests ==========

    @Test
    fun announceStreamScreen_displaysSearchButton() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Search").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_searchButtonClick_togglesSearchBar() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Initially search bar is hidden
        composeTestRule.onNodeWithText("Search by name or hash...").assertDoesNotExist()

        // Click search button
        composeTestRule.onNodeWithContentDescription("Search").performClick()

        // Search bar appears
        composeTestRule.onNodeWithText("Search by name or hash...").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_dismissedSearch_withNonBlankQuery_keepsFilterVisible() {
        val mockViewModel = createMockAnnounceStreamViewModel(searchQuery = "alice")

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Open search: the chip is redundant while the bar shows the query
        composeTestRule.onNodeWithContentDescription("Search").performClick()
        composeTestRule.onNodeWithText("Filtering: \"alice\"").assertDoesNotExist()

        // Dismiss: the live filter must stay visible outside the bar
        composeTestRule.onNodeWithContentDescription("Close search").performClick()
        composeTestRule.onNodeWithText("Filtering: \"alice\"").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_backWhileSearchOpen_collapsesSearchInsteadOfPoppingTheTab() {
        var hostBackInvoked = false
        val mockViewModel = createMockAnnounceStreamViewModel(searchQuery = "alice")

        composeTestRule.setContent {
            BackHandler { hostBackInvoked = true }
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("Search").performClick()
        // The screen's BackHandler only becomes enabled once the toggle recomposes
        composeTestRule.waitForIdle()
        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }

        assertEquals(false, hostBackInvoked)
        assertEquals("alice", mockViewModel.searchQuery.value)
        composeTestRule.onNodeWithText("Filtering: \"alice\"").assertIsDisplayed()
    }

    @Test
    fun announceStreamContent_activeQuery_omitsTheLoadedOnlyCount() {
        // The announce list is paged, so itemCount counts loaded rows, not matches:
        // the chip must not advertise a number that grows while scrolling.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                searchQuery = "alice",
                announces =
                    listOf(
                        TestFactories.createAnnounce(peerName = "alice"),
                        TestFactories.createAnnounce(destinationHash = "bobhash", peerName = "bob"),
                    ),
            )

        composeTestRule.setContent {
            AnnounceStreamContent(viewModel = mockViewModel, showSearchFilter = true)
        }

        composeTestRule.onNodeWithText("Filtering: \"alice\"").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 matches").assertDoesNotExist()
        composeTestRule.onNodeWithText("0 matches").assertDoesNotExist()
    }

    @Test
    fun announceStreamScreen_filteredEmpty_showsQueryAwareEmptyState() {
        val mockViewModel = createMockAnnounceStreamViewModel(searchQuery = "alice")

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("No nodes match \"alice\"").assertIsDisplayed()
        composeTestRule.onNodeWithText("No nodes discovered yet").assertDoesNotExist()
    }

    // ========== Empty State Tests ==========

    @Test
    fun announceStreamScreen_emptyList_displaysEmptyState() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("No nodes discovered yet").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_emptyList_displaysEmptyStateDescription() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Listening for announces...").assertIsDisplayed()
    }

    @Test
    fun emptyAnnounceState_displaysCorrectText() {
        composeTestRule.setContent {
            EmptyAnnounceState()
        }

        composeTestRule.onNodeWithText("No nodes discovered yet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Listening for announces...").assertIsDisplayed()
    }

    // ========== Filter Chip Tests ==========

    @Test
    fun filterChips_alwaysVisibleAboveList() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Chip rows should render without any interaction — aspect row labels.
        composeTestRule.onNodeWithText("Peers").assertIsDisplayed()
        composeTestRule.onNodeWithText("Sites").assertIsDisplayed()
        composeTestRule.onNodeWithText("Relays").assertIsDisplayed()
        composeTestRule.onNodeWithText("Audio").assertIsDisplayed()
    }

    @Test
    fun filterChips_displayInterfaceOptions() {
        val mockViewModel = createMockAnnounceStreamViewModel()

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Interface chip row is a LazyRow; later chips ("Other") sit past the
        // default test viewport. Scroll the row to surface each chip before
        // asserting. `hasScrollAction()` matches both chip rows (aspect + interface)
        // — index [1] selects the interface row, which is second in the column.
        val interfaceRow = composeTestRule.onAllNodes(hasScrollAction())[1]
        listOf("Local", "TCP", "TCP Server", "Bluetooth", "RNode", "Other").forEach { label ->
            interfaceRow.performScrollToNode(hasText(label))
            composeTestRule.onNodeWithText(label).assertIsDisplayed()
        }
    }

    @Test
    fun filterChips_tappingAspect_fromAllNarrowsToSingle() {
        // Default = canonical All state ({PEER, NODE, PROPAGATION_NODE} + audio).
        // Exclusive: tap "Sites" should narrow to just NODE and drop audio.
        val mockViewModel = createMockAnnounceStreamViewModel()
        var capturedTypes: Set<NodeType>? = null
        var capturedShowAudio: Boolean? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { capturedTypes = firstArg() }
        every { mockViewModel.updateShowAudioAnnounces(any()) } answers { capturedShowAudio = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Sites").performClick()

        assertEquals(
            "Exclusive: tapping Sites from All should narrow to NODE only, not append",
            setOf(NodeType.NODE),
            capturedTypes,
        )
        assertEquals(
            "Exclusive: selecting a non-audio aspect should deselect audio",
            false,
            capturedShowAudio,
        )
    }

    @Test
    fun filterChips_tappingAudioAspect_dropsNodeTypes() {
        // Default = canonical All. Audio is exclusive too: tapping it should
        // drop every node type so only PHONE/audio announces remain visible.
        val mockViewModel = createMockAnnounceStreamViewModel()
        var capturedTypes: Set<NodeType>? = null
        var capturedShowAudio: Boolean? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { capturedTypes = firstArg() }
        every { mockViewModel.updateShowAudioAnnounces(any()) } answers { capturedShowAudio = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Audio").performClick()

        assertEquals(emptySet<NodeType>(), capturedTypes)
        assertEquals(true, capturedShowAudio)
    }

    @Test
    fun filterChips_tappingAll_restoresFullSetFromSingle() {
        // Start with a single aspect (Peers); tapping the All chip directly
        // must restore all 3 node types + re-enable audio. Greptile flagged
        // that the All-click path had no direct coverage.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.PEER),
                showAudioAnnounces = false,
            )
        var capturedTypes: Set<NodeType>? = null
        var capturedShowAudio: Boolean? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { capturedTypes = firstArg() }
        every { mockViewModel.updateShowAudioAnnounces(any()) } answers { capturedShowAudio = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // Aspect row's "All" is the first node; interface row has its own "All".
        // Match the aspect-row All by its position (first occurrence at row 0).
        composeTestRule.onAllNodes(hasText("All"))[0].performClick()

        assertEquals(
            "Tapping All should restore the full node-type set",
            setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
            capturedTypes,
        )
        assertEquals(
            "Tapping All should re-enable audio",
            true,
            capturedShowAudio,
        )
    }

    @Test
    fun filterChips_tappingAspect_normalisesMessyMultiState() {
        // Pre-PR persisted state could carry over a partial set like
        // {PEER, NODE} with audio=false — neither the canonical All nor a
        // single-chip state. Tapping any chip from that state should still
        // narrow cleanly via the exclusive replace path (proving the
        // handler isn't sensitive to the input shape).
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.PEER, NodeType.NODE),
                showAudioAnnounces = false,
            )
        var capturedTypes: Set<NodeType>? = null
        var capturedShowAudio: Boolean? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { capturedTypes = firstArg() }
        every { mockViewModel.updateShowAudioAnnounces(any()) } answers { capturedShowAudio = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Relays").performClick()

        assertEquals(setOf(NodeType.PROPAGATION_NODE), capturedTypes)
        assertEquals(false, capturedShowAudio)
    }

    @Test
    fun filterChips_tappingActiveAspect_snapsBackToAll() {
        // Single aspect selected: PEER only, audio off → activeAspects = {PEER}.
        // Tapping the only-active chip should snap to All instead of leaving
        // an empty filter (which would render a blank list).
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.PEER),
                showAudioAnnounces = false,
            )
        var capturedTypes: Set<NodeType>? = null
        var capturedShowAudio: Boolean? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { capturedTypes = firstArg() }
        every { mockViewModel.updateShowAudioAnnounces(any()) } answers { capturedShowAudio = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Peers").performClick()

        assertEquals(
            "Re-tapping the only active aspect should snap to all node types",
            setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
            capturedTypes,
        )
        assertEquals(
            "Snap-back should also re-enable showAudioAnnounces to match All-chip semantics",
            true,
            capturedShowAudio,
        )
    }

    @Test
    fun filterChips_tappingInterface_selectsExclusively() {
        // No interface restriction initially. Tapping TCP picks just TCP.
        val mockViewModel = createMockAnnounceStreamViewModel()
        var capturedInterfaces: Set<InterfaceType>? = null
        every {
            mockViewModel.updateSelectedInterfaceTypes(any())
        } answers { capturedInterfaces = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("TCP").performClick()

        verify { mockViewModel.updateSelectedInterfaceTypes(setOf(InterfaceType.TCP_CLIENT)) }
        assertEquals(setOf(InterfaceType.TCP_CLIENT), capturedInterfaces)
    }

    @Test
    fun filterChips_tappingInterface_replacesPriorSelection() {
        // Start with RNode active. Exclusive: tapping TCP must REPLACE,
        // not add — capturing the same regression issue #862 calls out.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedInterfaceTypes = setOf(InterfaceType.RNODE),
            )
        var capturedInterfaces: Set<InterfaceType>? = null
        every {
            mockViewModel.updateSelectedInterfaceTypes(any())
        } answers { capturedInterfaces = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("TCP").performClick()

        assertEquals(
            "Exclusive: tapping TCP while RNode was active should replace, not combine",
            setOf(InterfaceType.TCP_CLIENT),
            capturedInterfaces,
        )
    }

    @Test
    fun filterChips_tappingInterface_normalisesMessyMultiState() {
        // Pre-PR persisted state could carry over a multi-type set like
        // {TCP_CLIENT, RNODE}. Tapping any chip from that state should
        // still narrow cleanly via the exclusive replace path — proving
        // the interface row applies the same robustness as the aspect row.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedInterfaceTypes = setOf(InterfaceType.TCP_CLIENT, InterfaceType.RNODE),
            )
        var capturedInterfaces: Set<InterfaceType>? = null
        every {
            mockViewModel.updateSelectedInterfaceTypes(any())
        } answers { capturedInterfaces = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Bluetooth").performClick()

        assertEquals(
            "Exclusive: tapping Bluetooth from a messy multi-type state should narrow to BLE only",
            setOf(InterfaceType.BLE),
            capturedInterfaces,
        )
    }

    @Test
    fun filterChips_tappingActiveInterface_snapsBackToAll() {
        // Only TCP active; tapping TCP again should clear the restriction.
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedInterfaceTypes = setOf(InterfaceType.TCP_CLIENT),
            )
        var capturedInterfaces: Set<InterfaceType>? = null
        every {
            mockViewModel.updateSelectedInterfaceTypes(any())
        } answers { capturedInterfaces = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("TCP").performClick()

        assertEquals(
            "Tapping the only-active interface chip should snap back to All (empty)",
            emptySet<InterfaceType>(),
            capturedInterfaces,
        )
    }

    // ========== Frozen-stream new-announce behavior (GH #1166) ==========

    @Test
    fun newAnnounces_whileAtTop_reloadOnceWithoutWaitingBanner() {
        val counts = MutableStateFlow(0)
        val mockViewModel = createMockAnnounceStreamViewModel()
        every { mockViewModel.newAnnounceCount } returns counts

        composeTestRule.setContent {
            AnnounceStreamContent(viewModel = mockViewModel)
        }
        composeTestRule.waitForIdle()

        counts.value = 2
        composeTestRule.waitForIdle()

        // The reload happens on the count change; a static non-zero count must not spin it.
        verify(exactly = 1) { mockViewModel.refreshAnnounces() }
        composeTestRule.onNodeWithContentDescription(str(R.string.announce_scroll_to_top)).assertDoesNotExist()
    }

    @Test
    fun newAnnounces_whileScrolled_showBannerAndReloadOnlyOnRequest() {
        val counts = MutableStateFlow(0)
        val announces = (0 until 20).map { index -> testAnnounce(index) }
        val mockViewModel = createMockAnnounceStreamViewModel(announces = announces)
        every { mockViewModel.newAnnounceCount } returns counts

        composeTestRule.setContent {
            AnnounceStreamContent(viewModel = mockViewModel)
        }
        composeTestRule
            .onNode(hasScrollAction() and hasAnyDescendant(hasText("Peer 0")))
            .performScrollToIndex(5)
        composeTestRule.waitForIdle()

        counts.value = 3
        composeTestRule.waitForIdle()

        // Scrolled viewport: new announces must not replace loaded pages.
        verify(exactly = 0) { mockViewModel.refreshAnnounces() }
        composeTestRule.onNodeWithContentDescription(str(R.string.announce_scroll_to_top)).assertIsDisplayed()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription(str(R.string.announce_scroll_to_top)).performClick()
        composeTestRule.waitForIdle()
        verify(atLeast = 1) { mockViewModel.refreshAnnounces() }
    }

    private fun str(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    @Test
    fun deletingAllCardsWhileScrolled_keepsArrivalsReloading() {
        val counts = MutableStateFlow(0)
        val edits = MutableStateFlow<Map<String, AnnounceRowEdit>>(emptyMap())
        val announces = (0 until 20).map { index -> testAnnounce(index) }
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = announces,
                rowEditsState = edits,
            )
        every { mockViewModel.newAnnounceCount } returns counts

        composeTestRule.setContent {
            AnnounceStreamContent(viewModel = mockViewModel)
        }
        composeTestRule
            .onNode(hasScrollAction() and hasAnyDescendant(hasText("Peer 0")))
            .performScrollToIndex(5)
        composeTestRule.waitForIdle()

        edits.value = announces.associate { it.destinationHash to AnnounceRowEdit(isDeleted = true) }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No nodes discovered yet").assertIsDisplayed()

        // The list stays mounted, so the scroll position clamps to the top and a later
        // arrival still reloads it instead of leaving the tab stuck on the empty state.
        counts.value = 1
        composeTestRule.waitForIdle()
        verify { mockViewModel.refreshAnnounces() }
    }

    private fun testAnnounce(index: Int) =
        Announce(
            destinationHash = "%032x".format(index.toLong()),
            peerName = "Peer $index",
            publicKey = ByteArray(32),
            appData = null,
            hops = 1,
            lastSeenTimestamp = 1_000L + index,
            nodeType = "PEER",
        )

    @Test
    fun announceStreamScreen_hidesRowsMarkedDeleted() {
        val announces = (0 until 3).map { index -> testAnnounce(index) }
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = announces,
                rowEdits = mapOf(announces[1].destinationHash to AnnounceRowEdit(isDeleted = true)),
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("Peer 0").assertIsDisplayed()
        composeTestRule.onNodeWithText("Peer 1").assertDoesNotExist()
        composeTestRule.onNodeWithText("Peer 2").assertIsDisplayed()
    }

    @Test
    fun announceStreamScreen_allRowsDeleted_showsEmptyState() {
        val announcements = (0 until 2).map { index -> testAnnounce(index) }
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = announcements,
                rowEdits =
                    announcements.associate {
                        it.destinationHash to AnnounceRowEdit(isDeleted = true)
                    },
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithText("No nodes discovered yet").assertIsDisplayed()
    }

    // ========== Row, menu and dialog callbacks (layer B gap audit) ==========
    //
    // What the tests above never touched: the callbacks that leave the screen
    // (`onPeerClick`, `onStartChat`) and the ViewModel writes behind the star, the
    // long-press menu and both confirmation dialogs. Every one of them is wired inside a
    // lambda in the production composable, so a refactor that drops an argument, swaps
    // `(hash, name)` for `(name, hash)`, or forgets to dismiss a surface keeps all of the
    // assertions above green.

    @Test
    fun announceStreamScreen_cardClick_reportsHashAndNameToHost() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        var openedHash: String? = null
        var openedName: String? = null
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(
                viewModel = mockViewModel,
                onPeerClick = { hash, name ->
                    openedHash = hash
                    openedName = name
                },
            )
        }

        composeTestRule.onNode(hasText("Alice Relay")).performClick()

        assertEquals(peer.destinationHash, openedHash)
        assertEquals("Alice Relay", openedName)
    }

    @Test
    fun announceStreamScreen_starOnCard_togglesContactForThatRowOnly() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))
        var toggledHash: String? = null
        every { mockViewModel.toggleContact(any()) } answers { toggledHash = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        // The star is nested inside the card's combinedClickable, so it is only addressable
        // in the unmerged tree.
        composeTestRule
            .onNodeWithContentDescription("Save to contacts", useUnmergedTree = true)
            .performClick()

        assertEquals(
            "the star must save exactly the announce it sits on",
            peer.destinationHash,
            toggledHash,
        )
    }

    @Test
    fun announceStreamScreen_rowEditFavoritesRow_showsSavedStarForAnUnsavedPeer() {
        // The row's saved state comes from the edit overlay, not from the announce itself
        // (the stream is frozen, so the DB row behind it is deliberately stale).
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay", isFavorite = false)
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = listOf(peer),
                rowEdits = mapOf(peer.destinationHash to AnnounceRowEdit(isFavorite = true)),
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule
            .onNodeWithContentDescription("Remove from contacts", useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription("Save to contacts", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun announceStreamScreen_longPress_opensMenuWithoutOpeningDetails() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        var detailsOpened = false
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(
                viewModel = mockViewModel,
                onPeerClick = { _, _ -> detailsOpened = true },
            )
        }

        openContextMenu("Alice Relay")

        assertEquals("a long press must open the menu, not the detail screen", false, detailsOpened)
        composeTestRule.onNodeWithText("Save Peer").assertIsDisplayed()
    }

    @Test
    fun contextMenu_savePeer_togglesContactAndClosesMenu() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }
        openContextMenu("Alice Relay")

        composeTestRule.onNodeWithText("Save Peer").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { mockViewModel.toggleContact(peer.destinationHash) }
        assertTrue("the menu must dismiss itself after acting", !contextMenuIsOpen())
    }

    @Test
    fun contextMenu_startChat_reportsHashAndNameToHost() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Site", aspect = "lxmf.delivery")
        var chatHash: String? = null
        var chatName: String? = null
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(
                viewModel = mockViewModel,
                onStartChat = { hash, name ->
                    chatHash = hash
                    chatName = name
                },
            )
        }
        openContextMenu("Alice Site")

        composeTestRule.onNodeWithText("Start Chat").performClick()

        assertEquals(peer.destinationHash, chatHash)
        assertEquals("Alice Site", chatName)
    }

    @Test
    fun contextMenu_nonDeliveryAspect_offersNoStartChatEntry() {
        // The guarded branch: only lxmf.delivery peers can receive a chat, so the entry
        // must not be rendered at all for any other aspect.
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Weather Station", aspect = "custom.service")
        var chatRequested = false
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel, onStartChat = { _, _ -> chatRequested = true })
        }
        openContextMenu("Weather Station")

        composeTestRule.onNodeWithText("Start Chat").assertDoesNotExist()
        composeTestRule.onNodeWithText("View Details").assertIsDisplayed()
        assertEquals(false, chatRequested)
    }

    @Test
    fun contextMenu_viewDetails_opensDetailsForThatPeer() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        var openedHash: String? = null
        var openedName: String? = null
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(
                viewModel = mockViewModel,
                onPeerClick = { hash, name ->
                    openedHash = hash
                    openedName = name
                },
            )
        }
        openContextMenu("Alice Relay")

        composeTestRule.onNodeWithText("View Details").performClick()

        assertEquals(peer.destinationHash, openedHash)
        assertEquals(
            "the menu must open the details of the announce it was opened for, name included",
            "Alice Relay",
            openedName,
        )
    }

    @Test
    fun deleteAnnounceDialog_confirm_deletesOnlyThatHash() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }
        openContextMenu("Alice Relay")
        composeTestRule.onNodeWithText("Delete").performClick()

        composeTestRule.onNodeWithText("Delete Announce?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete").performClick()

        verify(exactly = 1) { mockViewModel.deleteAnnounce(peer.destinationHash) }
        composeTestRule.onNodeWithText("Delete Announce?").assertDoesNotExist()
    }

    @Test
    fun deleteAnnounceDialog_cancel_deletesNothing() {
        val peer = AnnounceStreamTestFixtures.announce(peerName = "Alice Relay")
        val mockViewModel = createMockAnnounceStreamViewModel(announces = listOf(peer))

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }
        openContextMenu("Alice Relay")
        composeTestRule.onNodeWithText("Delete").performClick()

        composeTestRule.onNodeWithText("Cancel").performClick()

        verify(exactly = 0) { mockViewModel.deleteAnnounce(any()) }
        // Cancel must take the confirmation away. The list is rendered behind the dialog, so
        // "the row is still visible" cannot tell a dismissed dialog from one that stayed open.
        composeTestRule.onNodeWithText("Delete Announce?").assertDoesNotExist()
        composeTestRule.onNodeWithText("Alice Relay").assertIsDisplayed()
    }

    @Test
    fun clearAllAnnouncesDialog_confirm_clearsEveryAnnounce() {
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = AnnounceStreamTestFixtures.announceRange(2),
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Clear All Announces").performClick()

        composeTestRule.onNodeWithText("Clear All Announces?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Clear All").performClick()

        verify(exactly = 1) { mockViewModel.deleteAllAnnounces() }
        // Same on the confirm path: a confirmation that stays open after acting would keep
        // blocking the tab.
        composeTestRule.onNodeWithText("Clear All Announces?").assertDoesNotExist()
    }

    @Test
    fun clearAllAnnouncesDialog_cancel_clearsNothing() {
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                announces = AnnounceStreamTestFixtures.announceRange(2),
            )

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel)
        }

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        composeTestRule.onNodeWithText("Clear All Announces").performClick()

        composeTestRule.onNodeWithText("Cancel").performClick()

        verify(exactly = 0) { mockViewModel.deleteAllAnnounces() }
        composeTestRule.onNodeWithText("Clear All Announces?").assertDoesNotExist()
        composeTestRule.onNodeWithText("Peer 0").assertIsDisplayed()
    }

    @Test
    fun initialFilterType_preselectsThatNodeType() {
        // Reached from relay settings' "View All Relays...", which must land on the tab
        // already filtered to that node type.
        val mockViewModel = createMockAnnounceStreamViewModel()
        var requestedTypes: Set<NodeType>? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { requestedTypes = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel, initialFilterType = "PROPAGATION_NODE")
        }

        assertEquals(
            "the forwarded name must preselect exactly that node type",
            setOf(NodeType.PROPAGATION_NODE),
            requestedTypes,
        )
    }

    @Test
    fun initialFilterType_unknownName_leavesFiltersUntouched() {
        // A name the enum does not know must degrade to "no filter", not to an empty
        // selection, which would render an empty list.
        val mockViewModel = createMockAnnounceStreamViewModel()
        var requestedTypes: Set<NodeType>? = null
        every { mockViewModel.updateSelectedNodeTypes(any()) } answers { requestedTypes = firstArg() }

        composeTestRule.setContent {
            AnnounceStreamScreen(viewModel = mockViewModel, initialFilterType = "NOT_A_NODE_TYPE")
        }
        composeTestRule.waitForIdle()

        assertEquals(
            "an unknown node-type name must not touch the filter at all",
            null,
            requestedTypes,
        )
        // The user-visible consequence: the tab keeps the unfiltered "All" selection rather
        // than falling through to an empty selection, which would render a blank list.
        composeTestRule.onAllNodes(hasText("All"))[0].assertIsSelected()
    }

    @Test
    fun announceStreamContent_collapsedFilterPill_requestsExpansionFromHost() {
        var expansionRequested = false
        val mockViewModel =
            createMockAnnounceStreamViewModel(
                selectedNodeTypes = setOf(NodeType.NODE),
                showAudioAnnounces = false,
            )

        composeTestRule.setContent {
            AnnounceStreamContent(
                viewModel = mockViewModel,
                filtersExpanded = false,
                onExpandFiltersRequest = { expansionRequested = true },
            )
        }

        composeTestRule
            .onNodeWithContentDescription("Active filters: Sites. Tap to edit.")
            .performClick()

        assertEquals(true, expansionRequested)
    }

    @Test
    fun announceStreamContent_searchFilterHiddenByHost_omitsSummaryChip() {
        val mockViewModel = createMockAnnounceStreamViewModel(searchQuery = "alice")

        composeTestRule.setContent {
            AnnounceStreamContent(viewModel = mockViewModel, showSearchFilter = false)
        }

        composeTestRule.onNodeWithText("Filtering: \"alice\"").assertDoesNotExist()
    }

    private fun openContextMenu(peerName: String) {
        val card = composeTestRule.onNode(hasText(peerName))
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            card.fetchSemanticsNode("card for $peerName").boundsInRoot.width > 0f
        }
        var attempts = 0
        while (!contextMenuIsOpen() && attempts < MAX_CONTEXT_MENU_ATTEMPTS) {
            card.performTouchInput { longClick() }
            composeTestRule.waitForIdle()
            attempts++
        }
        assertTrue("the context menu for $peerName never opened after $attempts presses", contextMenuIsOpen())
    }

    private fun contextMenuIsOpen(): Boolean =
        composeTestRule
            .onAllNodes(hasText("View Details"))
            .fetchSemanticsNodes()
            .isNotEmpty()

    private companion object {
        const val MAX_CONTEXT_MENU_ATTEMPTS = 3
    }

    // ========== Test Helpers ==========
    // Delegates to the harness fixture so the announce-stream layers (A: semantics
    // goldens, C: font scale / landscape) and these interaction tests share one mirror
    // of the ViewModel's flow surface: a flow the screen starts collecting has to be
    // stubbed once, and an unstubbed call still fails loudly instead of defaulting.
    // Grouping the parameters into a config object would obscure that 1:1 mirror;
    // @Suppress is the right call per the no-baseline-bumps rule.
    @Suppress("detekt:LongParameterList")
    private fun createMockAnnounceStreamViewModel(
        reachableCount: Int = 0,
        isAnnouncing: Boolean = false,
        announceSuccess: Boolean = false,
        announceError: AnnounceError? = null,
        // Default = canonical All state under the new exclusive contract:
        // all 3 node types + audio active. Tests that need a single-chip or
        // partial state override these explicitly.
        selectedNodeTypes: Set<NodeType> =
            setOf(NodeType.PEER, NodeType.NODE, NodeType.PROPAGATION_NODE),
        showAudioAnnounces: Boolean = true,
        selectedInterfaceTypes: Set<InterfaceType> = emptySet(),
        searchQuery: String = "",
        announces: List<Announce> = emptyList(),
        rowEdits: Map<String, AnnounceRowEdit> = emptyMap(),
        rowEditsState: MutableStateFlow<Map<String, AnnounceRowEdit>>? = null,
    ): AnnounceStreamViewModel =
        AnnounceStreamTestFixtures.announceStreamViewModel(
            reachableCount = reachableCount,
            isAnnouncing = isAnnouncing,
            announceSuccess = announceSuccess,
            announceError = announceError,
            selectedNodeTypes = selectedNodeTypes,
            showAudioAnnounces = showAudioAnnounces,
            selectedInterfaceTypes = selectedInterfaceTypes,
            searchQuery = searchQuery,
            announces = announces,
            rowEdits = rowEdits,
            rowEditsState = rowEditsState,
        )
}
