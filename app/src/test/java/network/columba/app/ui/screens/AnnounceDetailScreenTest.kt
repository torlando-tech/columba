package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.InterfaceType
import network.columba.app.data.repository.Announce
import network.columba.app.data.repository.AnnounceInterfaceSighting
import network.columba.app.test.AnnounceDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.AnnounceStreamViewModel
import network.columba.app.viewmodel.NomadNetAutoIdentifyViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for AnnounceDetailScreen.
 * Tests the node details display including transfer size limit for propagation nodes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnnounceDetailScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // The screen observes this flow unconditionally (autoIdentifyNodes); stub it
    // so the default hiltViewModel() factory is never invoked under Robolectric.
    // Empty set means no node is flagged, so the auto-identify card is OFF (and
    // not shown for the lxmf.* announce fixtures used below).
    private val mockAutoIdentifyViewModel =
        mockk<NomadNetAutoIdentifyViewModel> {
            every { autoIdentifyNodes } returns MutableStateFlow(emptySet())
        }

    // ========== Transfer Size Limit Card Tests ==========

    @Test
    fun `transfer size limit card displays for propagation node with limit`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createPropagationNodeAnnounce(transferLimitKb = 25600) // 25 MB

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Transfer Size Limit").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("25 MB").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Maximum message size accepted by this relay")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `transfer size limit card displays KB for small limits`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createPropagationNodeAnnounce(transferLimitKb = 256)

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Transfer Size Limit").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("256 KB").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `transfer size limit card displays fractional MB`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createPropagationNodeAnnounce(transferLimitKb = 1536) // 1.5 MB

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Transfer Size Limit").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("1.5 MB").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `transfer size limit card not displayed when limit is null`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createPropagationNodeAnnounce(transferLimitKb = null)

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Transfer Size Limit").assertDoesNotExist()
    }

    @Test
    fun `transfer size limit card not displayed for non-propagation nodes`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createLxmfPeerAnnounce()

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(emptyList())

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Transfer Size Limit").assertDoesNotExist()
    }

    @Test
    fun `node details distinguishes current path from recent interfaces`() {
        val mockViewModel = mockk<AnnounceStreamViewModel>()
        val announce = createLxmfPeerAnnounce().copy(
            receivingInterface = "TCPClientInterface[Backbone]",
            receivingInterfaceType = "TCP_CLIENT",
        )
        val sightings =
            listOf(
                AnnounceInterfaceSighting(
                    interfaceType = InterfaceType.TCP_CLIENT,
                    receivingInterface = "TCPClientInterface[Backbone]",
                    lastSeenTimestamp = System.currentTimeMillis(),
                    hops = 1,
                ),
                AnnounceInterfaceSighting(
                    interfaceType = InterfaceType.RNODE,
                    receivingInterface = "RNodeInterface[Radio]",
                    lastSeenTimestamp = System.currentTimeMillis() - 60_000,
                    hops = 2,
                ),
            )

        every { mockViewModel.getAnnounceFlow(any()) } returns MutableStateFlow(announce)
        every { mockViewModel.isContactFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isMyRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isPreferredRelayFlow(any()) } returns MutableStateFlow(false)
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)
        every { mockViewModel.getLinkedAnnouncesFlow(any()) } returns MutableStateFlow(emptyList())
        every { mockViewModel.getRecentInterfaceSightings(any()) } returns MutableStateFlow(sightings)

        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = "test_hash",
                    onBackClick = {},
                    onStartChat = { _, _ -> },
                    onViewAnnounce = {},
                    viewModel = mockViewModel,
                    autoIdentifyViewModel = mockAutoIdentifyViewModel,
                )
            }
        }

        composeTestRule.onNodeWithText("Current Path").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Seen Via — Last 30 Days").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("RNode").performScrollTo().assertIsDisplayed()
    }

    // ========== Helper Functions ==========

    private fun createPropagationNodeAnnounce(transferLimitKb: Int? = 256): Announce =
        Announce(
            destinationHash = "0102030405060708090a0b0c0d0e0f10",
            peerName = "Test Propagation Node",
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = 2,
            lastSeenTimestamp = System.currentTimeMillis(),
            nodeType = "PROPAGATION_NODE",
            receivingInterface = "TCP",
            receivingInterfaceType = "TCP",
            aspect = "lxmf.propagation",
            isFavorite = false,
            stampCost = 16,
            stampCostFlexibility = 2,
            peeringCost = null,
            propagationTransferLimitKb = transferLimitKb,
        )

    private fun createLxmfPeerAnnounce(): Announce =
        Announce(
            destinationHash = "0102030405060708090a0b0c0d0e0f10",
            peerName = "Test Peer",
            publicKey = ByteArray(32) { it.toByte() },
            appData = null,
            hops = 1,
            lastSeenTimestamp = System.currentTimeMillis(),
            nodeType = "LXMF_PEER",
            receivingInterface = "BLE",
            receivingInterfaceType = "BLE",
            aspect = "lxmf.delivery",
            isFavorite = false,
            stampCost = null,
            stampCostFlexibility = null,
            peeringCost = null,
            propagationTransferLimitKb = null,
        )

    // ========== The screen's own callbacks (harness layer B) ==========
    //
    // Everything above asserts that a card renders. Nothing above touches what this screen is
    // reached *for*: the actions around the cards (start chat, relay, priority list, save/remove,
    // block, browse, cross-linked destination, auto-identify) and the confirmations that gate the
    // destructive ones. A refactor that renames a callback argument, drops the "is this already my
    // relay" gate, or blocks without navigating back leaves every card assertion green.

    private fun renderScreen(
        viewModel: AnnounceStreamViewModel,
        autoIdentifyViewModel: NomadNetAutoIdentifyViewModel = AnnounceDetailTestFixtures.autoIdentifyViewModel(),
        onBackClick: () -> Unit = {},
        onStartChat: (String, String) -> Unit = { _, _ -> },
        onViewAnnounce: (String) -> Unit = {},
        onBrowseNode: (String) -> Unit = {},
    ) {
        composeTestRule.setContent {
            MaterialTheme {
                AnnounceDetailScreen(
                    destinationHash = AnnounceDetailTestFixtures.HASH,
                    onBackClick = onBackClick,
                    onStartChat = onStartChat,
                    onViewAnnounce = onViewAnnounce,
                    onBrowseNode = onBrowseNode,
                    viewModel = viewModel,
                    autoIdentifyViewModel = autoIdentifyViewModel,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun `title bar back arrow navigates back`() {
        // Given
        var backClicks = 0
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(),
            onBackClick = { backClicks++ },
        )

        // When
        composeTestRule.onNodeWithContentDescription("Back").performClick()

        // Then
        assertEquals("the title bar arrow is the screen's navigation control", 1, backClicks)
    }

    @Test
    fun `go back button in the not-found state navigates back`() {
        // Given - the announce flow has nothing for this hash
        var backClicks = 0
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(announce = null),
            onBackClick = { backClicks++ },
        )

        // When
        composeTestRule.onNodeWithText("Go Back").performClick()

        // Then
        assertEquals("the empty state must offer a way out", 1, backClicks)
    }

    @Test
    fun `start chat reports this destination and its name`() {
        // Given
        val announce =
            AnnounceDetailTestFixtures.announce(peerName = "Harness Peer", aspect = "lxmf.delivery")
        var started: Pair<String, String>? = null
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(announce = announce),
            onStartChat = { hash, name -> started = hash to name },
        )

        // When
        composeTestRule.onNodeWithText("Start Chat").performScrollTo().performClick()

        // Then - the chat opens on the announced destination, not on the hash the caller guessed
        assertEquals(announce.destinationHash to "Harness Peer", started)
    }

    @Test
    fun `set as my relay asks the view model for this node`() {
        // Given - a relay the user does not yet use
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Relay",
                        nodeType = "PROPAGATION_NODE",
                        aspect = "lxmf.propagation",
                    ),
            )
        renderScreen(viewModel)

        // When
        val action = composeTestRule.onNodeWithText("Set as My Relay")
        action.performScrollTo().assertIsEnabled()
        action.performClick()

        // Then
        verify(exactly = 1) { viewModel.setAsMyRelay(AnnounceDetailTestFixtures.HASH) }
    }

    @Test
    fun `current relay button is disabled so a tap cannot re-set it`() {
        // Given - the same relay, now the active one
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Relay",
                        nodeType = "PROPAGATION_NODE",
                        aspect = "lxmf.propagation",
                    ),
                isMyRelay = true,
            )
        renderScreen(viewModel)

        // When - the user taps the action anyway
        val action = composeTestRule.onNodeWithText("Current Relay")
        action.performScrollTo().assertIsNotEnabled()
        action.performClick()

        // Then - an M3 button keeps its handler and ignores it, so the contract is silence
        verify(exactly = 0) { viewModel.setAsMyRelay(any()) }
    }

    @Test
    fun `add to priority list keeps the peer name for the nickname`() {
        // Given
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Relay",
                        nodeType = "PROPAGATION_NODE",
                        aspect = "lxmf.propagation",
                    ),
            )
        renderScreen(viewModel)

        // When
        val action = composeTestRule.onNodeWithText("Add to priority list")
        action.performScrollTo().assertIsEnabled()
        action.performClick()

        // Then
        verify(exactly = 1) {
            viewModel.addToPriorityList(AnnounceDetailTestFixtures.HASH, "Harness Relay")
        }
    }

    @Test
    fun `priority list button is disabled once the node is in it`() {
        // Given
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Relay",
                        nodeType = "PROPAGATION_NODE",
                        aspect = "lxmf.propagation",
                    ),
                isPreferredRelay = true,
            )
        renderScreen(viewModel)

        // When
        val action = composeTestRule.onNodeWithText("In priority list")
        action.performScrollTo().assertIsNotEnabled()
        action.performClick()

        // Then
        verify(exactly = 0) { viewModel.addToPriorityList(any(), any()) }
    }

    @Test
    fun `save peer on an unknown destination adds it without asking`() {
        // Given - the star's content description says what the tap will do
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel(isContact = false)
        renderScreen(viewModel)

        // When
        composeTestRule.onNodeWithContentDescription("Save peer").performClick()

        // Then - adding is not destructive, so it happens directly
        verify(exactly = 1) { viewModel.toggleContact(AnnounceDetailTestFixtures.HASH) }
        composeTestRule.onNodeWithText("Remove Contact?").assertDoesNotExist()
    }

    @Test
    fun `removing a saved peer asks before it happens`() {
        // Given
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true)
        renderScreen(viewModel)

        // When
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // Then - nothing is deleted until the dialog is answered
        composeTestRule.onNodeWithText("Remove Contact?").assertIsDisplayed()
        verify(exactly = 0) { viewModel.toggleContact(any()) }
    }

    @Test
    fun `remove contact confirmation removes the peer once`() {
        // Given - the confirmation summoned from the title bar
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true)
        renderScreen(viewModel)
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // When
        composeTestRule.onNodeWithText("Remove").performClick()
        composeTestRule.waitForIdle()

        // Then
        verify(exactly = 1) { viewModel.toggleContact(AnnounceDetailTestFixtures.HASH) }
        composeTestRule.onNodeWithText("Remove Contact?").assertDoesNotExist()
    }

    @Test
    fun `cancelling the remove confirmation keeps the peer`() {
        // Given
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true)
        renderScreen(viewModel)
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // When
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        // Then
        verify(exactly = 0) { viewModel.toggleContact(any()) }
        composeTestRule.onNodeWithText("Remove Contact?").assertDoesNotExist()
    }

    @Test
    fun `removing the current relay asks the relay question instead`() {
        // Given - a saved peer that is also the active relay
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true, isMyRelay = true)
        renderScreen(viewModel)

        // When
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // Then - dropping a relay needs the extra choice, not the plain confirm
        composeTestRule.onNodeWithText("Unset as Your Relay?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remove Contact?").assertDoesNotExist()
        verify(exactly = 0) { viewModel.unsetRelayAndDelete(any(), any()) }
    }

    @Test
    fun `unset relay with auto-select removes it and picks a replacement`() {
        // Given
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true, isMyRelay = true)
        renderScreen(viewModel)
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // When
        composeTestRule.onNodeWithText("Remove & Auto-Select New").performClick()
        composeTestRule.waitForIdle()

        // Then
        verify(exactly = 1) { viewModel.unsetRelayAndDelete(AnnounceDetailTestFixtures.HASH, true) }
        composeTestRule.onNodeWithText("Unset as Your Relay?").assertDoesNotExist()
    }

    @Test
    fun `unset relay without auto-select leaves the user with no relay`() {
        // Given
        val viewModel =
            AnnounceDetailTestFixtures.announceStreamViewModel(isContact = true, isMyRelay = true)
        renderScreen(viewModel)
        composeTestRule.onNodeWithContentDescription("Remove from saved").performClick()

        // When
        composeTestRule.onNodeWithText("Remove Only").performClick()
        composeTestRule.waitForIdle()

        // Then - the two answers are different actions, and the dialog closes either way
        verify(exactly = 1) { viewModel.unsetRelayAndDelete(AnnounceDetailTestFixtures.HASH, false) }
        composeTestRule.onNodeWithText("Unset as Your Relay?").assertDoesNotExist()
    }

    @Test
    fun `blocking a peer passes the blackhole choice and navigates back`() {
        // Given - the block dialog summoned from the screen
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel()
        var backClicks = 0
        renderScreen(viewModel, onBackClick = { backClicks++ })
        composeTestRule.onNodeWithText("Block").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Block Harness Peer?").assertIsDisplayed()

        // When - "Also blackhole" ticked. The labels are not clickable, so the checkbox is the
        // control and asserting it flipped keeps the verification below from passing on a dialog
        // nobody changed.
        val options = composeTestRule.onAllNodes(isToggleable())
        options[1].performClick()
        options[1].assertIsOn()
        // The screen's own Block button and the dialog's confirm action share a label, so the
        // dialog's is addressed by its window: the order nodes are collected in across windows is
        // not defined, and picking by position could click the button behind the dialog.
        composeTestRule
            .onNode(hasText("Block") and hasAnyAncestor(isDialog()))
            .performClick()
        composeTestRule.waitForIdle()

        // Then - the flag survives the screen's wiring, and the user leaves a peer they just blocked
        verify(exactly = 1) {
            viewModel.blockPeer(
                destinationHash = AnnounceDetailTestFixtures.HASH,
                peerName = "Harness Peer",
                publicKey = any(),
                blackholeEnabled = true,
            )
        }
        assertEquals("blocking navigates away from the blocked peer", 1, backClicks)
    }

    @Test
    fun `cancelling the block dialog blocks nobody`() {
        // Given
        val viewModel = AnnounceDetailTestFixtures.announceStreamViewModel()
        var backClicks = 0
        renderScreen(viewModel, onBackClick = { backClicks++ })
        composeTestRule.onNodeWithText("Block").performScrollTo().performClick()

        // When
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        // Then
        verify(exactly = 0) { viewModel.blockPeer(any(), any(), any(), any()) }
        assertEquals("dismissing the dialog must not navigate", 0, backClicks)
    }

    @Test
    fun `a telephony destination links to its messaging peer`() {
        // Given - the two announces share an identity
        val telephony =
            AnnounceDetailTestFixtures.announce(
                peerName = "Harness Phone",
                aspect = "lxst.telephony",
                nodeType = "NODE",
            )
        val messaging =
            AnnounceDetailTestFixtures.announce(
                destinationHash = "linked_messaging_hash",
                peerName = "Harness Peer",
            )
        var viewed: String? = null
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce = telephony,
                linkedAnnounces = listOf(messaging),
            ),
            onViewAnnounce = { viewed = it },
        )

        // When
        composeTestRule.onNodeWithText("View messaging destination").performScrollTo().performClick()

        // Then - the cross-link carries the linked destination, not the one on screen
        assertEquals("linked_messaging_hash", viewed)
    }

    @Test
    fun `a messaging destination links to its telephony peer`() {
        // Given
        val messaging = AnnounceDetailTestFixtures.announce(peerName = "Harness Peer")
        val telephony =
            AnnounceDetailTestFixtures.announce(
                destinationHash = "linked_telephony_hash",
                peerName = "Harness Phone",
                aspect = "lxst.telephony",
            )
        var viewed: String? = null
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce = messaging,
                linkedAnnounces = listOf(telephony),
            ),
            onViewAnnounce = { viewed = it },
        )

        // When
        composeTestRule.onNodeWithText("View telephony destination").performScrollTo().performClick()

        // Then
        assertEquals("linked_telephony_hash", viewed)
    }

    @Test
    fun `browse site opens this node in the browser`() {
        // Given
        var browsed: String? = null
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Site",
                        nodeType = "NODE",
                        aspect = "nomadnetwork.node",
                    ),
            ),
            onBrowseNode = { browsed = it },
        )

        // When
        composeTestRule.onNodeWithText("Browse Site").performScrollTo().performClick()

        // Then
        assertEquals(AnnounceDetailTestFixtures.HASH, browsed)
    }

    @Test
    fun `auto-identify toggle persists the choice and tells the user`() {
        // Given - a NomadNet node that is not currently auto-identified
        val autoIdentifyViewModel = AnnounceDetailTestFixtures.autoIdentifyViewModel()
        renderScreen(
            AnnounceDetailTestFixtures.announceStreamViewModel(
                announce =
                    AnnounceDetailTestFixtures.announce(
                        peerName = "Harness Site",
                        nodeType = "NODE",
                        aspect = "nomadnetwork.node",
                    ),
            ),
            autoIdentifyViewModel = autoIdentifyViewModel,
        )

        // When - the card's switch is the only toggle on the screen
        val autoIdentifySwitch = composeTestRule.onAllNodes(isToggleable())[0]
        autoIdentifySwitch.performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Then - the write and the one-shot explanation, both required
        verify(exactly = 1) {
            autoIdentifyViewModel.setAutoIdentifyForNode(AnnounceDetailTestFixtures.HASH, true)
        }
        composeTestRule
            .onNodeWithText("Always identifying to this node")
            .assertIsDisplayed()
    }
}
