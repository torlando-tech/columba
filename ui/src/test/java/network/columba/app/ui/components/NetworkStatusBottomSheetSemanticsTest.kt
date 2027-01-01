package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.screens.settings.cards.assertSemanticsSnapshot
import network.columba.app.viewmodel.InterfaceManagementState
import network.columba.app.viewmodel.NetworkReadiness
import network.columba.app.viewmodel.NetworkStatusUiState
import network.columba.app.viewmodel.OfflineMessagesStatus
import network.columba.app.viewmodel.RelaySelection
import network.columba.app.viewmodel.TransportInterfaceInfo
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Layer-A accessibility-tree coverage for [NetworkStatusBottomSheet]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalMaterial3Api::class)
class NetworkStatusBottomSheetSemanticsTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(composeRule)

    @Test
    fun networkStatusSheet_recordsRelayAndConnectionTree() {
        composeRule.setContent {
            MaterialTheme {
                NetworkStatusBottomSheet(
                    state =
                        NetworkStatusUiState(
                            readiness = NetworkReadiness.READY,
                            relayName = "Relay One",
                            relaySelection = RelaySelection.AUTOMATIC,
                            autoRetrieveEnabled = true,
                            autoSelectEnabled = true,
                            retrievalIntervalSeconds = 60,
                            status = OfflineMessagesStatus.SUCCESS,
                        ),
                    interfaceState =
                        InterfaceManagementState(
                            interfaces =
                                listOf(
                                    InterfaceEntity(
                                        name = "Home TCP",
                                        type = "TCPClient",
                                        enabled = true,
                                        configJson = "{}",
                                    ),
                                ),
                            isLoading = false,
                            interfaceOnlineStatus = mapOf("Home TCP" to true),
                            transportInterfaces =
                                listOf(
                                    TransportInterfaceInfo(
                                        name = "Home TCP",
                                        type = "TCPClientInterface",
                                        isOnline = true,
                                        canSend = true,
                                        parentName = null,
                                        rxBytes = 10,
                                        txBytes = 20,
                                    ),
                                ),
                        ),
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()
        val tree = composeRule.snapshotAllWindows()

        assertSemanticsSnapshot(
            name = "NetworkStatusBottomSheet",
            state = "ready relay with one connected TCP client",
            tree = tree,
        )
        assertTrue("relay missing from the accessibility tree:\n$tree", tree.contains("Relay: Relay One"))
        assertTrue("connection missing from the accessibility tree:\n$tree", tree.contains("Home TCP"))
    }
}
