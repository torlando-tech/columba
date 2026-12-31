package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.repository.Announce
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.R
import network.columba.app.viewmodel.PeerSearchConnectedInterface
import network.columba.app.viewmodel.PeerSearchHashKind
import network.columba.app.viewmodel.PeerSearchQueryState
import network.columba.app.viewmodel.PeerSearchUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PeerSearchScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private sealed interface Callback {
        data object Back : Callback

        data object ScanQr : Callback

        data class QueryChanged(
            val query: String,
        ) : Callback

        data class PeerSelected(
            val announce: Announce,
        ) : Callback

        data class NetworkSearch(
            val hash: String,
        ) : Callback
    }

    @Test
    fun backArrow_firesOnBackClickOnceAndNothingElse() {
        val calls = renderAndRecord(PeerSearchUiState())
        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()
        assertCalls(listOf(Callback.Back), calls)
    }

    @Test
    fun qrAction_firesOnScanQrClickOnceAndNothingElse() {
        val calls = renderAndRecord(PeerSearchUiState())
        composeRule.onNodeWithContentDescription(resText(R.string.chats_qr_code)).performClick()
        assertCalls(listOf(Callback.ScanQr), calls)
    }

    @Test
    fun typing_firesOnQueryChangeWithExactText() {
        val calls = renderAndRecord(PeerSearchUiState())
        composeRule.onNode(hasSetTextAction()).performTextReplacement(TYPED_QUERY)
        assertCalls(listOf(Callback.QueryChanged(TYPED_QUERY)), calls)
    }

    @Test
    fun clearIcon_firesOnQueryChangeWithEmptyText() {
        val calls = renderAndRecord(PeerSearchUiState(query = TYPED_QUERY))
        composeRule.onNodeWithContentDescription(resText(R.string.search_app_bar_clear_search)).performClick()
        assertCalls(listOf(Callback.QueryChanged("")), calls)
    }

    @Test
    fun firstPreviewRow_selectsTheFirstRowNotTheSecond() {
        val calls = renderAndRecord(PeerSearchUiState(query = "peer", queryState = PeerSearchQueryState.NameMatches(listOf(firstPeer, secondPeer))))
        composeRule.onNodeWithText(firstPeer.peerName).performClick()
        assertCalls(listOf(Callback.PeerSelected(firstPeer)), calls)
    }

    @Test
    fun secondPreviewRow_selectsExactlyThatRow() {
        val calls = renderAndRecord(PeerSearchUiState(query = "peer", queryState = PeerSearchQueryState.NameMatches(listOf(firstPeer, secondPeer))))
        composeRule.onNodeWithText(secondPeer.peerName).performClick()
        assertCalls(listOf(Callback.PeerSelected(secondPeer)), calls)
    }

    @Test
    fun resolvedCard_startConversationFiresPeerSelectedWithExactAnnounce() {
        val calls =
            renderAndRecord(
                PeerSearchUiState(
                    query = firstPeer.destinationHash,
                    queryState = PeerSearchQueryState.HashResolved(PeerSearchHashKind.IDENTITY_HASH, firstPeer),
                ),
            )
        composeRule.onNodeWithText(resText(R.string.new_message_start_conversation)).performClick()
        assertCalls(listOf(Callback.PeerSelected(firstPeer)), calls)
    }

    @Test
    fun hashNotFound_searchNetworkFiresOnSearchNetworkWithHash() {
        val calls =
            renderAndRecord(
                PeerSearchUiState(
                    query = UNKNOWN_HASH,
                    queryState = PeerSearchQueryState.HashNotFound(UNKNOWN_HASH, networkSearched = false),
                ),
            )
        composeRule.onNodeWithText(resText(R.string.new_message_search_network)).performClick()
        assertCalls(listOf(Callback.NetworkSearch(UNKNOWN_HASH)), calls)
    }

    @Test
    fun networkFailed_tryAgainFiresOnSearchNetworkWithHash() {
        val calls =
            renderAndRecord(
                PeerSearchUiState(
                    query = UNKNOWN_HASH,
                    queryState = PeerSearchQueryState.NetworkRequestFailed(UNKNOWN_HASH, "Path request failed: no route"),
                ),
            )
        composeRule.onNodeWithText(resText(R.string.new_message_try_again)).performClick()
        assertCalls(listOf(Callback.NetworkSearch(UNKNOWN_HASH)), calls)
    }

    @Test
    fun idle_showsFieldAndHintWithoutRows() {
        renderAndRecord(PeerSearchUiState())
        composeRule.onNodeWithText(resText(R.string.new_message_field_placeholder)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_message_address_hint)).assertIsDisplayed()
        composeRule.onNodeWithText(firstPeer.peerName).assertDoesNotExist()
    }

    @Test
    fun emptyNameMatches_showsNoResultsStateAndClearActionFiresOnQueryChange() {
        val calls = renderAndRecord(PeerSearchUiState(query = "golden", queryState = PeerSearchQueryState.NameMatches(emptyList())))
        composeRule.onNodeWithText(resText(R.string.new_message_no_announces)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.search_no_results_clear)).performClick()
        assertCalls(listOf(Callback.QueryChanged("")), calls)
    }

    @Test
    fun idle_omitsReachabilityHelpAndConnectedInterfaces() {
        renderAndRecord(PeerSearchUiState(connectedInterfaces = CONNECTED_INTERFACES))
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL)).assertDoesNotExist()
    }

    @Test
    fun emptyNameMatches_showsReachabilityHelpAndConnectedInterfaces() {
        val calls =
            renderAndRecord(
                PeerSearchUiState(
                    query = "golden",
                    queryState = PeerSearchQueryState.NameMatches(emptyList()),
                    connectedInterfaces = CONNECTED_INTERFACES,
                ),
            )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL)).assertExists()
        assertCalls(emptyList(), calls)
    }

    @Test
    fun emptyNameMatches_withoutConnectedInterfaces_showsNoConnectedMessage() {
        renderAndRecord(
            PeerSearchUiState(
                query = "golden",
                queryState = PeerSearchQueryState.NameMatches(emptyList()),
                connectedInterfaces = emptyList(),
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_no_connected_interfaces)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_connected_interfaces_unavailable)).assertDoesNotExist()
    }

    @Test
    fun emptyNameMatches_withUnavailableConnectedInterfaces_showsUnavailableMessage() {
        renderAndRecord(
            PeerSearchUiState(
                query = "golden",
                queryState = PeerSearchQueryState.NameMatches(emptyList()),
                connectedInterfaces = null,
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_connected_interfaces_unavailable)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_no_connected_interfaces)).assertDoesNotExist()
    }

    @Test
    fun hashNotFound_showsReachabilityHelpAndConnectedInterfaces() {
        renderAndRecord(
            PeerSearchUiState(
                query = UNKNOWN_HASH,
                queryState = PeerSearchQueryState.HashNotFound(UNKNOWN_HASH, networkSearched = false),
                connectedInterfaces = listOf(PeerSearchConnectedInterface("Local", "AutoInterface")),
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertExists()
        composeRule
            .onNodeWithText(
                resText(R.string.new_message_connected_interfaces, "Local (AutoInterface)"),
            ).assertExists()
    }

    @Test
    fun networkFailed_showsReachabilityHelpAndNoConnectedMessage() {
        renderAndRecord(
            PeerSearchUiState(
                query = UNKNOWN_HASH,
                queryState = PeerSearchQueryState.NetworkRequestFailed(UNKNOWN_HASH, "Path request failed: no route"),
                connectedInterfaces = emptyList(),
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_no_connected_interfaces)).assertExists()
    }

    @Test
    fun nameMatchesWithRows_omitReachabilityHelpAndConnectedInterfaces() {
        renderAndRecord(
            PeerSearchUiState(
                query = "peer",
                queryState = PeerSearchQueryState.NameMatches(listOf(firstPeer)),
                connectedInterfaces = CONNECTED_INTERFACES,
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.new_message_connected_interfaces, CONNECTED_LABEL)).assertDoesNotExist()
    }

    @Test
    fun networkRequesting_showsProgressIndicatorAndSearchingText() {
        renderAndRecord(
            PeerSearchUiState(
                query = UNKNOWN_HASH,
                queryState = PeerSearchQueryState.NetworkRequesting,
            ),
        )
        composeRule.onNodeWithText(resText(R.string.new_message_searching_network)).assertIsDisplayed()
        composeRule.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.new_message_reachability_help)).assertDoesNotExist()
    }

    @Test
    fun idleMessageShortcutsAreAvailableOffline() {
        var shared = 0
        var contacts = 0
        val actions = MessageSearchActions({ contacts++ }, {}, { shared++ })
        val calls = renderAndRecord(PeerSearchUiState(), actions)
        composeRule.onNodeWithText(resText(R.string.first_chat_scan_qr)).performScrollTo().performClick()
        composeRule.onNodeWithText(resText(R.string.first_chat_share_address)).performScrollTo().performClick()
        composeRule.onNodeWithText(resText(R.string.contacts_tab_my_contacts_title)).performScrollTo().performClick()
        assertCalls(listOf(Callback.ScanQr), calls)
        assertTrue(shared == 1 && contacts == 1)
    }

    @Test
    fun messageNameMatchRequestsConfirmationBeforeNavigation() {
        val state = PeerSearchUiState("peer", PeerSearchQueryState.NameMatches(listOf(firstPeer)))
        val calls = renderAndRecord(state, MessageSearchActions({}, {}, null))
        composeRule.onNodeWithText(firstPeer.peerName).performClick()
        assertCalls(listOf(Callback.QueryChanged(firstPeer.destinationHash)), calls)
    }

    @Test
    fun resolvedMessageShowsFullAddressBeforeStartingConversation() {
        val state = PeerSearchUiState(firstPeer.destinationHash, PeerSearchQueryState.HashResolved(PeerSearchHashKind.DESTINATION_HASH, firstPeer))
        val calls = renderAndRecord(state, MessageSearchActions({}, {}, null))
        composeRule.onNode(hasText(firstPeer.destinationHash) and !hasSetTextAction()).performScrollTo().assertIsDisplayed()
        assertTrue(calls.isEmpty())
        composeRule.onNodeWithText(resText(R.string.new_message_start_conversation)).performScrollTo().performClick()
        assertCalls(listOf(Callback.PeerSelected(firstPeer)), calls)
    }

    @Test
    fun malformedAddressOffersCorrectionWithoutNetworkLookup() {
        val state = PeerSearchUiState("a".repeat(31), PeerSearchQueryState.NameMatches(emptyList()))
        val calls = renderAndRecord(state, MessageSearchActions({}, {}, null))
        composeRule.onNodeWithText(resText(R.string.new_message_invalid_address)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_search_network)).assertDoesNotExist()
        assertTrue(calls.isEmpty())
    }

    @Test
    fun timeoutKeepsAddressForExplicitRetryAndConnectionCheck() {
        var checks = 0
        val state = PeerSearchUiState(UNKNOWN_HASH, PeerSearchQueryState.HashNotFound(UNKNOWN_HASH, true, timedOut = true))
        val calls = renderAndRecord(state, MessageSearchActions({}, { checks++ }, null))
        composeRule.onNodeWithText(resText(R.string.new_message_timeout)).assertExists()
        composeRule.onNodeWithText(resText(R.string.new_message_check_connections)).performScrollTo().performClick()
        composeRule.onNodeWithText(resText(R.string.new_message_try_again)).performScrollTo().performClick()
        assertTrue(checks == 1)
        assertCalls(listOf(Callback.NetworkSearch(UNKNOWN_HASH)), calls)
    }

    private fun renderAndRecord(
        uiState: PeerSearchUiState,
        actions: MessageSearchActions? = null,
    ): MutableList<Callback> {
        val calls = mutableListOf<Callback>()
        composeRule.setContent {
            MaterialTheme {
                PeerSearchScreen(
                    uiState = uiState,
                    messageActions = actions,
                    strings = PEER_SEARCH_MESSAGE_STRINGS,
                    onBackClick = { calls += Callback.Back },
                    onQueryChange = { calls += Callback.QueryChanged(it) },
                    onPeerSelected = { calls += Callback.PeerSelected(it) },
                    onSearchNetwork = { calls += Callback.NetworkSearch(it) },
                    onScanQrClick = { calls += Callback.ScanQr },
                )
            }
        }
        composeRule.waitForIdle()
        return calls
    }

    private fun assertCalls(
        expected: List<Callback>,
        calls: List<Callback>,
    ) {
        assertTrue("expected the callbacks $expected, got $calls", calls == expected)
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, *args)

    private companion object {
        const val TYPED_QUERY = "golden"
        const val UNKNOWN_HASH = "ffffffffffffffffffffffffffffffff"
        const val CONNECTED_LABEL =
            "Local (AutoInterface), Pixel (AndroidBLEInterface), Radio (ColumbaRNodeInterface), " +
                "Home (TCPClientInterface), Core (BackboneInterface)"

        val CONNECTED_INTERFACES =
            listOf(
                PeerSearchConnectedInterface("Local", "AutoInterface"),
                PeerSearchConnectedInterface("Pixel", "AndroidBLEInterface"),
                PeerSearchConnectedInterface("Radio", "ColumbaRNodeInterface"),
                PeerSearchConnectedInterface("Home", "TCPClientInterface"),
                PeerSearchConnectedInterface("Core", "BackboneInterface"),
            )

        val firstPeer =
            Announce(
                destinationHash = "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                peerName = "Relay Alpha",
                publicKey = ByteArray(16),
                appData = null,
                hops = 2,
                lastSeenTimestamp = 1_700_000_000_000L,
                nodeType = "PEER",
            )

        val secondPeer =
            Announce(
                destinationHash = "0f1e2d3c4b5a69788796a5b4c3d2e1f0",
                peerName = "GoldenBbsNode",
                publicKey = ByteArray(16),
                appData = null,
                hops = 3,
                lastSeenTimestamp = 1_700_000_001_000L,
                nodeType = "PEER",
            )
    }
}
