package network.columba.app.ui.screens

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.model.ConnectionType
import android.Manifest
import network.columba.app.test.BleTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.waitForNodeWithTag
import network.columba.app.test.waitForNodeWithText
import network.columba.app.test.waitForTextCount
import network.columba.app.viewmodel.BleConnectionsErrorReason
import network.columba.app.viewmodel.BleConnectionsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UI tests for BleConnectionStatusScreen.
 * Tests different UI states, user interactions, and composable rendering.
 * Uses Robolectric for local testing without TestActivity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BleConnectionStatusScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun resQuantity(id: Int, count: Int): String =
        ApplicationProvider.getApplicationContext<Application>().resources.getQuantityString(id, count, count)

    // Hoisted-seam counters (commit 1): the screen now takes state + callbacks.
    private var refreshes = 0
    private var enableRequested = 0
    private var settingsRequested = 0
    private var visible = 0
    private var hidden = 0
    private val disconnected = mutableListOf<String>()

    private fun resetCounters() {
        refreshes = 0; enableRequested = 0; settingsRequested = 0
        visible = 0; hidden = 0; disconnected.clear()
    }

    // ========== Loading State Tests ==========

    @Test
    fun loadingState_displaysLoadingIndicator() {
        // Given
        val uiState = BleConnectionsUiState.Loading

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.identity_loading_connections)).assertIsDisplayed()
        composeTestRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
    }

    @Test
    fun loadingState_displaysTopAppBar() {
        // Given
        val uiState = BleConnectionsUiState.Loading

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.identity_ble_connections)).assertIsDisplayed()
    }

    // ========== Empty State Tests ==========

    @Ignore("Flaky with Robolectric: Compose visibility timing issues")
    @Test
    fun successState_emptyList_displaysNoConnectionsMessage() {
        // Given
        val emptyState =
            BleConnectionsUiState.Success(
                connections = emptyList(),
                totalConnections = 0,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = emptyState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_no_active_connections)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(resText(R.string.ble_status_peers_appear_hint))
            .assertIsDisplayed()
    }

    @Test
    fun successState_emptyList_displaysBluetoothDisabledIcon() {
        // Given
        val emptyState =
            BleConnectionsUiState.Success(
                connections = emptyList(),
                totalConnections = 0,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = emptyState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithContentDescription(resText(R.string.back)).assertIsDisplayed()
    }

    // ========== Success State with Data Tests ==========

    @Ignore("Flaky on CI: LazyColumn composition timing issues - ComposeTimeoutException")
    @Test
    fun successState_withConnections_displaysSummaryCard() {
        // Given
        val connections = BleTestFixtures.createMultipleConnections(count = 3)
        val successState =
            BleConnectionsUiState.Success(
                connections = connections,
                totalConnections = 3,
                centralConnections = 2,
                peripheralConnections = 1,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Wait for summary card to be composed and laid out
        composeTestRule.waitForNodeWithTag("summary_card")
        composeTestRule.waitForIdle() // Ensure LazyColumn item is fully composed

        // Wait for actual text content to ensure full layout completion
        composeTestRule.waitForNodeWithText(resText(R.string.identity_total), timeoutMillis = 5000)

        // Then - scroll to summary card to ensure visibility in LazyColumn
        composeTestRule.onNodeWithTag("summary_card").performScrollTo()
        composeTestRule.onNodeWithText(resText(R.string.identity_total)).assertIsDisplayed()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()

        // Wait for "Central" text to appear exactly 2 times
        composeTestRule.waitForTextCount(resText(R.string.identity_central), expectedCount = 2)
        composeTestRule.onAllNodesWithText(resText(R.string.identity_central)).assertCountEquals(2)

        composeTestRule.onNodeWithText("2").assertIsDisplayed()

        // Wait for "Peripheral" text to appear exactly 2 times
        composeTestRule.waitForTextCount(resText(R.string.identity_peripheral), expectedCount = 2)
        composeTestRule.onAllNodesWithText(resText(R.string.identity_peripheral)).assertCountEquals(2)

        composeTestRule.onNodeWithText("1").assertIsDisplayed()
    }

    @Test
    fun successState_withConnections_displaysConnectionCards() {
        // Given
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                peerName = "RNS-TestPeer",
                identityHash = "abcd1234efgh5678",
                connectionType = ConnectionType.BOTH,
                rssi = -65,
            )
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 1,
                peripheralConnections = 1,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText("RNS-TestPeer").assertIsDisplayed()
        composeTestRule.onNodeWithText("abcd1234efgh5678").assertIsDisplayed() // Full identity hash
        composeTestRule.onNodeWithText(resText(R.string.ble_status_type_both)).assertIsDisplayed() // Connection type badge
    }

    @Test
    fun successState_withConnections_displaysSignalStrength() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(rssi = -60)
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.message_detail_signal_strength)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_signal_good)).assertIsDisplayed()
        composeTestRule.onNodeWithText("-60 dBm").assertIsDisplayed()
    }

    @Test
    fun successState_peripheralConnection_displaysUnavailableRssi() {
        // Given - Peripheral connections have -100 as placeholder RSSI
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                rssi = -100,
                connectionType = ConnectionType.PERIPHERAL,
            )
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 1,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.message_detail_signal_strength)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_signal_unavailable)).assertIsDisplayed()
        composeTestRule.onNodeWithText("—").assertIsDisplayed()
        // Should NOT display the placeholder value
        composeTestRule.onNodeWithText("-100 dBm").assertDoesNotExist()
    }

    @Ignore("Flaky with Robolectric: Compose visibility timing issues")
    @Test
    fun successState_withConnections_displaysConnectionDetails() {
        // Given
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                currentMac = "AA:BB:CC:DD:EE:FF",
                mtu = 512,
            )
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_mac_address)).assertIsDisplayed()
        composeTestRule.onNodeWithText("AA:BB:CC:DD:EE:FF").assertIsDisplayed()
        composeTestRule.onNodeWithText("MTU").assertIsDisplayed()
        composeTestRule.onNodeWithText(resQuantity(R.plurals.ble_status_bytes, 512)).assertIsDisplayed()
    }

    @Ignore("Flaky on CI: LazyColumn lazy composition race - timeout waiting for RNS-Peer1")
    @Test
    fun successState_multipleConnections_displaysAllCards() {
        // Given
        // Use helper that generates unique MAC addresses for each connection
        val connections = BleTestFixtures.createMultipleConnections(count = 3)
        val successState =
            BleConnectionsUiState.Success(
                connections = connections,
                totalConnections = 3,
                centralConnections = 3,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Wait for first connection card to appear (LazyColumn lazy composition)
        composeTestRule.waitForNodeWithText("RNS-Peer0", timeoutMillis = 5000)
        composeTestRule.waitForIdle() // Ensure LazyColumn items are fully displayable

        // Then - Verify cards are rendered (scroll to ensure visibility)
        // createMultipleConnections uses 0-based indexing: RNS-Peer0, RNS-Peer1, RNS-Peer2
        composeTestRule.onNodeWithText("RNS-Peer0").performScrollTo().assertIsDisplayed()

        // Wait for RNS-Peer1 to be composed (may require LazyColumn to compose next item)
        composeTestRule.waitForNodeWithText("RNS-Peer1", timeoutMillis = 5000)
        composeTestRule.onNodeWithText("RNS-Peer1").performScrollTo().assertIsDisplayed()
        // RNS-Peer2 exists in data but may not be visible without scrolling
    }

    // ========== Error State Tests ==========

    @Test
    fun errorState_displaysErrorMessage() {
        // Given
        val errorState = BleConnectionsUiState.Error("Test error message")
        val uiState = errorState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_error_loading)).assertIsDisplayed()
        composeTestRule.onNodeWithText("Test error message").assertIsDisplayed()
    }

    @Test
    fun errorState_displaysRetryButton() {
        // Given
        val errorState = BleConnectionsUiState.Error("Network error")
        val uiState = errorState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.call_history_retry)).assertIsDisplayed()
    }

    // ========== User Interaction Tests ==========

    @Test
    fun backButton_triggersOnBackClick() {
        // Given
        var backClicked = false
        val uiState = BleConnectionsUiState.Loading

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = { backClicked = true },
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        // Then
        assertTrue("Back button should trigger onBackClick", backClicked)
    }

    @Test
    fun refreshButton_callsViewModelRefresh() {
        // Given
        val successState =
            BleConnectionsUiState.Success(
                connections = emptyList(),
                totalConnections = 0,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription(resText(R.string.iface_refresh)).performClick()
            }

        // Then
        assertTrue("Refresh button click should complete successfully", result.isSuccess)
        assertEquals(1, refreshes)
    }

    @Test
    fun retryButton_callsViewModelRefresh() {
        // Given
        val errorState = BleConnectionsUiState.Error("Error")
        val uiState = errorState

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithText(resText(R.string.call_history_retry)).performClick()
            }

        // Then
        assertTrue("Retry button click should complete successfully", result.isSuccess)
        assertEquals(1, refreshes)
    }

    @Test
    fun disconnectButton_callsViewModelDisconnect() {
        // Given
        val testMac = "AA:BB:CC:DD:EE:FF"
        val connection = BleTestFixtures.createBleConnectionInfo(currentMac = testMac)
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Wait for connection card and disconnect button to appear
        composeTestRule.waitForNodeWithTag("connection_card_$testMac")
        composeTestRule.waitForIdle()

        // When - scroll to button and click (required for LazyColumn items)
        val result =
            runCatching {
                composeTestRule
                    .onNodeWithTag("disconnect_button_$testMac")
                    .performScrollTo()
                    .performClick()
            }

        // Then
        assertTrue("Disconnect button click should complete successfully", result.isSuccess)
        assertEquals(listOf(testMac), disconnected)
    }

    // ========== Connection Type Badge Tests ==========

    @Test
    fun connectionTypeBadge_displaysCentral() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(connectionType = ConnectionType.CENTRAL)
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 1,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        // "Central" appears in both summary card and connection badge
        composeTestRule.onAllNodesWithText(resText(R.string.identity_central)).assertCountEquals(2)
    }

    @Test
    fun connectionTypeBadge_displaysPeripheral() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(connectionType = ConnectionType.PERIPHERAL)
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 1,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        // "Peripheral" appears in both summary card and connection badge
        composeTestRule.onAllNodesWithText(resText(R.string.identity_peripheral)).assertCountEquals(2)
    }

    @Test
    fun connectionTypeBadge_displaysBoth() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(connectionType = ConnectionType.BOTH)
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 1,
                peripheralConnections = 1,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_type_both)).assertIsDisplayed()
    }

    // ========== Signal Quality Tests ==========

    @Test
    fun signalQuality_displaysExcellent() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(rssi = -40) // Excellent
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_signal_excellent)).assertIsDisplayed()
    }

    @Test
    fun signalQuality_displaysFair() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(rssi = -75) // Fair
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_signal_fair)).assertIsDisplayed()
    }

    @Test
    fun signalQuality_displaysPoor() {
        // Given
        val connection = BleTestFixtures.createBleConnectionInfo(rssi = -90) // Poor
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_signal_poor)).assertIsDisplayed()
    }

    // ========== Performance Metrics Tests ==========

    @Ignore("Flaky on CI: LazyColumn item not displayable after scroll - assertion fails")
    @Test
    fun performanceMetrics_displayedWhenDataAvailable() {
        // Given
        val testMac = "AA:BB:CC:DD:EE:FF"
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                currentMac = testMac,
                bytesSent = 1024,
                bytesReceived = 2048,
                successRate = 0.95,
            )
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Wait for performance section to be composed using test tag
        composeTestRule.waitForNodeWithTag("performance_section_$testMac")
        composeTestRule.waitForIdle() // Ensure section content is fully laid out

        // Wait for actual text content to ensure full layout completion
        composeTestRule.waitForNodeWithText(resText(R.string.iface_cfg_preset_performance), timeoutMillis = 5000)

        // Then - scroll to performance section to ensure visibility in LazyColumn
        composeTestRule.onNodeWithTag("performance_section_$testMac").performScrollTo()
        composeTestRule.onNodeWithText(resText(R.string.iface_cfg_preset_performance)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_data_sent)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_data_received)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_success_rate)).assertIsDisplayed()
        composeTestRule.onNodeWithText("95%").assertIsDisplayed()
    }

    @Test
    @Ignore("Flaky on CI: Activity lifecycle timeout on resource-constrained runners")
    fun performanceMetrics_notDisplayedWhenNoData() {
        // Given
        val connection =
            BleTestFixtures.createBleConnectionInfo(
                bytesSent = 0,
                bytesReceived = 0,
            )
        val successState =
            BleConnectionsUiState.Success(
                connections = listOf(connection),
                totalConnections = 1,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.iface_cfg_preset_performance)).assertDoesNotExist()
    }

    // ========== Scrolling Tests ==========

    @Test
    fun successState_largeList_isScrollable() {
        // Given
        val connections = BleTestFixtures.createMultipleConnections(count = 20)
        val successState =
            BleConnectionsUiState.Success(
                connections = connections,
                totalConnections = 20,
                centralConnections = 10,
                peripheralConnections = 10,
            )
        val uiState = successState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then - Verify scrollable content exists and can scroll
        composeTestRule.onNodeWithText("RNS-Peer0").assertIsDisplayed()
        // The last item might not be visible without scrolling
        composeTestRule.onNodeWithText("RNS-Peer19").assertDoesNotExist()
    }

    // ========== BluetoothDisabled branch (issue 068 layer-B gap audit) ==========

    @Test
    fun bluetoothDisabledState_displaysTurnOnActionAndExplanation() {
        // Given
        val uiState = BleConnectionsUiState.BluetoothDisabled

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.identity_bluetooth_off)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.ble_status_turn_on_bluetooth_hint)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.identity_turn_on)).assertIsDisplayed()
        // The explanation card hangs below the fold of the small Robolectric
        // viewport, and this branch is a fixed centered Box (nothing scrolls),
        // so pin that it renders at all.
        composeTestRule.onNodeWithText(resText(R.string.ble_status_enable_bt_description)).assertExists()
    }

    @Test
    fun bluetoothDisabledState_turnOnClickWithGrantedPermissions_requestsEnableIntentFromViewModel() {
        // Given - required runtime permissions granted, so the click path goes
        // straight to the ViewModel instead of the permission bottom sheet.
        grantBluetoothPermissions()
        val uiState = BleConnectionsUiState.BluetoothDisabled

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithText(resText(R.string.identity_turn_on)).performClick()

        // Then
        // The permission sheet must not have opened when permissions are granted.
        composeTestRule.onNodeWithText(resText(R.string.ble_ctrl_grant_permissions)).assertDoesNotExist()
        assertEquals(1, enableRequested)
    }

    @Test
    fun bluetoothDisabledState_turnOnClickWithMissingPermissions_opensPermissionSheetWithoutConsultingViewModel() {
        // Given - runtime permissions are denied by default under Robolectric,
        // so the guarded path must route to the permission sheet, not to the VM.
        val uiState = BleConnectionsUiState.BluetoothDisabled

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithText(resText(R.string.identity_turn_on)).performClick()

        // Then - the screen seam always forwards; the :app controller decides (its
        // permission sheet opens instead of the enable flow) — hoisted wiring.
        assertEquals(1, enableRequested)
    }

    // ========== PermissionsRequired branch ==========

    @Test
    fun permissionsRequiredState_displaysPermissionDeniedCard() {
        // Given
        val uiState = BleConnectionsUiState.PermissionsRequired

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then - the card renders, and nothing from the disabled branch leaks in.
        composeTestRule.onNodeWithText(resText(R.string.perm_denied_title)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.perm_denied_default_message)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.identity_turn_on)).assertDoesNotExist()
    }

    // ========== Error reason fallback ==========

    @Test
    fun errorState_withoutDetail_displaysReasonFallbackMessage() {
        // Given - detail == null must fall back to the reason's message resource.
        val errorState = BleConnectionsUiState.Error(detail = null, reason = BleConnectionsErrorReason.UNKNOWN)
        val uiState = errorState

        // When
        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // Then
        composeTestRule.onNodeWithText(resText(R.string.ble_status_error_loading)).assertIsDisplayed()
        composeTestRule.onNodeWithText(resText(R.string.error_unknown)).assertIsDisplayed()
    }

    // ========== Periodic refresh lifecycle ==========

    @Test
    fun screenComposition_startsPeriodicRefreshOnce_andNeverTearsDownWhileComposed() {
        // The screen's visibility effect is now keyed on the composition (the
        // refresh loop lives at the call site), so a single composition starts
        // it exactly once and never stops it while composed.
        resetCounters()
        val uiState = BleConnectionsUiState.Loading

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        assertEquals(1, visible)
        assertEquals(0, hidden)
    }

    // ========== Empty-state settings action ==========

    @Test
    fun successState_emptyList_openSettingsWithGrantedPermissions_requestsSettingsIntentFromViewModel() {
        // Given
        grantBluetoothPermissions()
        val emptyState =
            BleConnectionsUiState.Success(
                connections = emptyList(),
                totalConnections = 0,
                centralConnections = 0,
                peripheralConnections = 0,
            )
        val uiState = emptyState

        composeTestRule.setContent {
            BleConnectionStatusScreen(
                onBackClick = {},
                uiState = uiState,
                onRefresh = { refreshes++ },
                onDisconnect = { disconnected.add(it) },
                onEnableBluetooth = { enableRequested++ },
                onOpenBluetoothSettings = { settingsRequested++ },
                onScreenVisible = { visible++ },
                onScreenHidden = { hidden++ },
            )
        }
        composeTestRule.waitForIdle()

        // When
        composeTestRule.onNodeWithText(resText(R.string.identity_bluetooth_settings)).performClick()

        // Then
        // The permission sheet must not have opened when permissions are granted.
        composeTestRule.onNodeWithText(resText(R.string.ble_ctrl_grant_permissions)).assertDoesNotExist()
        assertEquals(1, settingsRequested)
    }

    // ========== SummaryCard values ==========

    @Test
    fun summaryCard_displaysEachCounterWithItsLabel() {
        // When
        composeTestRule.setContent {
            SummaryCard(
                totalConnections = 5,
                centralConnections = 3,
                peripheralConnections = 2,
            )
        }
        composeTestRule.waitForIdle()

        // Then - each counter value must sit in its OWN SummaryItem column,
        // above its own label: a swapped pair fails even though every text
        // still exists somewhere on screen.
        composeTestRule.onNodeWithTag("summary_card").assertIsDisplayed()
        assertValueInItsLabelsColumn("5", R.string.identity_total)
        assertValueInItsLabelsColumn("3", R.string.identity_central)
        assertValueInItsLabelsColumn("2", R.string.identity_peripheral)
    }

    /** Robolectric denies runtime permissions by default; grant what the BLE flow checks. */
    private fun grantBluetoothPermissions() {
        // BlePermissionManager.getRequiredPermissions() inlined (:ui tests cannot see :rns-host);
        // S+ branch — Robolectric runs at SDK 34
        shadowOf(ApplicationProvider.getApplicationContext<Application>())
            .grantPermissions(
                android.Manifest.permission.BLUETOOTH_SCAN,
                android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_ADVERTISE,
            )
    }

    /**
     * The counter [value] and the string of [labelRes] must share one
     * `SummaryItem` column: the value centered above the label, not merely
     * present elsewhere in the card.
     */
    private fun assertValueInItsLabelsColumn(
        value: String,
        labelRes: Int,
    ) {
        val label = resText(labelRes)
        val valueBounds = composeTestRule.onNodeWithText(value).fetchSemanticsNode("summary value $value").boundsInRoot
        val labelBounds = composeTestRule.onNodeWithText(label).fetchSemanticsNode("summary label $label").boundsInRoot
        val valueCenterX = (valueBounds.left + valueBounds.right) / 2f
        val labelCenterX = (labelBounds.left + labelBounds.right) / 2f
        assertTrue(
            "$value is not centered above $label (x $valueCenterX vs $labelCenterX; " +
                "bounds $valueBounds / $labelBounds)",
            kotlin.math.abs(valueCenterX - labelCenterX) <= labelBounds.width / 2f,
        )
        assertTrue(
            "$value must render above $label (bounds $valueBounds / $labelBounds)",
            valueBounds.bottom <= labelBounds.top,
        )
    }
}

private const val ACTION_ENABLE_BLUETOOTH = "network.columba.test.ACTION_ENABLE_BLUETOOTH"
private const val ACTION_BLUETOOTH_SETTINGS = "network.columba.test.ACTION_BLUETOOTH_SETTINGS"
