package network.columba.app.ui.screens

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.BleConnectionInfo
import network.columba.app.data.model.ConnectionType
import network.columba.app.test.IdentityScreenTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.BleConnectionsViewModel
import network.columba.app.viewmodel.DebugInfo
import network.columba.app.viewmodel.DebugViewModel
import network.columba.app.viewmodel.InterfaceInfo
import network.columba.app.viewmodel.SettingsState
import network.columba.app.viewmodel.TestAnnounceResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config


/**
 * Layer B of the UI extraction harness for [IdentityScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): every callback of the screen and of
 * the cards it wires, plus the guarded branches - asserted through the screen, not through
 * components mounted standalone.
 *
 * [IdentityScreen] is the single place where the debug view-models' actions are wired to
 * taps: Shutdown goes through a confirm dialog before `shutdownService()`, an RNode row
 * resolves its database id via `findInterfaceIdByName` before it may navigate (a null id must
 * swallow the tap, not navigate to stats of the wrong interface), and the service controls
 * are disabled by remote state (shared Sideband instance) rather than by anything local.
 * No component test can see any of that.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xhdpi", application = Application::class)
class IdentityScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun identityScreen_backNavigationIconInvokesOnBackClick() {
        var back = false
        render(onBackClick = { back = true })

        composeTestRule.onNodeWithContentDescription("Back").performClick()

        org.junit.Assert.assertTrue("the top-bar back button must invoke onBackClick", back)
    }

    @Test
    fun identityScreen_shutdown_goesThroughConfirmDialogBeforeStoppingService() {
        val viewModel = render()

        composeTestRule.onNodeWithText("Shutdown").performClick()
        composeTestRule.onNodeWithText("Shutdown Service?").assertIsDisplayed()

        // The dialog's confirm button is the card action's own label, not "Yes"; the dialog
        // copies the string, and its node is the second match (rendered after the screen).
        composeTestRule.onAllNodesWithText("Shutdown")[1].performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { viewModel.shutdownService() }
        composeTestRule.onNodeWithText("Shutdown Service?").assertDoesNotExist()
    }

    @Test
    fun identityScreen_shutdownCancel_keepsServiceRunning() {
        val viewModel = render()

        composeTestRule.onNodeWithText("Shutdown").performClick()
        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 0) { viewModel.shutdownService() }
        composeTestRule.onNodeWithText("Shutdown Service?").assertDoesNotExist()
    }

    @Test
    fun identityScreen_restart_invokesRestartWithoutDialog() {
        val viewModel = render()

        composeTestRule.onNodeWithText("Restart").performClick()
        composeTestRule.waitForIdle()

        // Restart applies immediately: unlike shutdown, no dialog may cover the screen.
        composeTestRule.onNodeWithText("Shutdown Service?").assertDoesNotExist()
        verify(exactly = 1) { viewModel.restartService() }
    }

    @Test
    fun identityScreen_onlineSharedInstance_disablesServiceControls() {
        render(sharedReticulum = true)

        // The screen must explain the remote owner, and the destructive button must be dead.
        composeTestRule
            .onNodeWithText("Service control is disabled while using a shared Reticulum instance", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Shutdown").assertIsNotEnabled()
    }

    @Test
    fun identityScreen_notRestarting_showsNoReconnectBanner() {
        render(isRestarting = false)

        composeTestRule.onNodeWithText("Restarting Reticulum service\u2026").assertDoesNotExist()
    }

    @Test
    fun identityScreen_restarting_showsServiceReconnectBanner() {
        render(isRestarting = true)

        val banner = composeTestRule.onNodeWithText("Restarting Reticulum service\u2026")
        banner.performScrollTo()
        banner.assertIsDisplayed()
    }

    @Test
    fun identityScreen_sendTestAnnounce_invokesCreateTestAnnounce() {
        val viewModel = render()

        composeTestRule.onNodeWithText("Send Test Announce").performClick()

        // The trigger must survive the click: no navigation, no dialog.
        composeTestRule.onNodeWithText("Send Test Announce").assertIsDisplayed()
        verify(exactly = 1) { viewModel.createTestAnnounce() }
    }

    @Test
    fun identityScreen_announceResult_dismissClearsIt() {
        val viewModel = render(testResult = TestAnnounceResult(success = true, hexHash = "abcd1234"))

        composeTestRule.onNodeWithText("Test announce sent!").assertIsDisplayed()
        val receipt = composeTestRule.onNodeWithText("Hash: abcd1234")
        receipt.performScrollTo()
        receipt.assertIsDisplayed()

        val dismiss = composeTestRule.onNodeWithText("Dismiss")
        dismiss.performScrollTo()
        dismiss.performClick()

        verify(exactly = 1) { viewModel.clearTestResult() }
    }

    @Test
    fun identityScreen_failedAnnounceResult_showsReasonAndDismissClearsIt() {
        val viewModel = render(testResult = TestAnnounceResult(success = false, error = "no route"))

        composeTestRule.onNodeWithText("Error sending announce").assertIsDisplayed()
        val reason = composeTestRule.onNodeWithText("no route")
        reason.performScrollTo()
        reason.assertIsDisplayed()

        val dismiss = composeTestRule.onNodeWithText("Dismiss")
        dismiss.performScrollTo()
        dismiss.performClick()

        verify(exactly = 1) { viewModel.clearTestResult() }
    }

    @Test
    fun identityScreen_rnodeRow_resolvesIdAndNavigatesToStats() {
        var navigatedId: Long? = null
        val viewModel =
            render(
                debugInfo =
                    DebugInfo(
                        isLoading = false,
                        initialized = true,
                        interfaces = listOf(InterfaceInfo(name = "RNode LoRa", type = "ColumbaRNodeInterface", online = true)),
                    ),
                onNavigateToInterfaceStats = { navigatedId = it },
            )

        composeTestRule.onNodeWithText("RNode LoRa").performClick()
        composeTestRule.waitForIdle()

        coVerify(exactly = 1) { viewModel.findInterfaceIdByName("RNode LoRa") }
        assertEquals("stats must open for the interface id the view-model resolved", 42L, navigatedId)
    }

    @Test
    fun identityScreen_rnodeRowWithUnknownId_doesNotNavigate() {
        var navigated = false
        val viewModel =
            render(
                debugInfo =
                    DebugInfo(
                        isLoading = false,
                        initialized = true,
                        interfaces = listOf(InterfaceInfo(name = "RNode LoRa", type = "ColumbaRNodeInterface", online = true)),
                    ),
                onNavigateToInterfaceStats = { navigated = true },
            )
        coEvery { viewModel.findInterfaceIdByName("RNode LoRa") } returns null

        composeTestRule.onNodeWithText("RNode LoRa").performClick()
        composeTestRule.waitForIdle()

        org.junit.Assert.assertFalse("an unresolved id must not navigate to stats", navigated)
    }

    @Test
    fun identityScreen_offlineInterfaceRow_opensOfflineDialogAndOkClosesIt() {
        render(
            debugInfo =
                DebugInfo(
                    isLoading = false,
                    initialized = true,
                    interfaces = listOf(InterfaceInfo(name = "TCP Client", type = "TCPClientInterface", online = false)),
                ),
        )

        composeTestRule.onNodeWithText("TCP Client").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Interface Offline").assertIsDisplayed()
        composeTestRule.onNodeWithText("This interface is currently offline and not passing traffic.").assertIsDisplayed()

        composeTestRule.onNodeWithText("OK").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Interface Offline").assertDoesNotExist()
    }

    @Test
    fun identityScreen_failedInterfaceRow_showsErrorCauseInDialog() {
        render(
            debugInfo =
                DebugInfo(
                    isLoading = false,
                    initialized = true,
                    interfaces = listOf(InterfaceInfo(name = "Serial Port", type = "SerialInterface", online = false, error = "EACCES")),
                ),
        )

        composeTestRule.onNodeWithText("Serial Port").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("EACCES").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Another Reticulum app may be using this interface", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun identityScreen_manageInterfacesIcon_invokesManagementNavigation() {
        var managed = false
        render(
            debugInfo = DebugInfo(isLoading = false, initialized = true),
            onNavigateToInterfaceManagement = { managed = true },
        )

        composeTestRule.onNodeWithContentDescription("Manage interfaces").performClick()

        org.junit.Assert.assertTrue("the gear must open interface management", managed)
    }

    @Test
    fun identityScreen_bleConnectionsPresent_viewDetailsNavigatesToBleStatus() {
        var details = false
        render(
            onNavigateToBleStatus = { details = true },
            bleUiState =
                BleConnectionsUiState.Success(
                    connections =
                        listOf(
                            BleConnectionInfo(
                                identityHash = "aa11",
                                peerName = "Peer One",
                                currentMac = "AA:BB:CC:DD:EE:FF",
                                connectionType = ConnectionType.CENTRAL,
                                rssi = -55,
                                mtu = 251,
                                connectedAt = 0L,
                                firstSeen = 0L,
                                lastSeen = 0L,
                                bytesReceived = 0L,
                                bytesSent = 0L,
                                packetsReceived = 0L,
                                packetsSent = 0L,
                                successRate = 1.0,
                            ),
                        ),
                    totalConnections = 1,
                    centralConnections = 1,
                    peripheralConnections = 0,
                ),
        )

        composeTestRule.onNodeWithText("View Details").performClick()

        org.junit.Assert.assertTrue("View details must route to the BLE status screen", details)
    }

    @Test
    fun identityScreen_blePermissionsRequired_showsPromptWithoutBluetoothActions() {
        render(bleUiState = BleConnectionsUiState.PermissionsRequired)

        composeTestRule.onNodeWithText("Bluetooth permissions required").assertIsDisplayed()
        composeTestRule.onNodeWithText("Turn ON").assertDoesNotExist()
        composeTestRule.onNodeWithText("Bluetooth Settings").assertDoesNotExist()
    }

    @Test
    fun identityScreen_bluetoothDisabled_turnOnRequestsEnableIntentAndNotSettings() {
        grantBluetoothPermissions()
        val bleViewModel =
            createMockBleViewModel(BleConnectionsUiState.BluetoothDisabled).apply {
                every { getEnableBluetoothIntent() } returns Intent("test:enable-bluetooth")
                every { getBluetoothSettingsIntent() } returns Intent("test:bluetooth-settings")
            }
        render(bleUiState = BleConnectionsUiState.BluetoothDisabled, bleViewModel = bleViewModel)

        composeTestRule.onNodeWithText("Bluetooth is turned off").assertIsDisplayed()
        composeTestRule.onNodeWithText("Turn ON").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { bleViewModel.getEnableBluetoothIntent() }
        verify(exactly = 0) { bleViewModel.getBluetoothSettingsIntent() }
    }

    @Test
    fun identityScreen_emptyConnectionsList_bluetoothSettingsRequestsSettingsIntentAndNotEnable() {
        grantBluetoothPermissions()
        val bleViewModel =
            createMockBleViewModel(
                BleConnectionsUiState.Success(
                    connections = emptyList(),
                    totalConnections = 0,
                    centralConnections = 0,
                    peripheralConnections = 0,
                ),
            ).apply {
                every { getEnableBluetoothIntent() } returns Intent("test:enable-bluetooth")
                every { getBluetoothSettingsIntent() } returns Intent("test:bluetooth-settings")
            }
        render(bleViewModel = bleViewModel)

        // Only the empty-connection branch offers the settings shortcut, so pin the state first.
        composeTestRule.onNodeWithText("No active BLE connections").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluetooth Settings").performClick()
        composeTestRule.waitForIdle()

        verify(exactly = 1) { bleViewModel.getBluetoothSettingsIntent() }
        verify(exactly = 0) { bleViewModel.getEnableBluetoothIntent() }
    }

    /** The controller re-checks live permissions before every Bluetooth action. */
    private fun grantBluetoothPermissions() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
            )
    }

    // ========== Helpers ==========

    // Named defaults for every screen input: the point of this fixture is to make the
    // state matrix of the screen explicit at each call site.
    @Suppress("LongParameterList")
    private fun render(
        onBackClick: () -> Unit = {},
        debugInfo: DebugInfo = DebugInfo(isLoading = false, initialized = true),
        testResult: TestAnnounceResult? = null,
        isRestarting: Boolean = false,
        sharedReticulum: Boolean = false,
        bleUiState: BleConnectionsUiState =
            BleConnectionsUiState.Success(
                connections = emptyList(),
                totalConnections = 0,
                centralConnections = 0,
                peripheralConnections = 0,
            ),
        onNavigateToBleStatus: () -> Unit = {},
        onNavigateToInterfaceStats: (Long) -> Unit = {},
        onNavigateToInterfaceManagement: () -> Unit = {},
        bleViewModel: BleConnectionsViewModel? = null,
    ): DebugViewModel {
        val viewModel = createMockDebugViewModel(debugInfo, testResult, isRestarting)
        val settingsViewModel = IdentityScreenTestFixtures.settingsViewModel()
        if (sharedReticulum) {
            every { settingsViewModel.state } returns
                MutableStateFlow(SettingsState(isSharedInstance = true, sharedInstanceOnline = true))
        }
        composeTestRule.setContent {
            IdentityScreen(
                onBackClick = onBackClick,
                settingsViewModel = settingsViewModel,
                viewModel = viewModel,
                bleConnectionsViewModel = bleViewModel ?: createMockBleViewModel(bleUiState),
                onNavigateToBleStatus = onNavigateToBleStatus,
                onNavigateToInterfaceStats = onNavigateToInterfaceStats,
                onNavigateToInterfaceManagement = onNavigateToInterfaceManagement,
            )
        }
        composeTestRule.waitForIdle()
        return viewModel
    }

    private fun createMockDebugViewModel(
        debugInfo: DebugInfo,
        testResult: TestAnnounceResult?,
        isRestarting: Boolean,
    ): DebugViewModel {
        val viewModel = mockk<DebugViewModel>()
        every { viewModel.debugInfo } returns MutableStateFlow(debugInfo)
        every { viewModel.networkStatus } returns MutableStateFlow("Unknown")
        every { viewModel.testAnnounceResult } returns MutableStateFlow(testResult)
        every { viewModel.isRestarting } returns MutableStateFlow(isRestarting)
        coEvery { viewModel.findInterfaceIdByName(any()) } returns 42L
        every { viewModel.refreshDebugInfo() } just Runs
        every { viewModel.shutdownService() } just Runs
        every { viewModel.restartService() } just Runs
        every { viewModel.createTestAnnounce() } just Runs
        every { viewModel.clearTestResult() } just Runs
        return viewModel
    }

    private fun createMockBleViewModel(uiState: BleConnectionsUiState): BleConnectionsViewModel {
        val viewModel = mockk<BleConnectionsViewModel>()
        every { viewModel.uiState } returns MutableStateFlow(uiState)
        return viewModel
    }
}
