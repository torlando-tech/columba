package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.service.SyncProgress
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.R
import network.columba.app.viewmodel.InterfaceManagementState
import network.columba.app.viewmodel.NetworkReadiness
import network.columba.app.viewmodel.NetworkStatusUiState
import network.columba.app.viewmodel.OfflineMessagesStatus
import network.columba.app.viewmodel.RelayFailure
import network.columba.app.viewmodel.RelaySelection
import network.columba.app.viewmodel.TransportInterfaceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetworkStatusBottomSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `sheet opens with connections offline messages and retrieval details`() {
        render(
            state = networkState(retrievalIntervalSeconds = 60),
            interfaceState =
                InterfaceManagementState(
                    interfaces =
                        listOf(
                            entity("Home TCP", "TCPClient"),
                            entity("Disabled BLE", "AndroidBLE", enabled = false),
                        ),
                    isLoading = false,
                    interfaceOnlineStatus =
                        mapOf(
                            "Home TCP" to true,
                            "Disabled BLE" to true,
                        ),
                    transportInterfaces =
                        listOf(
                            transport(
                                name = "Home TCP",
                                type = "TCPClientInterface",
                                online = true,
                                rxBytes = 10,
                                txBytes = 20,
                            ),
                            transport(
                                name = "Shared instance",
                                type = "LocalServerInterface",
                                online = true,
                                rxBytes = 1,
                            ),
                        ),
                ),
        )

        composeRule.onNodeWithText(string(R.string.network_status_title)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Relay: Relay One").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_connections)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Home TCP").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Shared instance").scrollableAssertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.network_status_connected)).assertCountEquals(2)
        composeRule.onNodeWithText("Disabled BLE").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_connection_disabled)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_offline_messages)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_offline_success)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Every 1 minute").scrollableAssertIsDisplayed()
    }

    @Test
    fun `sheet actions invoke only their own callbacks`() {
        var checkNow = 0
        var manageInterfaces = 0
        var manageRelays = 0
        var diagnostics = 0
        var dismissed = false
        render(
            onCheckNow = { checkNow++ },
            onManageInterfaces = { manageInterfaces++ },
            onManageRelays = { manageRelays++ },
            onConnectionDiagnostics = { diagnostics++ },
            onDismiss = { dismissed = true },
        )

        composeRule
            .onNodeWithText(string(R.string.network_status_check_now))
            .performScrollTo()
            .performClick()
        assertEquals(1, checkNow)
        composeRule
            .onNodeWithText(string(R.string.network_status_manage_connections))
            .performScrollTo()
            .performClick()
        assertEquals(1, manageInterfaces)
        composeRule
            .onNodeWithText(string(R.string.network_status_manage_relays))
            .performScrollTo()
            .performClick()
        assertEquals(1, manageRelays)
        composeRule
            .onNodeWithText(string(R.string.network_status_connection_diagnostics))
            .performScrollTo()
            .performClick()
        assertEquals(1, diagnostics)
        composeRule
            .onNodeWithContentDescription(string(R.string.network_status_close))
            .assertHasClickAction()
            .performScrollTo()
            .performClick()
        assertTrue("Close must invoke onDismiss", dismissed)
    }

    @Test
    fun `live interface status stays unknown until readiness is ready`() {
        render(
            state = networkState(readiness = NetworkReadiness.CONNECTING),
            interfaceState =
                InterfaceManagementState(
                    interfaces =
                        listOf(
                            entity("Home TCP", "TCPClient"),
                            entity("Disabled BLE", "AndroidBLE", enabled = false),
                        ),
                    isLoading = false,
                    interfaceOnlineStatus = mapOf("Home TCP" to true),
                    transportInterfaces =
                        listOf(
                            transport(
                                name = "Home TCP",
                                type = "TCPClientInterface",
                                online = true,
                                rxBytes = 10,
                            ),
                        ),
                ),
        )

        composeRule.onNodeWithText(string(R.string.network_status_connection_unknown)).scrollableAssertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.network_status_connected)).assertCountEquals(0)
        composeRule.onNodeWithText(string(R.string.network_status_connection_disabled)).scrollableAssertIsDisplayed()
    }

    @Test
    fun `mixed transports distinguish listening disconnected and missing activity`() {
        render(
            interfaceState =
                InterfaceManagementState(
                    interfaces =
                        listOf(
                            entity("TCP Server", "TCPServer"),
                            entity("Remote TCP", "TCPClient"),
                            entity("Local discovery", "AutoInterface"),
                        ),
                    isLoading = false,
                    interfaceOnlineStatus =
                        mapOf(
                            "TCP Server" to true,
                            "Remote TCP" to false,
                            "Local discovery" to true,
                        ),
                    transportInterfaces =
                        listOf(
                            transport(
                                name = "TCP Server",
                                type = "TCPServerInterface",
                                online = true,
                                canSend = false,
                            ),
                            transport(
                                name = "Remote TCP",
                                type = "TCPClientInterface",
                                online = false,
                                canSend = false,
                            ),
                            transport(
                                name = "Local discovery",
                                type = "AutoInterface",
                                online = true,
                                canSend = true,
                            ),
                        ),
                ),
        )

        composeRule.onNodeWithText("TCP Server").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_listening_no_peers)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Remote TCP").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_tcp_disconnected)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText("Local discovery").scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_online)).scrollableAssertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.network_status_no_activity)).assertCountEquals(2)
    }

    @Test
    fun `online tcp client with unknown send state stays connected`() {
        render(
            interfaceState =
                InterfaceManagementState(
                    interfaces = listOf(entity("Remote TCP", "TCPClient")),
                    isLoading = false,
                    interfaceOnlineStatus = mapOf("Remote TCP" to true),
                    transportInterfaces =
                        listOf(
                            transport(
                                name = "Remote TCP",
                                type = "TCPClientInterface",
                                online = true,
                                canSend = null,
                                rxBytes = 10,
                            ),
                        ),
                ),
        )

        composeRule.onNodeWithText("Remote TCP").scrollableAssertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.network_status_connected))
            .scrollableAssertIsDisplayed()
        composeRule
            .onAllNodesWithText(string(R.string.network_status_tcp_disconnected))
            .assertCountEquals(0)
    }

    @Test
    fun `online tcp client that cannot send is disconnected not listening`() {
        render(
            interfaceState =
                InterfaceManagementState(
                    interfaces = listOf(entity("No path TCP", "TCPClient")),
                    isLoading = false,
                    interfaceOnlineStatus = mapOf("No path TCP" to true),
                    transportInterfaces =
                        listOf(
                            transport(
                                name = "No path TCP",
                                type = "TCPClientInterface",
                                online = true,
                                canSend = false,
                            ),
                        ),
                ),
        )

        composeRule.onNodeWithText("No path TCP").scrollableAssertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.network_status_tcp_disconnected))
            .scrollableAssertIsDisplayed()
        composeRule
            .onAllNodesWithText(string(R.string.network_status_listening_no_peers))
            .assertCountEquals(0)
    }

    @Test
    fun `active check overrides cooldown and hides next check`() {
        render(
            state =
                networkState(
                    status = OfflineMessagesStatus.CHECKING,
                    coolingDown = true,
                    nextCheckAtMs = 4_000_000_000_000L,
                ),
        )
        composeRule.onNodeWithText(string(R.string.network_status_offline_checking)).scrollableAssertIsDisplayed()
        composeRule.onAllNodesWithText(string(R.string.network_status_offline_cooldown)).assertCountEquals(0)
        composeRule.onAllNodesWithText(string(R.string.network_status_next_check)).assertCountEquals(0)
    }

    @Test
    fun `manage connections can be disabled for a shared instance`() {
        render(manageInterfacesEnabled = false)

        composeRule
            .onNodeWithText(string(R.string.network_status_manage_connections))
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun `cooldown preserves known failure explanation`() {
        render(
            state =
                networkState(
                    status = OfflineMessagesStatus.COOLDOWN,
                    failure = RelayFailure.NO_PATH,
                    coolingDown = true,
                    autoRetrieveEnabled = true,
                ),
        )

        composeRule.onNodeWithText(string(R.string.network_status_failure_no_path)).scrollableAssertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.network_status_failure_no_path_detail))
            .scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_offline_cooldown)).scrollableAssertIsDisplayed()
        composeRule
            .onNodeWithText(string(R.string.network_status_offline_cooldown_detail))
            .scrollableAssertIsDisplayed()
    }

    @Test
    fun `cooldown does not promise automatic retry when retrieval is disabled`() {
        render(
            state =
                networkState(
                    status = OfflineMessagesStatus.COOLDOWN,
                    coolingDown = true,
                    autoRetrieveEnabled = false,
                    nextCheckAtMs = 4_000_000_000_000L,
                ),
        )

        composeRule.onAllNodesWithText(string(R.string.network_status_offline_cooldown_detail)).assertCountEquals(0)
        composeRule.onAllNodesWithText(string(R.string.network_status_next_check)).assertCountEquals(0)
        composeRule.onNodeWithText(string(R.string.network_status_offline_disabled)).scrollableAssertIsDisplayed()
    }

    @Test
    fun `cooldown has a retry explanation and next-check detail`() {
        render(
            state =
                networkState(
                    status = OfflineMessagesStatus.COOLDOWN,
                    coolingDown = true,
                    nextCheckAtMs = 4_000_000_000_000L,
                ),
        )
        composeRule.onNodeWithText(string(R.string.network_status_offline_cooldown)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_next_check)).scrollableAssertIsDisplayed()
    }

    @Test
    fun `disabled automatic retrieval is explained`() {
        render(
            state =
                networkState(
                    status = OfflineMessagesStatus.UNKNOWN,
                    autoRetrieveEnabled = false,
                ),
        )
        composeRule.onNodeWithText(string(R.string.network_status_offline_disabled)).scrollableAssertIsDisplayed()
        composeRule.onNodeWithText(string(R.string.network_status_setting_disabled)).scrollableAssertIsDisplayed()
    }

    private fun SemanticsNodeInteraction.scrollableAssertIsDisplayed() {
        performScrollTo()
        assertIsDisplayed()
    }

    @Suppress("LongParameterList")
    @OptIn(ExperimentalMaterial3Api::class)
    private fun render(
        state: NetworkStatusUiState = networkState(),
        interfaceState: InterfaceManagementState = InterfaceManagementState(isLoading = false),
        manageInterfacesEnabled: Boolean = true,
        onDismiss: () -> Unit = {},
        onCheckNow: () -> Unit = {},
        onManageInterfaces: () -> Unit = {},
        onManageRelays: () -> Unit = {},
        onConnectionDiagnostics: () -> Unit = {},
    ) {
        composeRule.setContent {
            MaterialTheme {
                NetworkStatusBottomSheet(
                    state = state,
                    interfaceState = interfaceState,
                    manageInterfacesEnabled = manageInterfacesEnabled,
                    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                    onDismiss = onDismiss,
                    onCheckNow = onCheckNow,
                    onManageInterfaces = onManageInterfaces,
                    onManageRelays = onManageRelays,
                    onConnectionDiagnostics = onConnectionDiagnostics,
                )
            }
        }
    }

    @Suppress("LongParameterList") // Mirrors the NetworkStatusUiState contract.
    private fun networkState(
        readiness: NetworkReadiness = NetworkReadiness.READY,
        relayName: String? = "Relay One",
        relaySelection: RelaySelection = RelaySelection.AUTOMATIC,
        syncProgress: SyncProgress = SyncProgress.Idle,
        autoRetrieveEnabled: Boolean? = true,
        autoSelectEnabled: Boolean? = true,
        retrievalIntervalSeconds: Int? = null,
        lastAttemptAtMs: Long? = null,
        lastConfirmedAtMs: Long? = null,
        nextCheckAtMs: Long? = null,
        status: OfflineMessagesStatus = OfflineMessagesStatus.SUCCESS,
        failure: RelayFailure = RelayFailure.NONE,
        coolingDown: Boolean = false,
    ): NetworkStatusUiState =
        NetworkStatusUiState(
            readiness = readiness,
            relayName = relayName,
            relaySelection = relaySelection,
            syncProgress = syncProgress,
            autoRetrieveEnabled = autoRetrieveEnabled,
            autoSelectEnabled = autoSelectEnabled,
            retrievalIntervalSeconds = retrievalIntervalSeconds,
            lastAttemptAtMs = lastAttemptAtMs,
            lastConfirmedAtMs = lastConfirmedAtMs,
            nextCheckAtMs = nextCheckAtMs,
            status = status,
            failure = failure,
            coolingDown = coolingDown,
        )

    private fun entity(
        name: String,
        type: String,
        enabled: Boolean = true,
    ): InterfaceEntity =
        InterfaceEntity(
            name = name,
            type = type,
            enabled = enabled,
            configJson = "{}",
        )

    @Suppress("LongParameterList") // Mirrors the TransportInterfaceInfo contract.
    private fun transport(
        name: String,
        type: String,
        online: Boolean,
        canSend: Boolean? = online,
        rxBytes: Long = 0,
        txBytes: Long = 0,
        parentName: String? = null,
        statusReason: String? = null,
    ): TransportInterfaceInfo =
        TransportInterfaceInfo(
            name = name,
            type = type,
            isOnline = online,
            canSend = canSend,
            parentName = parentName,
            rxBytes = rxBytes,
            txBytes = txBytes,
            statusReason = statusReason,
        )

    private fun string(resId: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(resId)
}
