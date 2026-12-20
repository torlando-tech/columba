package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import android.bluetooth.BluetoothAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.data.database.entity.InterfaceEntity
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.ui.components.RNodeBatteryIndicator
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
class InterfaceManagementScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `RNode card exposes repair action when pairing is required`() {
        var repairRequested = false
        val rnode =
            InterfaceEntity(
                id = 42,
                name = "RNode E517 BLE",
                type = "RNode",
                configJson = """{"connection_mode":"ble","target_device_name":"RNode E517"}""",
            )

        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = rnode,
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    currentTransport = CurrentTransport.WIFI_LIKE,
                    isOnline = false,
                    statusReason = "pairing_required",
                    onRepairPairing = { repairRequested = true },
                )
            }
        }

        composeTestRule.onNodeWithText("Pairing required").assertIsDisplayed()
        composeTestRule.onNodeWithText("Repair").performClick()
        assertTrue(repairRequested)
    }

    // ========== RNode battery on interface card (follow-up to PR 1103) ==========

    @Test
    fun `RNode card shows battery percent when online with a live reading`() {
        val rnode =
            InterfaceEntity(
                id = 1,
                name = "RNode E517 BLE",
                type = "RNode",
                configJson = """{"connection_mode":"ble","target_device_name":"RNode E517"}""",
            )

        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = rnode,
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    isOnline = true,
                    rnodeBattery = 82,
                )
            }
        }

        composeTestRule.onNodeWithText("Online").assertIsDisplayed()
        composeTestRule.onNodeWithText("82%").assertIsDisplayed()
    }

    @Test
    fun `RNode card hides battery when online but no reading yet`() {
        val rnode =
            InterfaceEntity(
                id = 1,
                name = "RNode E517 BLE",
                type = "RNode",
                configJson = """{"connection_mode":"ble"}""",
            )

        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = rnode,
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    isOnline = true,
                    rnodeBattery = null,
                )
            }
        }

        composeTestRule.onNodeWithText("82%").assertDoesNotExist()
    }

    @Test
    fun `RNode card hides battery when offline even if a reading is present`() {
        // A reading can arrive a beat after the interface goes offline; the card
        // must not show a battery next to an "Offline" status.
        val rnode =
            InterfaceEntity(
                id = 1,
                name = "RNode E517 BLE",
                type = "RNode",
                configJson = """{"connection_mode":"ble"}""",
            )

        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = rnode,
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    isOnline = false,
                    rnodeBattery = 47,
                )
            }
        }

        composeTestRule.onNodeWithText("Offline").assertIsDisplayed()
        composeTestRule.onNodeWithText("47%").assertDoesNotExist()
    }

    @Test
    fun `non-RNode card hides battery even when a reading is present`() {
        val tcp =
            InterfaceEntity(
                id = 1,
                name = "Laptop",
                type = "TCPClient",
                configJson = """{"target_host":"10.0.0.245","target_port":4242}""",
            )

        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = tcp,
                    onToggle = {},
                    bluetoothState = BluetoothAdapter.STATE_ON,
                    blePermissionsGranted = true,
                    isOnline = true,
                    rnodeBattery = 82,
                )
            }
        }

        composeTestRule.onNodeWithText("82%").assertDoesNotExist()
    }

    @Test
    fun `RNodeBatteryIndicator renders the percent label`() {
        composeTestRule.setContent {
            MaterialTheme {
                RNodeBatteryIndicator(percent = 12)
            }
        }

        composeTestRule.onNodeWithText("12%").assertIsDisplayed()
    }

    @Test
    fun `pending restart suppresses stale runtime pairing reason only for changed interface`() {
        assertEquals(
            null,
            effectiveRuntimeStatusReason(
                statusReason = "pairing_required",
                interfaceId = 42,
                hasPendingChanges = true,
                pendingInterfaceIds = setOf(42),
            ),
        )
        assertEquals(
            "pairing_required",
            effectiveRuntimeStatusReason(
                statusReason = "pairing_required",
                interfaceId = 42,
                hasPendingChanges = true,
                pendingInterfaceIds = setOf(99),
            ),
        )
        assertEquals(
            "pairing_required",
            effectiveRuntimeStatusReason(
                statusReason = "pairing_required",
                interfaceId = 42,
                hasPendingChanges = false,
                pendingInterfaceIds = setOf(42),
            ),
        )
    }

    // ========== formatAddressWithPort Tests ==========

    @Test
    fun `formatAddressWithPort with IPv4 address does not use brackets`() {
        val result = formatAddressWithPort(context, "192.168.1.100", 4242, isIpv6 = false)
        assertEquals("192.168.1.100:4242", result)
    }

    @Test
    fun `formatAddressWithPort with IPv6 address uses brackets`() {
        val result = formatAddressWithPort(context, "2001:db8::1", 4242, isIpv6 = true)
        assertEquals("[2001:db8::1]:4242", result)
    }

    @Test
    fun `formatAddressWithPort with Yggdrasil address uses brackets`() {
        val result = formatAddressWithPort(context, "200:abcd:1234::1", 4242, isIpv6 = true)
        assertEquals("[200:abcd:1234::1]:4242", result)
    }

    @Test
    fun `formatAddressWithPort detects IPv6 by colon even if isIpv6 is false`() {
        val result = formatAddressWithPort(context, "fe80::1", 8080, isIpv6 = false)
        assertEquals("[fe80::1]:8080", result)
    }

    @Test
    fun `formatAddressWithPort with null IP returns no network`() {
        val result = formatAddressWithPort(context, null, 4242, isIpv6 = false)
        assertEquals("no network:4242", result)
    }

    @Test
    fun `formatAddressWithPort with custom port`() {
        val result = formatAddressWithPort(context, "10.0.0.1", 8080, isIpv6 = false)
        assertEquals("10.0.0.1:8080", result)
    }

    @Test
    fun `formatAddressWithPort with localhost IPv4`() {
        val result = formatAddressWithPort(context, "127.0.0.1", 3000, isIpv6 = false)
        assertEquals("127.0.0.1:3000", result)
    }

    @Test
    fun `formatAddressWithPort with all zeros bind address`() {
        val result = formatAddressWithPort(context, "0.0.0.0", 4242, isIpv6 = false)
        assertEquals("0.0.0.0:4242", result)
    }

    // ========== getInterfaceTypeLabel Tests ==========

    @Test
    fun `getInterfaceTypeLabel returns correct label for TCPServer`() {
        val result = getInterfaceTypeLabel(context, "TCPServer")
        assertEquals("TCP Server", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns correct label for TCPClient`() {
        val result = getInterfaceTypeLabel(context, "TCPClient")
        assertEquals("TCP Client", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns correct label for AutoInterface`() {
        val result = getInterfaceTypeLabel(context, "AutoInterface")
        assertEquals("Auto Discovery", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns correct label for AndroidBLE`() {
        val result = getInterfaceTypeLabel(context, "AndroidBLE")
        assertEquals("Bluetooth LE", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns correct label for RNode`() {
        val result = getInterfaceTypeLabel(context, "RNode")
        assertEquals("RNode LoRa", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns correct label for UDP`() {
        val result = getInterfaceTypeLabel(context, "UDP")
        assertEquals("UDP Interface", result)
    }

    @Test
    fun `getInterfaceTypeLabel returns unknown type as-is`() {
        val result = getInterfaceTypeLabel(context, "UnknownType")
        assertEquals("UnknownType", result)
    }

    // ========== InterfaceTypeSelector UI Tests ==========

    @Test
    fun `InterfaceTypeSelector displays title`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Select Interface Type").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeSelector displays Auto Discovery option`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Auto Discovery").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeSelector displays TCP Client option`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("TCP Client").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeSelector displays Bluetooth LE option`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Bluetooth LE").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeSelector displays RNode LoRa option`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        // RNode LoRa may be below visible area, so just check it exists
        composeTestRule.onNodeWithText("RNode LoRa").assertExists()
    }

    @Test
    fun `InterfaceTypeSelector displays Advanced section`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        // Advanced may be below visible area, so just check it exists
        composeTestRule.onNodeWithText("Advanced").assertExists()
    }

    @Test
    fun `InterfaceTypeSelector TCP Server hidden by default`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        // TCP Server should not be visible initially (collapsed)
        composeTestRule.onNodeWithText("TCP Server").assertDoesNotExist()
    }

    // Note: Tests for "TCP Server after expanding Advanced" removed due to
    // AlertDialog viewport limitations in Robolectric. The TCPServer functionality
    // is tested via the InterfaceTypeOption component tests and manual testing.

    @Test
    fun `InterfaceTypeSelector calls onTypeSelected with AutoInterface`() {
        var selectedType: String? = null

        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = { selectedType = it },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Auto Discovery").performClick()

        assertEquals("AutoInterface", selectedType)
    }

    @Test
    fun `InterfaceTypeSelector calls onTypeSelected with TCPClient`() {
        var selectedType: String? = null

        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = { selectedType = it },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("TCP Client").performClick()

        assertEquals("TCPClient", selectedType)
    }

    @Test
    fun `InterfaceTypeSelector calls onTypeSelected with AndroidBLE`() {
        var selectedType: String? = null

        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = { selectedType = it },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Bluetooth LE").performClick()

        assertEquals("AndroidBLE", selectedType)
    }

    // Note: Test for "calls onTypeSelected with RNode" removed due to
    // AlertDialog viewport limitations in Robolectric. RNode LoRa is the 4th item
    // and doesn't receive clicks reliably. Functionality tested via InterfaceTypeOption tests.

    @Test
    fun `InterfaceTypeSelector displays Cancel button`() {
        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeSelector Cancel button calls onDismiss`() {
        var dismissed = false

        composeTestRule.setContent {
            InterfaceTypeSelector(
                onTypeSelected = {},
                onDismiss = { dismissed = true },
            )
        }

        composeTestRule.onNodeWithText("Cancel").performClick()

        assertTrue(dismissed)
    }

    // ========== InterfaceTypeOption UI Tests ==========

    @Test
    fun `InterfaceTypeOption displays title`() {
        composeTestRule.setContent {
            InterfaceTypeOption(
                title = "Test Interface",
                description = "Test description",
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("Test Interface").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeOption displays description`() {
        composeTestRule.setContent {
            InterfaceTypeOption(
                title = "Test Interface",
                description = "This is a test description",
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("This is a test description").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeOption calls onClick when clicked`() {
        var clicked = false

        composeTestRule.setContent {
            InterfaceTypeOption(
                title = "Test Interface",
                description = "Test description",
                onClick = { clicked = true },
            )
        }

        composeTestRule.onNodeWithText("Test Interface").performClick()

        assertTrue(clicked)
    }

    // ========== DiscoveredInterfacesSummaryCard UI Tests ==========

    @Test
    fun `DiscoveredInterfacesSummaryCard displays title`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 0,
                availableCount = 0,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = false,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("Interface Discovery").assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows disabled message when discovery disabled`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 0,
                availableCount = 0,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = false,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("Tap to configure RNS 1.1.x interface discovery")
            .assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows no interfaces message when enabled but empty`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 0,
                availableCount = 0,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("Discovery enabled - no interfaces found yet")
            .assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows total count when interfaces found`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 5,
                availableCount = 3,
                unknownCount = 1,
                staleCount = 1,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("5 interfaces found via RNS Discovery")
            .assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows available status badge`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 3,
                availableCount = 3,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("3 available").assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows unknown status badge`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 2,
                availableCount = 0,
                unknownCount = 2,
                staleCount = 0,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("2 unknown").assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows stale status badge`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 1,
                availableCount = 0,
                unknownCount = 0,
                staleCount = 1,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("1 stale").assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard shows all status badges`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 6,
                availableCount = 3,
                unknownCount = 2,
                staleCount = 1,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("3 available").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 unknown").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 stale").assertIsDisplayed()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard hides zero count badges`() {
        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 3,
                availableCount = 3,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = true,
                onClick = {},
            )
        }

        composeTestRule.onNodeWithText("3 available").assertIsDisplayed()
        composeTestRule.onNodeWithText("0 unknown").assertDoesNotExist()
        composeTestRule.onNodeWithText("0 stale").assertDoesNotExist()
    }

    @Test
    fun `DiscoveredInterfacesSummaryCard calls onClick when clicked`() {
        var clicked = false

        composeTestRule.setContent {
            DiscoveredInterfacesSummaryCard(
                totalCount = 0,
                availableCount = 0,
                unknownCount = 0,
                staleCount = 0,
                isDiscoveryEnabled = false,
                onClick = { clicked = true },
            )
        }

        composeTestRule.onNodeWithText("Interface Discovery").performClick()

        assertTrue(clicked)
    }

    // ========== Card guards, long-press menu, dialogs, transient messages (issue 079) ==========
    //
    // Everything above this line pins the interface-type helpers, the type selector and the
    // discovered summary. These cases own the rest of `InterfaceManagementScreen.kt`'s
    // user-triggered callbacks: each guard of the per-interface switch, the error/permission
    // affordances on a card, the long-press menu and its device-bound branch, the three dialogs,
    // the self-dismissing message rows and the runtime-only rows.
    //
    // None of them renders `InterfaceManagementScreen` itself: the screen resolves its import
    // view model with a body-level `hiltViewModel()`, which needs a seeded-`ViewModelStoreOwner`
    // rig above the screen (the one main's `SettingsScreenHarness`, PR #1432, proves for the same
    // shape) — not built here yet, so the screen-level layer stays open (issue 079). Each
    // composable that makes up the screen is exercised directly instead.

    private val tcp =
        InterfaceEntity(
            id = 11,
            name = "Laptop TCP",
            type = "TCPClient",
            configJson = """{"target_host":"10.0.0.245","target_port":4242}""",
        )

    private val ble =
        InterfaceEntity(
            id = 12,
            name = "Phone BLE",
            type = "AndroidBLE",
            configJson = """{"max_connections":4}""",
        )

    /** Wi-Fi-only AutoInterface: the row whose paused restriction chip is visible when enabled. */
    private val auto =
        InterfaceEntity(
            id = 14,
            name = "Auto Home",
            type = "AutoInterface",
            configJson = """{"group_id":"columba-lan"}""",
        )

    /**
     * Bluetooth readiness in the three combinations a card's switch sees. Both axes reach the card
     * as separate arguments; the harness states one value per case, because no case toggles
     * Bluetooth and permissions independently.
     */
    private enum class BleState {
        Ready,
        Off,
        NoPermissions,
    }

    /**
     * The callbacks a card is rendered with. A case names only the callback its assertion is about,
     * so no other callback can satisfy it; `null` models the screen not offering the action at all,
     * which is what hides the inline affordance rather than merely disabling it.
     */
    private class CardCallbacks(
        val onToggle: (Boolean) -> Unit = {},
        val onClick: (() -> Unit)? = null,
        val onLongClick: (() -> Unit)? = null,
        val onErrorClick: (() -> Unit)? = null,
        val onRequestPermissions: (() -> Unit)? = null,
    )

    private fun renderCard(
        entity: InterfaceEntity,
        bluetooth: BleState = BleState.Ready,
        isOnline: Boolean? = null,
        currentTransport: CurrentTransport = CurrentTransport.WIFI_LIKE,
        peerCount: Int = 0,
        callbacks: CardCallbacks = CardCallbacks(),
    ) {
        val bluetoothState =
            if (bluetooth == BleState.Off) BluetoothAdapter.STATE_OFF else BluetoothAdapter.STATE_ON
        composeTestRule.setContent {
            MaterialTheme {
                InterfaceCard(
                    interfaceEntity = entity,
                    onClick = callbacks.onClick,
                    onLongClick = callbacks.onLongClick,
                    onToggle = callbacks.onToggle,
                    bluetoothState = bluetoothState,
                    blePermissionsGranted = bluetooth != BleState.NoPermissions,
                    currentTransport = currentTransport,
                    isOnline = isOnline,
                    peerCount = peerCount,
                    onErrorClick = callbacks.onErrorClick,
                    onRequestPermissions = callbacks.onRequestPermissions,
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    /** The card's switch, looked up in the unmerged tree: a clickable card merges its descendants. */
    private fun switchNode() = composeTestRule.onNode(isToggleable(), useUnmergedTree = true)

    @Test
    fun `BLE card switch is disabled while Bluetooth is off`() {
        renderCard(ble, bluetooth = BleState.Off)
        switchNode().assertIsNotEnabled()
    }

    @Test
    fun `BLE card switch is disabled while permissions are missing`() {
        renderCard(ble, bluetooth = BleState.NoPermissions)
        switchNode().assertIsNotEnabled()
    }

    @Test
    fun `BLE card switch unlocks once Bluetooth is on and permissions are granted`() {
        renderCard(ble, bluetooth = BleState.Ready)
        switchNode().assertIsEnabled()
    }

    @Test
    fun `non-BLE card switch stays usable with Bluetooth off`() {
        renderCard(tcp, bluetooth = BleState.Off, isOnline = true)
        switchNode().assertIsEnabled()
    }

    @Test
    fun `card switch reports the state it was flipped to`() {
        var requested: Boolean? = null
        renderCard(tcp, isOnline = true, callbacks = CardCallbacks(onToggle = { requested = it }))

        switchNode().performClick()

        assertEquals(false, requested)
    }

    @Test
    fun `BLE card names the missing permission and offers to grant it`() {
        var grants = 0
        renderCard(
            ble,
            bluetooth = BleState.NoPermissions,
            callbacks = CardCallbacks(onRequestPermissions = { grants++ }),
        )

        composeTestRule.onNodeWithText("BLE permission required").assertIsDisplayed()
        composeTestRule.onNodeWithText("Grant").performClick()

        assertEquals(1, grants)
    }

    @Test
    fun `non-BLE card never offers the Bluetooth LE permission grant`() {
        renderCard(tcp, bluetooth = BleState.NoPermissions, isOnline = true)

        composeTestRule.onNodeWithText("BLE permission required").assertDoesNotExist()
        composeTestRule.onNodeWithText("Grant").assertDoesNotExist()
    }

    @Test
    fun `offline card hands its error line to the detail dialog`() {
        var opened = 0
        renderCard(tcp, isOnline = false, callbacks = CardCallbacks(onErrorClick = { opened++ }))

        composeTestRule.onNodeWithText("Interface Offline").performClick()

        assertEquals(1, opened)
    }

    @Test
    fun `offline card error line stays inert without a detail dialog`() {
        renderCard(tcp, isOnline = false)

        composeTestRule.onNodeWithText("Interface Offline").assertHasNoClickAction()
    }

    @Test
    fun `disabled card reads Disabled and hides the transport restriction chip`() {
        // The same Wi-Fi-only row shows "Wi-Fi only · paused" as soon as it is enabled (next test),
        // so what this pins is the suppression for a disabled row, not a card that never had a chip.
        renderCard(
            auto.copy(id = 15, enabled = false),
            currentTransport = CurrentTransport.CELLULAR,
            isOnline = false,
        )

        composeTestRule.onNodeWithText("Disabled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Wi-Fi only · paused").assertDoesNotExist()
        composeTestRule.onNodeWithText("Restricted").assertDoesNotExist()
        composeTestRule.onNodeWithText("Interface Offline").assertDoesNotExist()
    }

    @Test
    fun `restricted card reads Restricted and names the paused restriction`() {
        renderCard(
            auto,
            currentTransport = CurrentTransport.CELLULAR,
            isOnline = false,
        )

        composeTestRule.onNodeWithText("Restricted").assertIsDisplayed()
        composeTestRule.onNodeWithText("Wi-Fi only · paused").assertIsDisplayed()
    }

    @Test
    fun `card names one spawned peer in the singular`() {
        renderCard(tcp, isOnline = true, peerCount = 1)

        composeTestRule.onNodeWithText("1 peer").assertIsDisplayed()
    }

    @Test
    fun `card names several spawned peers in the plural`() {
        renderCard(tcp, isOnline = true, peerCount = 3)

        composeTestRule.onNodeWithText("3 peers").assertIsDisplayed()
    }

    @Test
    fun `card click and long press route to their own callbacks`() {
        var clicks = 0
        var longPresses = 0
        renderCard(tcp, callbacks = CardCallbacks(onClick = { clicks++ }, onLongClick = { longPresses++ }))

        val card =
            composeTestRule
                .onAllNodes(hasClickAction() and hasText("Laptop TCP"))
                .onFirst()

        card.performClick()
        assertEquals(1, clicks)
        assertEquals(0, longPresses)

        card.performTouchInput { longClick() }
        assertEquals(1, longPresses)
        // the click counter must not move either: a long press that also opened details would
        // otherwise pass as "the two callbacks are separate"
        assertEquals(1, clicks)
    }

    @Test
    fun `long-press menu hides copy and share for a device-bound interface`() {
        composeTestRule.setContent {
            MaterialTheme {
                Box {
                    InterfaceCardContextMenu(
                        expanded = true,
                        onDismiss = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Edit interface").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete interface").assertIsDisplayed()
        composeTestRule.onNodeWithText("Copy config").assertDoesNotExist()
        composeTestRule.onNodeWithText("Share config").assertDoesNotExist()
    }

    @Test
    fun `long-press menu items fire only their own callback`() {
        var edits = 0
        var copies = 0
        var shares = 0
        var deletes = 0
        composeTestRule.setContent {
            MaterialTheme {
                Box {
                    InterfaceCardContextMenu(
                        expanded = true,
                        onDismiss = {},
                        onEdit = { edits++ },
                        onDelete = { deletes++ },
                        onCopyConfig = { copies++ },
                        onShareConfig = { shares++ },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Copy config").performClick()
        assertEquals(1, copies)
        assertEquals(0, edits + shares + deletes)

        composeTestRule.onNodeWithText("Share config").performClick()
        assertEquals(1, shares)
        assertEquals(0, edits + deletes)

        composeTestRule.onNodeWithText("Edit interface").performClick()
        assertEquals(1, edits)
        assertEquals(0, deletes)

        // no item fires twice, and none fires on another item's behalf
        composeTestRule.onNodeWithText("Delete interface").performClick()
        assertEquals(1, deletes)
        assertEquals(3, edits + copies + shares)
    }

    @Test
    fun `collapsed long-press menu composes no items`() {
        composeTestRule.setContent {
            MaterialTheme {
                Box {
                    InterfaceCardContextMenu(
                        expanded = false,
                        onDismiss = {},
                        onEdit = {},
                        onDelete = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Edit interface").assertDoesNotExist()
    }

    @Test
    fun `delete confirmation names the interface and routes cancel separately from delete`() {
        var confirmed = 0
        var dismissed = 0
        composeTestRule.setContent {
            MaterialTheme {
                DeleteConfirmationDialog(
                    interfaceName = "Laptop TCP",
                    onConfirm = { confirmed++ },
                    onDismiss = { dismissed++ },
                )
            }
        }

        // The body is matched in full: the matcher compares whole Text values, so a fragment of
        // the message would find nothing. The whole dialog fits Robolectric's default 320x470dp
        // window — body and both buttons are inside it — so the body is pinned as displayed,
        // not merely present (the golden pins tree content, not geometry).
        composeTestRule
            .onNodeWithText("Are you sure you want to delete \"Laptop TCP\"? This action cannot be undone.")
            .assertIsDisplayed()

        composeTestRule.onNodeWithText("Cancel").performClick()
        assertEquals(0, confirmed)
        assertEquals(1, dismissed)

        // "Delete Interface?" is the title, so the action is picked by its click action.
        composeTestRule.onNode(hasClickAction() and hasText("Delete", substring = true)).performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun `applying dialog offers no control because nothing may interrupt it`() {
        composeTestRule.setContent {
            MaterialTheme {
                ApplyChangesDialog()
            }
        }

        composeTestRule.onNodeWithText("Applying Changes").assertIsDisplayed()
        composeTestRule.onNodeWithText("Restarting Reticulum network...").assertIsDisplayed()
        composeTestRule.onAllNodes(hasClickAction()).assertCountEquals(0)

        // A progress spinner never stops animating, and its window outlives the assertion unless
        // the content is cleared: with that window still registered, the semantics matchers of a
        // later test in this class miss the nodes of the dialog that test just opened.
    }

    @Test
    fun `apply failure dialog shows the backend reason and clears on OK`() {
        var dismissed = 0
        composeTestRule.setContent {
            MaterialTheme {
                ApplyErrorDialog(
                    errorMessage = "bad ifac key",
                    onDismiss = { dismissed++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Failed to Apply Changes").assertIsDisplayed()
        composeTestRule.onNodeWithText("bad ifac key").assertIsDisplayed()

        composeTestRule.onNodeWithText("OK").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `interface error dialog names the interface and closes on OK`() {
        var dismissed = 0
        composeTestRule.setContent {
            MaterialTheme {
                InterfaceErrorDialog(
                    interfaceName = "Phone BLE",
                    errorMessage = "Bluetooth Off",
                    onDismiss = { dismissed++ },
                )
            }
        }

        composeTestRule.onNodeWithText("Interface Issue").assertIsDisplayed()
        composeTestRule.onNodeWithText("Phone BLE").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluetooth Off").assertIsDisplayed()

        composeTestRule.onNodeWithText("OK").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `success message asks to be cleared at the end of its three second window`() {
        var cleared = 0
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MaterialTheme {
                SuccessMessage(message = "Interface saved", onDismiss = { cleared++ })
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.mainClock.advanceTimeBy(2000)
        assertEquals(0, cleared)

        composeTestRule.mainClock.advanceTimeBy(1500)
        composeTestRule.waitForIdle()
        assertEquals(1, cleared)
    }

    @Test
    fun `error message stays on screen twice as long as the success message`() {
        var cleared = 0
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MaterialTheme {
                ErrorMessage(message = "Save failed", onDismiss = { cleared++ })
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.mainClock.advanceTimeBy(3500)
        assertEquals(0, cleared)

        composeTestRule.mainClock.advanceTimeBy(2000)
        composeTestRule.waitForIdle()
        assertEquals(1, cleared)
    }

    @Test
    fun `info message asks to be cleared at the end of its three second window`() {
        var cleared = 0
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            MaterialTheme {
                InfoMessage(message = "Interface applied", onDismiss = { cleared++ })
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeByFrame()

        composeTestRule.mainClock.advanceTimeBy(2000)
        assertEquals(0, cleared)

        composeTestRule.mainClock.advanceTimeBy(1500)
        composeTestRule.waitForIdle()
        assertEquals(1, cleared)
    }

    @Test
    fun `spawned peer rows carry their own online state`() {
        composeTestRule.setContent {
            MaterialTheme {
                Column {
                    SpawnedPeerCard(
                        info =
                            network.columba.app.viewmodel.TransportInterfaceInfo(
                                name = "AutoInterfacePeer[wlan0/fe80::1]",
                                type = "AUTO",
                                isOnline = true,
                                canSend = true,
                                parentName = "AutoInterface[Local]",
                            ),
                    )
                    SpawnedPeerCard(
                        info =
                            network.columba.app.viewmodel.TransportInterfaceInfo(
                                name = "AutoInterfacePeer[wlan0/fe80::2]",
                                type = "AUTO",
                                isOnline = false,
                                canSend = false,
                                parentName = "AutoInterface[Local]",
                            ),
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("AutoInterfacePeer[wlan0/fe80::1]").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Online").assertCountEquals(1)
        composeTestRule.onAllNodesWithText("Offline").assertCountEquals(1)
    }

    @Test
    fun `shared instance host card counts connected apps in both numbers`() {
        val host =
            network.columba.app.viewmodel.TransportInterfaceInfo(
                name = "Shared Instance (host)",
                type = "SHARED_INSTANCE",
                isOnline = true,
                canSend = true,
                parentName = null,
            )
        composeTestRule.setContent {
            MaterialTheme {
                Column {
                    SharedInstanceHostCard(host = host, clientCount = 1)
                    SharedInstanceHostCard(host = host, clientCount = 3)
                }
            }
        }

        composeTestRule.onNodeWithText("1 app connected").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 apps connected").assertIsDisplayed()
    }

    @Test
    fun `type selector reveals the TCP Server option only after Advanced is expanded`() {
        var selected: String? = null
        composeTestRule.setContent {
            MaterialTheme {
                InterfaceTypeSelector(
                    onTypeSelected = { type -> selected = type },
                    onDismiss = {},
                )
            }
        }
        composeTestRule.onNodeWithText("TCP Server").assertDoesNotExist()

        clickOption("Advanced")
        composeTestRule.waitForIdle()
        clickOption("TCP Server")

        assertEquals("TCPServer", selected)
    }

    @Test
    fun `type selector routes paste configuration to its own callback without reporting a type`() {
        var pasted = 0
        var selected: String? = null
        composeTestRule.setContent {
            MaterialTheme {
                InterfaceTypeSelector(
                    onTypeSelected = { type -> selected = type },
                    onDismiss = {},
                    onPasteConfig = { pasted++ },
                )
            }
        }

        clickOption("Paste configuration")

        assertEquals(1, pasted)
        assertEquals(null, selected)
    }

    /**
     * Fires the OnClick semantics action of the clickable row whose label contains [text].
     *
     * The rows of [InterfaceTypeSelector] are stacked in the dialog's text slot — a plain
     * `Column` with no scroll — so the lower rows fall outside the window at Robolectric's
     * default size, and on short real screens too (issue #1523; see
     * `findings/interface-management-type-selector-body-not-scrollable.md`). A touch injection
     * below the fold lands on nothing. Going through the action keeps these routing tests about
     * which callback a row is wired to rather than about where the dialog happened to be measured
     * — and it is the path an accessibility service drives.
     */
    private fun clickOption(text: String) {
        composeTestRule
            .onAllNodes(hasClickAction() and hasText(text, substring = true))
            .onFirst()
            .performSemanticsAction(SemanticsActions.OnClick)
    }
}
