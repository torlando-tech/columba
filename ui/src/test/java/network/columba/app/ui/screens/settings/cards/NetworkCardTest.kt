package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for NetworkCard composable using Robolectric.
 * Tests the transport node toggle, buttons, and conditional interface management.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NetworkCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Header and Content Tests ==========

    @Test
    fun networkCard_displaysHeader() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Network").assertIsDisplayed()
    }

    @Test
    fun networkCard_displaysNetworkStatusDescription() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then
        composeTestRule
            .onNodeWithText(
                "Monitor your Reticulum network status, active interfaces, BLE connections, and connection diagnostics.",
            ).assertIsDisplayed()
    }

    @Test
    fun networkCard_displaysInterfaceDescription_whenNotSharedInstance() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = false,
            )
        }

        // Then
        composeTestRule
            .onNodeWithText(
                "Configure how your device connects to the Reticulum network. " +
                    "Add TCP connections, auto-discovery, LoRa (via RNode), or BLE interfaces.",
            ).assertIsDisplayed()
    }

    // Transport Node toggle tests moved to AdvancedCardTest — the toggle now lives
    // on the Advanced settings card between RNode Flasher and About.

    // ========== View Network Status Button Tests ==========

    @Test
    fun viewNetworkStatusButton_isDisplayed() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("View Network Status").assertIsDisplayed()
    }

    @Test
    fun viewNetworkStatusButton_isEnabled() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("View Network Status").assertIsEnabled()
    }

    @Test
    fun viewNetworkStatusButton_callsCallback() {
        // Given
        var clicked = false
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = { clicked = true },
                onManageInterfaces = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("View Network Status").performClick()

        // Then
        assertTrue("onViewStatus callback should be called", clicked)
    }

    @Test
    fun viewNetworkStatusButton_alwaysEnabled_whenSharedInstance() {
        // When - Using shared instance (which normally disables some things)
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = true,
                sharedInstanceOnline = true,
            )
        }

        // Then - View Network Status should always be enabled
        composeTestRule.onNodeWithText("View Network Status").assertIsEnabled()
    }

    // ========== Manage Interfaces Button Tests ==========

    @Test
    fun manageInterfacesButton_isDisplayed() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Manage Interfaces").assertIsDisplayed()
    }

    @Test
    fun manageInterfacesButton_isEnabled_whenNotSharedInstance() {
        // When
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = false,
            )
        }

        // Then
        composeTestRule.onNodeWithText("Manage Interfaces").assertIsEnabled()
    }

    @Test
    fun manageInterfacesButton_callsCallback() {
        // Given
        var clicked = false
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = { clicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithText("Manage Interfaces").performClick()

        // Then
        assertTrue("onManageInterfaces callback should be called", clicked)
    }

    // ========== Shared Instance Tests ==========

    @Test
    fun manageInterfacesButton_disabled_whenSharedInstanceOnline() {
        // When - Using shared instance that is online
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = true,
                sharedInstanceOnline = true,
            )
        }

        // Then - Button should be disabled
        composeTestRule.onNodeWithText("Manage Interfaces").assertIsNotEnabled()
    }

    @Test
    fun manageInterfacesButton_enabled_whenSharedInstanceOffline() {
        // When - Shared instance went offline (using own instance now)
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = true,
                sharedInstanceOnline = false,
            )
        }

        // Then - Button should be enabled because we're using our own instance
        composeTestRule.onNodeWithText("Manage Interfaces").assertIsEnabled()
    }

    @Test
    fun sharedInstance_displaysDisabledDescription() {
        // When - Using shared instance that is online
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = true,
                sharedInstanceOnline = true,
            )
        }

        // Then - Should display disabled message
        composeTestRule
            .onNodeWithText(
                "Interface management is disabled while using a shared system instance.",
            ).assertIsDisplayed()
    }

    @Test
    fun sharedInstanceOffline_displaysNormalDescription() {
        // When - Shared instance is offline (fallback to own instance)
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
                isSharedInstance = true,
                sharedInstanceOnline = false,
            )
        }

        // Then - Should display normal interface description
        composeTestRule
            .onNodeWithText(
                "Configure how your device connects to the Reticulum network. " +
                    "Add TCP connections, auto-discovery, LoRa (via RNode), or BLE interfaces.",
            ).assertIsDisplayed()
    }

    @Test
    fun manageInterfacesButton_noCallbackWhenDisabled() {
        // Given
        var clickCount = 0
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = { clickCount++ },
                isSharedInstance = true,
                sharedInstanceOnline = true,
            )
        }

        // When - Try to click disabled button
        composeTestRule.onNodeWithText("Manage Interfaces").performClick()

        // Then - Callback should not be called because button is disabled
        assertEquals("Callback should not be called when button is disabled", 0, clickCount)
    }

    // ========== Default Values Tests ==========

    @Test
    fun networkCard_withAllDefaultValues_displaysCorrectly() {
        // When - Use all defaults
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = {},
            )
        }

        // Then - All key elements should be displayed (Transport Node was moved
        // to AdvancedCard and its assertion lives in AdvancedCardTest now).
        composeTestRule.onNodeWithText("Network").assertIsDisplayed()
        composeTestRule.onNodeWithText("View Network Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Manage Interfaces").assertIsDisplayed()
    }

    // ========== Callback Invocation Count Tests ==========

    @Test
    fun viewNetworkStatusButton_callbackCalledOnce() {
        // Given
        var clickCount = 0
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = { clickCount++ },
                onManageInterfaces = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("View Network Status").performClick()

        // Then
        assertEquals("Callback should be called exactly once", 1, clickCount)
    }

    @Test
    fun manageInterfacesButton_callbackCalledOnce() {
        // Given
        var clickCount = 0
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = true,
                onExpandedChange = {},
                onViewStatus = {},
                onManageInterfaces = { clickCount++ },
            )
        }

        // When
        composeTestRule.onNodeWithText("Manage Interfaces").performClick()

        // Then
        assertEquals("Callback should be called exactly once", 1, clickCount)
    }

    // ========== Issue 127: seams the tests above never touched ==========

    /**
     * `onBleConnections` (`NetworkCard.kt:45`, invoked at `:117`) is the card's third route and had no test
     * at all: the node is located by its clickable box rather than by a text match, because the label inside
     * the row is a different, non-clickable node and tapping that would prove nothing about the button.
     */
    @Test
    fun bleConnectionsButton_routesTheBleScreenOnceAndTouchesNothingElse() {
        var bleClicks = 0
        var statusClicks = 0
        var interfaceClicks = 0
        renderCard(
            onViewStatus = { statusClicks++ },
            onManageInterfaces = { interfaceClicks++ },
            onBleConnections = { bleClicks++ },
        )

        clickableRowWith(resText(R.string.settings_network_ble_connections)).performClick()

        assertEquals("onBleConnections should be called exactly once", 1, bleClicks)
        assertEquals("the BLE action must not also open the status route", 0, statusClicks)
        assertEquals("the BLE action must not also open the interface route", 0, interfaceClicks)
    }

    /**
     * The shared-instance guard (`NetworkCard.kt:51`) reaches the interface button alone:
     * `NetworkCard.kt:104` passes `enabled = !interfacesDisabled` only there, while the status and BLE
     * actions (`:83-98`, `:116-127`) carry no such argument. An extraction that hoisted the guard onto the
     * body, or applied it to the wrong button, is caught here and nowhere else.
     */
    @Test
    fun bleConnectionsButton_staysEnabled_whenInterfaceManagementIsDisabled() {
        renderCard(isSharedInstance = true, sharedInstanceOnline = true)

        clickableRowWith(resText(R.string.settings_network_manage_interfaces)).assertIsNotEnabled()
        clickableRowWith(resText(R.string.settings_network_ble_connections)).assertIsDisplayed().assertIsEnabled()
    }

    // ========== Expansion requests ==========

    /** The chevron is the card's only expansion affordance that is always painted; it sends the toggled value. */
    @Test
    fun expandedCard_collapseChevronRequestsCollapse() {
        val requests = mutableListOf<Boolean>()
        renderCard(isExpanded = true, onExpandedChange = { requests += it })

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(false), requests)
    }

    @Test
    fun collapsedCard_expandChevronRequestsExpansion() {
        val requests = mutableListOf<Boolean>()
        renderCard(isExpanded = false, onExpandedChange = { requests += it })

        composeTestRule
            .onNodeWithContentDescription(resText(R.string.collapsible_card_expand))
            .assertIsDisplayed()
            .performClick()

        assertEquals(listOf(true), requests)
    }

    /** The whole icon-plus-title row is clickable in `CollapsibleSettingsCard.kt:85-91`, not only the chevron. */
    @Test
    fun expandedCard_headerTitleRowClickRequestsCollapse() {
        val requests = mutableListOf<Boolean>()
        renderCard(isExpanded = true, onExpandedChange = { requests += it })

        clickableRowWith(resText(R.string.settings_network_title)).performClick()

        assertEquals(listOf(false), requests)
    }

    /**
     * The opening half of the same affordance: a header row that always sent `false` would pass
     * [expandedCard_headerTitleRowClickRequestsCollapse], both chevron tests and every golden, and a
     * collapsed card could then never be opened from the row a user reads as the tap target.
     */
    @Test
    fun collapsedCard_headerTitleRowClickRequestsExpansion() {
        val requests = mutableListOf<Boolean>()
        renderCard(isExpanded = false, onExpandedChange = { requests += it })

        clickableRowWith(resText(R.string.settings_network_title)).performClick()

        assertEquals(listOf(true), requests)
    }

    // ========== Guarded path: collapsed ==========

    /**
     * Collapsed, the body lives in an `AnimatedVisibility` that is not composed
     * (`CollapsibleSettingsCard.kt:136-145`), so all three routes are absent from the tree rather than
     * hidden behind it. Absence — not `assertIsNotDisplayed` — is what pins that the guard is the card's own
     * expansion state and not a paint-time clip an extraction could drop.
     */
    @Test
    fun collapsedCard_doesNotComposeItsDescriptionsOrAnyAction() {
        renderCard(isExpanded = false)

        composeTestRule.onNodeWithText(resText(R.string.settings_network_title)).assertIsDisplayed()
        listOf(
            resText(R.string.settings_network_status_description),
            resText(R.string.settings_network_interfaces_description),
            resText(R.string.settings_network_view_status),
            resText(R.string.settings_network_manage_interfaces),
            resText(R.string.settings_network_ble_connections),
        ).forEach { text -> composeTestRule.onNodeWithText(text).assertDoesNotExist() }
    }

    /**
     * The descriptions are copy, not affordances: tapping one must open no route and toggle nothing. This is
     * the seam an extraction breaks by wrapping the card body in the header's `clickable`.
     */
    @Test
    fun expandedCard_tappingADescriptionFiresNoCallback() {
        var statusClicks = 0
        var manageClicks = 0
        var bleClicks = 0
        val requests = mutableListOf<Boolean>()
        renderCard(
            onExpandedChange = { requests += it },
            onViewStatus = { statusClicks++ },
            onManageInterfaces = { manageClicks++ },
            onBleConnections = { bleClicks++ },
        )

        // Both descriptions, because the interfaces copy sits directly above the button whose route the
        // finding is about: wrapping the card body in the header's `clickable` is what makes a paragraph
        // pressable, and only the second tap catches a variant that does it to the interface block.
        listOf(
            resText(R.string.settings_network_status_description),
            resText(R.string.settings_network_interfaces_description),
        ).forEach { text ->
            composeTestRule.onNodeWithText(text).assertIsDisplayed().performClick()
            assertEquals(0, statusClicks)
            assertEquals(0, manageClicks)
            assertEquals(0, bleClicks)
        }
        assertEquals(emptyList<Boolean>(), requests)
    }

    // ========== Rig for the assertions above ==========

    /**
     * Renders the card with every seam defaulted, so a test names only the parameters its claim needs. The
     * strings the new assertions locate are resolved from resources instead of copied, which is what keeps
     * them honest against the values the layer-A goldens recorded.
     */
    private fun renderCard(
        isExpanded: Boolean = true,
        onExpandedChange: (Boolean) -> Unit = {},
        onViewStatus: () -> Unit = {},
        onManageInterfaces: () -> Unit = {},
        onBleConnections: () -> Unit = {},
        isSharedInstance: Boolean = false,
        sharedInstanceOnline: Boolean = true,
    ) {
        composeTestRule.setContent {
            NetworkCard(
                isExpanded = isExpanded,
                onExpandedChange = onExpandedChange,
                onViewStatus = onViewStatus,
                onManageInterfaces = onManageInterfaces,
                onBleConnections = onBleConnections,
                isSharedInstance = isSharedInstance,
                sharedInstanceOnline = sharedInstanceOnline,
            )
        }
        composeTestRule.waitForIdle()
    }

    /** The clickable node whose merged label is [label]; the label node itself is not clickable. */
    private fun clickableRowWith(label: String) = composeTestRule.onNode(hasClickAction() and hasText(label, substring = false))

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)
}
