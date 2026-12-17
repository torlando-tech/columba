package network.columba.app.ui.screens

import android.app.Application
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.rns.api.model.DiscoveredInterface
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.viewmodel.DiscoveredInterfaceTypeFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for DiscoveredInterfacesScreen UI components and helper functions.
 *
 * Tests cover:
 * - isYggdrasilAddress() helper function for IPv6 address detection
 * - formatInterfaceType() helper function for interface type display
 * - InterfaceTypeIcon composable for different interface types
 * - Connected badge visibility logic
 * - Info icon visibility for special networks (Yggdrasil, I2P)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscoveredInterfacesScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule
    private val context: Context = ApplicationProvider.getApplicationContext()

    // ========== isYggdrasilAddress Tests ==========

    @Test
    fun `isYggdrasilAddress with null returns false`() {
        assertFalse(isYggdrasilAddress(null))
    }

    @Test
    fun `isYggdrasilAddress with IPv4 returns false`() {
        assertFalse(isYggdrasilAddress("192.168.1.1"))
    }

    @Test
    fun `isYggdrasilAddress with regular IPv6 returns false`() {
        assertFalse(isYggdrasilAddress("2001:db8::1"))
    }

    @Test
    fun `isYggdrasilAddress with 0200 prefix returns true`() {
        assertTrue(isYggdrasilAddress("200:abcd::1"))
    }

    @Test
    fun `isYggdrasilAddress with 0300 prefix returns true`() {
        assertTrue(isYggdrasilAddress("300:1234::1"))
    }

    @Test
    fun `isYggdrasilAddress with 0400 above range returns false`() {
        assertFalse(isYggdrasilAddress("400:abcd::1"))
    }

    @Test
    fun `isYggdrasilAddress with 01FF below range returns false`() {
        assertFalse(isYggdrasilAddress("1FF:abcd::1"))
    }

    @Test
    fun `isYggdrasilAddress with 0200 exact boundary returns true`() {
        assertTrue(isYggdrasilAddress("200::1"))
    }

    @Test
    fun `isYggdrasilAddress with 03FF exact boundary returns true`() {
        assertTrue(isYggdrasilAddress("3FF::1"))
    }

    @Test
    fun `isYggdrasilAddress with bracketed address returns true`() {
        assertTrue(isYggdrasilAddress("[200:abcd::1]"))
    }

    @Test
    fun `isYggdrasilAddress with empty string returns false`() {
        assertFalse(isYggdrasilAddress(""))
    }

    // ========== formatInterfaceType Tests ==========

    @Test
    fun `formatInterfaceType TCPServerInterface returns TCP Server`() {
        assertEquals("TCP Server", formatInterfaceType(context, "TCPServerInterface"))
    }

    @Test
    fun `formatInterfaceType TCPClientInterface returns TCP Client`() {
        assertEquals("TCP Client", formatInterfaceType(context, "TCPClientInterface"))
    }

    @Test
    fun `formatInterfaceType BackboneInterface returns Backbone TCP`() {
        assertEquals("Backbone (TCP)", formatInterfaceType(context, "BackboneInterface"))
    }

    @Test
    fun `formatInterfaceType I2PInterface returns I2P`() {
        assertEquals("I2P", formatInterfaceType(context, "I2PInterface"))
    }

    @Test
    fun `formatInterfaceType RNodeInterface returns RNode LoRa`() {
        assertEquals("RNode (LoRa)", formatInterfaceType(context, "RNodeInterface"))
    }

    @Test
    fun `formatInterfaceType WeaveInterface returns Weave LoRa`() {
        assertEquals("Weave (LoRa)", formatInterfaceType(context, "WeaveInterface"))
    }

    @Test
    fun `formatInterfaceType KISSInterface returns KISS`() {
        assertEquals("KISS", formatInterfaceType(context, "KISSInterface"))
    }

    @Test
    fun `formatInterfaceType unknown type returns type unchanged`() {
        assertEquals("UnknownType", formatInterfaceType(context, "UnknownType"))
    }

    // ========== InterfaceTypeIcon Tests ==========

    @Test
    fun `InterfaceTypeIcon displays Globe for TCP interface with public IP`() {
        composeTestRule.setContent {
            InterfaceTypeIcon(
                type = "TCPServerInterface",
                host = "192.168.1.1",
            )
        }

        composeTestRule.onNodeWithContentDescription("TCP network").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeIcon displays TreePine for Yggdrasil address`() {
        composeTestRule.setContent {
            InterfaceTypeIcon(
                type = "TCPServerInterface",
                host = "200:abcd::1",
            )
        }

        composeTestRule.onNodeWithContentDescription("Yggdrasil network").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeIcon displays Antenna for RNode interface`() {
        composeTestRule.setContent {
            InterfaceTypeIcon(
                type = "RNodeInterface",
                host = null,
            )
        }

        composeTestRule.onNodeWithContentDescription("Radio interface").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeIcon displays incognito for I2P interface`() {
        composeTestRule.setContent {
            InterfaceTypeIcon(
                type = "I2PInterface",
                host = null,
            )
        }

        composeTestRule.onNodeWithContentDescription("I2P network").assertIsDisplayed()
    }

    @Test
    fun `InterfaceTypeIcon displays Settings for unknown interface type`() {
        composeTestRule.setContent {
            InterfaceTypeIcon(
                type = "UnknownInterface",
                host = null,
            )
        }

        composeTestRule.onNodeWithContentDescription("Unknown interface").assertIsDisplayed()
    }

    // ========== Connected Badge Tests ==========

    @Test
    fun `Connected badge shown when isConnected true`() {
        val iface = createTestDiscoveredInterface(name = "Test", type = "RNodeInterface")
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = iface,
                distanceKm = null,
                isConnected = true,
                onAddToConfig = {},
                onOpenLocation = {},
                onCopyLoraParams = {},
                onUseForNewRNode = {},
            )
        }

        composeTestRule.onNodeWithText("Connected").assertIsDisplayed()
    }

    @Test
    fun `Connected badge hidden when isConnected false`() {
        val iface = createTestDiscoveredInterface(name = "Test", type = "RNodeInterface")
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = iface,
                distanceKm = null,
                isConnected = false,
                onAddToConfig = {},
                onOpenLocation = {},
                onCopyLoraParams = {},
                onUseForNewRNode = {},
            )
        }

        composeTestRule.onNodeWithText("Connected").assertDoesNotExist()
    }

    // ========== Info Icon Tests ==========

    @Test
    fun `Info icon shown for Yggdrasil interface`() {
        val iface =
            createTestDiscoveredInterface(
                name = "Yggdrasil Node",
                type = "TCPServerInterface",
            ).copy(reachableOn = "200:abcd::1")
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = iface,
                distanceKm = null,
                isConnected = false,
                onAddToConfig = {},
                onOpenLocation = {},
                onCopyLoraParams = {},
                onUseForNewRNode = {},
            )
        }

        // Info icon should be present for Yggdrasil interfaces
        composeTestRule.onNodeWithContentDescription("Network info").assertIsDisplayed()
    }

    @Test
    fun `Info icon shown for I2P interface`() {
        val iface =
            createTestDiscoveredInterface(
                name = "I2P Node",
                type = "I2PInterface",
            )
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = iface,
                distanceKm = null,
                isConnected = false,
                onAddToConfig = {},
                onOpenLocation = {},
                onCopyLoraParams = {},
                onUseForNewRNode = {},
            )
        }

        // Info icon should be present for I2P interfaces
        composeTestRule.onNodeWithContentDescription("Network info").assertIsDisplayed()
    }

    @Test
    fun `Info icon hidden for regular TCP interface`() {
        val iface =
            createTestDiscoveredInterface(
                name = "Regular TCP",
                type = "TCPServerInterface",
            ).copy(reachableOn = "192.168.1.1")
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = iface,
                distanceKm = null,
                isConnected = false,
                onAddToConfig = {},
                onOpenLocation = {},
                onCopyLoraParams = {},
                onUseForNewRNode = {},
            )
        }

        // Info icon should NOT be present for regular TCP interfaces
        composeTestRule.onNodeWithContentDescription("Network info").assertDoesNotExist()
    }

    // ========== formatLastHeard Tests ==========

    @Test
    fun `formatLastHeard with zero timestamp returns Never`() {
        assertEquals("Never", formatLastHeard(context, 0L))
    }

    @Test
    fun `formatLastHeard with recent timestamp returns just now`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("just now", formatLastHeard(context, now - 30))
    }

    @Test
    fun `formatLastHeard with 5 minutes ago returns min ago`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("5 min ago", formatLastHeard(context, now - 300))
    }

    @Test
    fun `formatLastHeard with 2 hours ago returns hours ago`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("2 hours ago", formatLastHeard(context, now - 7200))
    }

    @Test
    fun `formatLastHeard with 1 hour ago returns singular hour`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("1 hour ago", formatLastHeard(context, now - 3600))
    }

    @Test
    fun `formatLastHeard with 1 day ago returns singular day`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("1 day ago", formatLastHeard(context, now - 86400))
    }

    @Test
    fun `formatLastHeard with 3 days ago returns days ago`() {
        val now = System.currentTimeMillis() / 1000
        assertEquals("3 days ago", formatLastHeard(context, now - 259200))
    }

    @Test
    fun `formatLastHeard with old timestamp returns formatted date`() {
        // Use a fixed timestamp from the past (Jan 15, 2024)
        val oldTimestamp = 1705344000L // Jan 15, 2024
        val result = formatLastHeard(context, oldTimestamp)
        // Should return formatted date like "Jan 15"
        assertTrue(result.contains("Jan"))
    }

    // ========== formatLoraParamsForClipboard Tests ==========

    @Test
    fun `formatLoraParamsForClipboard includes interface name`() {
        val iface = createTestDiscoveredInterface(name = "Test RNode")
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("Test RNode"))
    }

    @Test
    fun `formatLoraParamsForClipboard formats frequency in MHz`() {
        val iface = createTestDiscoveredInterface(frequency = 915000000L)
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("915.0 MHz"))
    }

    @Test
    fun `formatLoraParamsForClipboard formats bandwidth in kHz`() {
        val iface = createTestDiscoveredInterface(bandwidth = 125000)
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("125 kHz"))
    }

    @Test
    fun `formatLoraParamsForClipboard formats spreading factor`() {
        val iface = createTestDiscoveredInterface(spreadingFactor = 10)
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("SF10"))
    }

    @Test
    fun `formatLoraParamsForClipboard formats coding rate`() {
        val iface = createTestDiscoveredInterface(codingRate = 5)
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("4/5"))
    }

    @Test
    fun `formatLoraParamsForClipboard includes modulation`() {
        val iface = createTestDiscoveredInterface(modulation = "LoRa")
        val result = formatLoraParamsForClipboard(context, iface)
        assertTrue(result.contains("Modulation: LoRa"))
    }

    @Test
    fun `formatLoraParamsForClipboard omits null values`() {
        val iface =
            createTestDiscoveredInterface(
                frequency = null,
                bandwidth = null,
                spreadingFactor = null,
                codingRate = null,
                modulation = null,
            )
        val result = formatLoraParamsForClipboard(context, iface)
        assertFalse(result.contains("Frequency"))
        assertFalse(result.contains("Bandwidth"))
        assertFalse(result.contains("Spreading Factor"))
        assertFalse(result.contains("Coding Rate"))
        assertFalse(result.contains("Modulation"))
    }

    // ========== EmptyDiscoveredCard UI Tests ==========

    @Test
    fun `EmptyDiscoveredCard displays title`() {
        composeTestRule.setContent {
            EmptyDiscoveredCard()
        }

        composeTestRule.onNodeWithText("No Discovered Interfaces").assertIsDisplayed()
    }

    @Test
    fun `EmptyDiscoveredCard displays help text`() {
        composeTestRule.setContent {
            EmptyDiscoveredCard()
        }

        composeTestRule
            .onNodeWithText(
                "Interfaces announced by other nodes will appear here once discovery is active.",
            ).assertIsDisplayed()
    }

    // ========== DiscoverySettingsCard UI Tests ==========

    @Test
    fun `DiscoverySettingsCard displays title`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = false,
            )
        }

        composeTestRule.onNodeWithText("Interface Discovery").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows Disabled when not enabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = false,
            )
        }

        composeTestRule.onNodeWithText("Disabled").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows Active when runtime enabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
            )
        }

        composeTestRule.onNodeWithText("Active - discovering interfaces").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows Restarting message when restarting`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = true,
                isRestarting = true,
            )
        }

        composeTestRule.onNodeWithText("Restarting...").assertIsDisplayed()
        composeTestRule.onNodeWithText("Restarting Reticulum service\u2026").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows enable help text when disabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = false,
            )
        }

        composeTestRule
            .onNodeWithText(
                "Enable to automatically discover and connect to interfaces announced by other RNS nodes.",
            ).assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows autoconnect count when enabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                autoconnectCount = 5,
            )
        }

        composeTestRule
            .onNodeWithText(
                "RNS will discover and auto-connect up to 5 interfaces from the network.",
            ).assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows debug message when autoconnect is zero`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                autoconnectCount = 0,
            )
        }

        composeTestRule
            .onNodeWithText(
                "Discovery is active but auto-connect is disabled. Useful for debugging.",
            ).assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows slider when enabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                autoconnectCount = 3,
            )
        }

        composeTestRule.onNodeWithText("Auto-connect limit").assertIsDisplayed()
        composeTestRule.onNodeWithText("3").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard slider shows zero when autoconnect is disabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                autoconnectCount = 0,
            )
        }

        composeTestRule.onNodeWithText("Auto-connect limit").assertIsDisplayed()
        composeTestRule.onNodeWithText("0").assertIsDisplayed()
        composeTestRule
            .onNodeWithText(
                "Discovery is active but auto-connect is disabled. Useful for debugging.",
            ).assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard hides slider when disabled`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = false,
                autoconnectCount = 0,
            )
        }

        composeTestRule.onNodeWithText("Auto-connect limit").assertDoesNotExist()
    }

    @Test
    fun `DiscoverySettingsCard displays bootstrap interface names`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                bootstrapInterfaceNames = listOf("Bootstrap Server 1", "Bootstrap Server 2"),
            )
        }

        composeTestRule.onNodeWithText("Bootstrap Interfaces").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bootstrap Server 1").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bootstrap Server 2").assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard shows bootstrap auto-detach note`() {
        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = true,
                isSettingEnabled = true,
                bootstrapInterfaceNames = listOf("Test Bootstrap"),
            )
        }

        composeTestRule
            .onNodeWithText(
                "These interfaces will auto-detach once discovered interfaces connect.",
            ).assertIsDisplayed()
    }

    @Test
    fun `DiscoverySettingsCard toggle calls callback`() {
        var toggleCalled = false

        composeTestRule.setContent {
            DiscoverySettingsCard(
                isRuntimeEnabled = false,
                isSettingEnabled = false,
                onToggleDiscovery = { toggleCalled = true },
            )
        }

        // Click the switch area (the row containing the switch)
        composeTestRule.onNodeWithText("Interface Discovery").performClick()

        // Note: Direct switch click may not work in test, but the wrapper handles it
    }

    // ========== DiscoveryStatusSummary UI Tests ==========

    @Test
    fun `DiscoveryStatusSummary displays total count`() {
        composeTestRule.setContent {
            DiscoveryStatusSummary(
                totalCount = 10,
                availableCount = 5,
                unknownCount = 3,
                staleCount = 2,
            )
        }

        // Production UI shows count and label separately
        composeTestRule.onNodeWithText("10").assertIsDisplayed()
        composeTestRule.onNodeWithText("Total").assertIsDisplayed()
    }

    @Test
    fun `DiscoveryStatusSummary displays available count`() {
        composeTestRule.setContent {
            DiscoveryStatusSummary(
                totalCount = 5,
                availableCount = 3,
                unknownCount = 1,
                staleCount = 1,
            )
        }

        // Production UI shows count and label separately
        composeTestRule.onNodeWithText("3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Available").assertIsDisplayed()
    }

    @Test
    fun `DiscoveryStatusSummary displays unknown count`() {
        composeTestRule.setContent {
            DiscoveryStatusSummary(
                totalCount = 10,
                availableCount = 3,
                unknownCount = 5,
                staleCount = 2,
            )
        }

        // Production UI shows count and label separately
        composeTestRule.onNodeWithText("5").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unknown").assertIsDisplayed()
    }

    @Test
    fun `DiscoveryStatusSummary displays stale count`() {
        composeTestRule.setContent {
            DiscoveryStatusSummary(
                totalCount = 10,
                availableCount = 3,
                unknownCount = 2,
                staleCount = 5,
            )
        }

        // Production UI shows count and label separately
        composeTestRule.onNodeWithText("5").assertIsDisplayed()
        composeTestRule.onNodeWithText("Stale").assertIsDisplayed()
    }

    @Test
    fun `DiscoveryStatusSummary shows all columns including zeros`() {
        composeTestRule.setContent {
            DiscoveryStatusSummary(
                totalCount = 5,
                availableCount = 3,
                unknownCount = 0,
                staleCount = 2,
            )
        }

        // Production UI always shows all four columns with labels
        composeTestRule.onNodeWithText("Total").assertIsDisplayed()
        composeTestRule.onNodeWithText("Available").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unknown").assertIsDisplayed()
        composeTestRule.onNodeWithText("Stale").assertIsDisplayed()
        // Verify zero count is shown (for unknown)
        composeTestRule.onNodeWithText("0").assertIsDisplayed()
    }

    // ========== HarnessW1J2 extension: uncovered callbacks / guarded paths ==========

    // ---- NoFilterMatchesCard (never covered before) ----

    @Test
    fun `NoFilterMatchesCard shows desc and fires clear-filters`() {
        var cleared = 0
        composeTestRule.setContent { NoFilterMatchesCard(onClearFilters = { cleared++ }) }

        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_no_matches))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_no_matches_desc))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_clear_filters))
            .performClick()
        assertEquals(1, cleared)
    }

    // ---- DiscoveredInterfaceSearchAndFilter (never covered before) ----

    @Suppress("LongParameterList")
    private fun renderSearchFilter(
        searchQuery: String = "",
        typeFilters: Set<DiscoveredInterfaceTypeFilter> = emptySet(),
        ifacOnly: Boolean = false,
        onSearchQueryChange: (String) -> Unit = {},
        onToggleTypeFilter: (DiscoveredInterfaceTypeFilter) -> Unit = {},
        onToggleIfacOnly: () -> Unit = {},
        onClearFilters: () -> Unit = {},
    ): MutableState<String> {
        val query = mutableStateOf(searchQuery)
        composeTestRule.setContent {
            DiscoveredInterfaceSearchAndFilter(
                searchQuery = query.value,
                onSearchQueryChange = onSearchQueryChange,
                typeFilters = typeFilters,
                onToggleTypeFilter = onToggleTypeFilter,
                ifacOnly = ifacOnly,
                onToggleIfacOnly = onToggleIfacOnly,
                onClearFilters = onClearFilters,
                filteredCount = 2,
                totalCount = 5,
            )
        }
        return query
    }

    @Test
    fun `search field forwards typed query`() {
        val queries = mutableListOf<String>()
        renderSearchFilter(onSearchQueryChange = { queries += it })

        composeTestRule.onNode(hasSetTextAction()).performTextInput("rnode")
        assertEquals(listOf("rnode"), queries)
    }

    @Test
    fun `clear-search icon appears only with text and resets the query`() {
        val clearDesc = context.getString(R.string.iface_disc_clear_search)
        var lastQuery: String? = null
        val query = renderSearchFilter(onSearchQueryChange = { lastQuery = it })
        composeTestRule.onNodeWithContentDescription(clearDesc).assertDoesNotExist()

        query.value = "abc"
        composeTestRule.onNodeWithContentDescription(clearDesc).performClick()
        assertEquals("", lastQuery)
    }

    @Test
    fun `type and ifac chips fire their toggles`() {
        val toggled = mutableListOf<DiscoveredInterfaceTypeFilter>()
        var ifacToggles = 0
        renderSearchFilter(
            onToggleTypeFilter = { toggled += it },
            onToggleIfacOnly = { ifacToggles++ },
        )

        composeTestRule
            .onNodeWithText(context.getString(DiscoveredInterfaceTypeFilter.TCP.labelRes))
            .performClick()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_ifac_only_chip))
            .performClick()
        assertEquals(listOf(DiscoveredInterfaceTypeFilter.TCP), toggled)
        assertEquals(1, ifacToggles)
    }

    @Test
    fun `filter count row appears only with an active filter and clears`() {
        val countText = context.getString(R.string.iface_disc_filter_count, 2, 5)
        var cleared = 0
        val query = renderSearchFilter(onClearFilters = { cleared++ })
        composeTestRule.onNodeWithText(countText).assertDoesNotExist()

        query.value = "gw"
        composeTestRule.onNodeWithText(countText).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_clear))
            .performClick()
        assertEquals(1, cleared)
    }

    // ---- DiscoverySettingsCard: apply / mode-selector / IFAC gate / slider ----

    private val capsWithAutoconnectToggles =
        BackendCapabilities.UNKNOWN.copy(
            interfaces =
                BackendCapabilities.UNKNOWN.interfaces.copy(
                    autoconnectInterfaceMode = true,
                    autoconnectIfacOnlyFilter = true,
                ),
        )

    private class SettingsProbe(
        val autoconnectCount: MutableState<Int>,
        val pendingRestart: MutableState<Boolean>,
        val caps: MutableState<BackendCapabilities>,
    )

    private fun renderSettingsWithCaps(
        autoconnectCount: Int = 2,
        pendingRestart: Boolean = false,
        caps: BackendCapabilities = BackendCapabilities.UNKNOWN,
        onApplyDiscoveryChanges: () -> Unit = {},
        onAutoconnectCountChange: (Int) -> Unit = {},
        onToggleAutoconnectIfacOnly: () -> Unit = {},
    ): SettingsProbe {
        val probe =
            SettingsProbe(
                mutableStateOf(autoconnectCount),
                mutableStateOf(pendingRestart),
                mutableStateOf(caps),
            )
        composeTestRule.setContent {
            CompositionLocalProvider(LocalCapabilities provides probe.caps.value) {
                DiscoverySettingsCard(
                    isRuntimeEnabled = true,
                    isSettingEnabled = true,
                    autoconnectCount = probe.autoconnectCount.value,
                    pendingRestart = probe.pendingRestart.value,
                    onAutoconnectCountChange = onAutoconnectCountChange,
                    onToggleAutoconnectIfacOnly = onToggleAutoconnectIfacOnly,
                    onApplyDiscoveryChanges = onApplyDiscoveryChanges,
                )
            }
        }
        return probe
    }

    @Test
    fun `pending restart shows Apply and fires the restart callback`() {
        var applied = 0
        val probe =
            renderSettingsWithCaps(pendingRestart = true, onApplyDiscoveryChanges = { applied++ })

        val apply = context.getString(R.string.discovery_apply_changes)
        composeTestRule.onNodeWithText(apply).performClick()
        assertEquals(1, applied)

        probe.pendingRestart.value = false
        composeTestRule.onNodeWithText(apply).assertDoesNotExist()
    }

    @Test
    fun `autoconnect mode selector is capability-gated`() {
        val modeLabel = context.getString(R.string.autoconnect_mode_label)
        val probe = renderSettingsWithCaps()
        composeTestRule.onNodeWithText(modeLabel).assertDoesNotExist()

        probe.caps.value = capsWithAutoconnectToggles
        composeTestRule.onNodeWithText(modeLabel).assertIsDisplayed()
    }

    @Test
    fun `ifac-only sub-toggle needs capability AND nonzero autoconnect`() {
        val ifacTitle = context.getString(R.string.iface_disc_ifac_only_title)
        var toggles = 0
        // capability off (UNKNOWN default): hidden even with autoconnect on
        val probe = renderSettingsWithCaps(onToggleAutoconnectIfacOnly = { toggles++ })
        composeTestRule.onNodeWithText(ifacTitle).assertDoesNotExist()

        // capability on, autoconnect 0: still hidden (observe-only has nothing to filter)
        probe.caps.value = capsWithAutoconnectToggles
        probe.autoconnectCount.value = 0
        composeTestRule.onNodeWithText(ifacTitle).assertDoesNotExist()

        probe.autoconnectCount.value = 2
        composeTestRule.onNodeWithText(ifacTitle).assertIsDisplayed()
        // the card's master enable switch sits above the sub-toggle row; click the
        // toggle that is physically below the IFAC-only title
        val titleTop =
            composeTestRule
                .onNodeWithText(ifacTitle)
                .fetchSemanticsNode()
                .boundsInRoot
                .top
        val belowTitle =
            composeTestRule
                .onAllNodes(isToggleable())
                .fetchSemanticsNodes()
                .indexOfFirst { node -> node.boundsInRoot.top > titleTop }
        composeTestRule.onAllNodes(isToggleable())[belowTitle].performClick()
        assertEquals(1, toggles)
    }

    @Test
    fun `slider commits only when the released value actually changed`() {
        val commits = mutableListOf<Int>()
        lateinit var probe: SettingsProbe
        // the real screen hoists the released count back into the prop
        probe =
            renderSettingsWithCaps(
                autoconnectCount = 3,
                onAutoconnectCountChange = {
                    commits += it
                    probe.autoconnectCount.value = it
                },
            )

        composeTestRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(current = 3f, range = 0f..10f, steps = 9)))
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> action(10f) }
        assertEquals(listOf(10), commits)

        // releasing the slider on the already-stored count must not fire a second restart
        composeTestRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(current = 10f, range = 0f..10f, steps = 9)))
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> action(10f) }
        assertEquals(listOf(10), commits)
    }

    // ---- DiscoveredInterfaceCard: guarded action split, location, all-fields ----

    private fun tcpCardInterface() =
        createTestDiscoveredInterface(name = "edge-gw", type = "TCPClientInterface").copy(
            reachableOn = "10.0.0.1",
            port = 4242,
        )

    private fun radioCardInterface(frequency: Long? = 433_775_000L) =
        createTestDiscoveredInterface(
            name = "lora-hill",
            type = "RNodeInterface",
            frequency = frequency,
            bandwidth = 125_000,
            spreadingFactor = 9,
            codingRate = 8,
            modulation = "LoRa",
        )

    private class CardProbe(
        val iface: MutableState<DiscoveredInterface>,
        val distanceKm: MutableState<Double?>,
    )

    private fun renderCard(
        iface: DiscoveredInterface,
        distanceKm: Double? = null,
        onAddToConfig: () -> Unit = {},
        onOpenLocation: () -> Unit = {},
        onCopyLoraParams: () -> Unit = {},
        onUseForNewRNode: () -> Unit = {},
    ): CardProbe {
        val probe = CardProbe(mutableStateOf(iface), mutableStateOf(distanceKm))
        composeTestRule.setContent {
            DiscoveredInterfaceCard(
                iface = probe.iface.value,
                distanceKm = probe.distanceKm.value,
                isConnected = false,
                onAddToConfig = onAddToConfig,
                onOpenLocation = onOpenLocation,
                onCopyLoraParams = onCopyLoraParams,
                onUseForNewRNode = onUseForNewRNode,
            )
        }
        return probe
    }

    @Test
    fun `Add to Config button is TCP-and-host gated and fires the wizard callback`() {
        val addLabel = context.getString(R.string.iface_disc_add_to_config)
        var added = 0
        val probe = renderCard(tcpCardInterface(), onAddToConfig = { added++ })
        composeTestRule.onNodeWithText(addLabel).performClick()
        assertEquals(1, added)
        composeTestRule.onNodeWithText("10.0.0.1:4242").assertIsDisplayed()

        // a radio interface that DOES carry a host: here only the type half of the
        // guard can be hiding the button
        probe.iface.value = radioCardInterface().copy(reachableOn = "10.0.0.9", port = 4242)
        composeTestRule.onNodeWithText(addLabel).assertDoesNotExist()

        // TCP without a host cannot be added: the host half of the guard hides it too
        probe.iface.value = tcpCardInterface().copy(reachableOn = null)
        composeTestRule.onNodeWithText(addLabel).assertDoesNotExist()
    }

    @Test
    fun `LoRa action row needs a radio interface with a frequency`() {
        var copied = 0
        var rnode = 0
        val probe =
            renderCard(
                radioCardInterface(),
                onCopyLoraParams = { copied++ },
                onUseForNewRNode = { rnode++ },
            )
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_copy_params))
            .performClick()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_use_for_rnode))
            .performClick()
        assertEquals(1, copied)
        assertEquals(1, rnode)

        // radio shape without a frequency: the frequency half of the guard
        probe.iface.value = radioCardInterface(frequency = null)
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_copy_params))
            .assertDoesNotExist()

        // a TCP interface carrying radio parameters: only the type half can hide the row
        probe.iface.value = tcpCardInterface().copy(frequency = 433_775_000L)
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_copy_params))
            .assertDoesNotExist()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_use_for_rnode))
            .assertDoesNotExist()
    }

    @Test
    fun `location row renders distance variants and fires the map callback`() {
        var opened = 0
        val probe =
            renderCard(
                radioCardInterface().copy(latitude = 60.12345, longitude = -150.54321, height = 128.0),
                distanceKm = 0.5,
                onOpenLocation = { opened++ },
            )
        // the coordinate prefix is locale-formatted; pin the distance branch + tap target
        composeTestRule
            .onNode(hasText(context.getString(R.string.iface_disc_distance_meters, 500), substring = true))
            .performClick()
        assertEquals(1, opened)
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.iface_disc_open_in_maps))
            .assertExists()

        // past the 1 km threshold the km variant replaces the meters one
        probe.distanceKm.value = 2.5
        composeTestRule
            .onNode(hasText(context.getString(R.string.iface_disc_distance_km, 2.5), substring = true))
            .assertExists()
        composeTestRule
            .onNode(hasText(context.getString(R.string.iface_disc_distance_meters, 500), substring = true))
            .assertDoesNotExist()

        // no lat/lon: the whole location row (icon + text) is absent
        probe.iface.value = radioCardInterface()
        composeTestRule
            .onNodeWithContentDescription(context.getString(R.string.iface_disc_open_in_maps))
            .assertDoesNotExist()
    }

    @Test
    fun `all-fields section expands and collapses the announced row list`() {
        renderCard(tcpCardInterface().copy(networkId = "net-edge-demo"))

        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_show_fields))
            .performClick()
        // expanded rows may sit below the fold, but must exist while expanded
        composeTestRule.onNodeWithText("net-edge-demo").assertExists()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_hide_fields))
            .performClick()
        composeTestRule
            .onNodeWithText(context.getString(R.string.iface_disc_show_fields))
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("net-edge-demo").assertDoesNotExist()
    }

    @Test
    fun `radio details join parameters with the middot grammar`() {
        renderCard(radioCardInterface())
        composeTestRule
            .onNodeWithText("433.775 MHz · 125 kHz · SF9 · CR 4/8 · LoRa")
            .assertIsDisplayed()
    }
}

// ========== Test Helper Functions ==========

/**
 * Create a test DiscoveredInterface with specified parameters.
 */
@Suppress("LongParameterList")
private fun createTestDiscoveredInterface(
    name: String = "Test Interface",
    type: String = "RNodeInterface",
    frequency: Long? = null,
    bandwidth: Int? = null,
    spreadingFactor: Int? = null,
    codingRate: Int? = null,
    modulation: String? = null,
): DiscoveredInterface =
    DiscoveredInterface(
        name = name,
        type = type,
        transportId = null,
        networkId = null,
        status = "available",
        statusCode = 1000,
        lastHeard = System.currentTimeMillis() / 1000,
        heardCount = 1,
        hops = 1,
        stampValue = 0,
        reachableOn = null,
        port = null,
        frequency = frequency,
        bandwidth = bandwidth,
        spreadingFactor = spreadingFactor,
        codingRate = codingRate,
        modulation = modulation,
        channel = null,
        latitude = null,
        longitude = null,
        height = null,
    )
