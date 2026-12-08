package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.test.RegisterComponentActivityRule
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
 * Layer B for MapSourcesCard UI component: state in → UI out, and every callback the card exposes.
 *
 * Tests cover:
 * - Card header and description display
 * - HTTP toggle states and interactions, including that HTTP stays switchable when it is the only source
 * - Marker-declutter toggle: both directions of `onMarkerDeclutterEnabledChange`, which was unwired in
 *   every test below until this harness pass
 * - Switch-to-parameter mapping, so a crossed wiring (`httpEnabled` driving the declutter switch) reddens
 * - Collapse/expand contract: the chevron, the header row, and what a collapsed card must hide
 * - Offline maps info display
 * - The no-source warning in both directions — the tests here only asserted its absence before this pass
 * - The RMSP toggle's absence while `RMSP_FEATURE_ENABLED` is false (`MapSourcesCard.kt:30`), which is what
 *   makes `rmspEnabled`, `rmspServerCount` and `onRmspEnabledChange` inert parameters today
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MapSourcesCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    // ========== Header and Description Tests ==========

    @Test
    fun mapSourcesCard_displaysHeader() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        composeTestRule.onNodeWithText("Map").assertIsDisplayed()
    }

    @Test
    fun mapSourcesCard_displaysDescription() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        composeTestRule.onNodeWithText(
            "Configure how map tiles are fetched. Offline maps take priority when available.",
        ).assertIsDisplayed()
    }

    @Test
    fun mapSourcesCard_displaysSectionHeaders() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        composeTestRule.onNodeWithText("Sources").assertIsDisplayed()
        composeTestRule.onNodeWithText("Settings").assertIsDisplayed()
    }

    // ========== HTTP Toggle Tests ==========

    @Test
    fun mapSourcesCard_displaysHttpToggle() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        // HTTP toggle is shown in the expanded content with title and description
        composeTestRule.onNodeWithText("HTTP (OpenFreeMap)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Fetch tiles from the internet").assertIsDisplayed()
        // HTTP toggle switch is the first switch (second is marker declutter)
        composeTestRule.onAllNodes(isToggleable())[0].assertIsDisplayed()
    }

    @Test
    fun mapSourcesCard_httpToggleShowsEnabled() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        // HTTP Switch should be on when httpEnabled = true
        composeTestRule.onAllNodes(isToggleable())[0].assertIsOn()
    }

    @Test
    fun mapSourcesCard_httpToggleCallsCallback() {
        var httpEnabledResult = true

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = { httpEnabledResult = it },
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true, // Allow disabling HTTP
            )
        }

        // Click on the Switch to toggle
        composeTestRule.onAllNodes(isToggleable())[0].performClick()

        assertFalse(httpEnabledResult)
    }

    @Test
    fun mapSourcesCard_httpCanBeDisabledEvenWhenOnlySource() {
        // HTTP can now be disabled even when it's the only source, because
        // MapScreen shows a helpful overlay explaining no map source is enabled
        var httpEnabledResult = true

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = { httpEnabledResult = it },
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = false, // No offline maps, but HTTP can still be disabled
            )
        }

        // Click to disable - should work now
        composeTestRule.onAllNodes(isToggleable())[0].performClick()

        // Callback should be called and HTTP should be disabled
        assertFalse("HTTP should be disabled after toggle", httpEnabledResult)
    }

    @Test
    fun mapSourcesCard_httpCanBeDisabledWhenOfflineMapsExist() {
        var httpEnabledResult = true

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = { httpEnabledResult = it },
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true, // Has offline maps, can disable HTTP
            )
        }

        composeTestRule.onAllNodes(isToggleable())[0].performClick()

        assertFalse(httpEnabledResult)
    }

    @Test
    fun mapSourcesCard_httpCanBeEnabledWhenDisabled() {
        var httpEnabledResult = false

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = { httpEnabledResult = it },
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        composeTestRule.onAllNodes(isToggleable())[0].performClick()

        assertTrue(httpEnabledResult)
    }

    // ========== Offline Maps Info Tests ==========

    @Test
    fun mapSourcesCard_displaysOfflineMapsInfo() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        composeTestRule.onAllNodesWithText(
            "Offline maps available - they will be used when location is covered",
        ).assertCountEquals(1)
    }

    @Test
    fun mapSourcesCard_hidesOfflineMapsInfoWhenNone() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = false,
            )
        }

        composeTestRule.onNodeWithText(
            "Offline maps available - they will be used when location is covered",
        ).assertDoesNotExist()
    }

    // ========== Warning Display Tests ==========

    @Test
    fun mapSourcesCard_hidesWarningWhenHttpEnabled() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = false,
            )
        }

        composeTestRule.onNodeWithText("No map tiles will load until a source is enabled or offline maps are downloaded")
            .assertDoesNotExist()
    }

    @Test
    fun mapSourcesCard_hidesWarningWhenOfflineMapsExist() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        composeTestRule.onNodeWithText("No map tiles will load until a source is enabled or offline maps are downloaded")
            .assertDoesNotExist()
    }

    // ========== Edge Case Tests ==========

    @Test
    fun mapSourcesCard_defaultRmspServerCountIsZero() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        // Should display without crashing with default rmspServerCount = 0
        composeTestRule.onNodeWithText("Map").assertIsDisplayed()
    }

    @Test
    fun mapSourcesCard_defaultHasOfflineMapsIsFalse() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        // Should not show offline maps info by default
        composeTestRule.onNodeWithText(
            "Offline maps available - they will be used when location is covered",
        ).assertDoesNotExist()
    }

    @Test
    fun mapSourcesCard_httpDisabledWithOfflineMapsShowsNoWarning() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        // No warning when offline maps are available
        composeTestRule.onNodeWithText("No map tiles will load until a source is enabled or offline maps are downloaded")
            .assertDoesNotExist()
    }

    @Test
    fun mapSourcesCard_bothTogglesWork() {
        var httpEnabled = true
        var rmspEnabled = false

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = httpEnabled,
                onHttpEnabledChange = { httpEnabled = it },
                rmspEnabled = rmspEnabled,
                onRmspEnabledChange = { rmspEnabled = it },
                hasOfflineMaps = true,
            )
        }

        // HTTP toggle should work (click the Switch in header)
        composeTestRule.onAllNodes(isToggleable())[0].performClick()
        assertFalse(httpEnabled)
    }

    @Test
    fun mapSourcesCard_switchToggle() {
        var toggledValue: Boolean? = null

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = { toggledValue = it },
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        // Click on the Switch to toggle
        composeTestRule.onAllNodes(isToggleable())[0].performClick()

        assertEquals(true, toggledValue)
    }

    // ========== Marker declutter toggle (the callback no test here reached) ==========

    @Test
    fun mapSourcesCard_declutterRowClickRequestsDisabled() {
        val declutterCalls = mutableListOf<Boolean>()

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                markerDeclutterEnabled = true,
                onMarkerDeclutterEnabledChange = { declutterCalls += it },
            )
        }

        // The row is the touch surface `MapSourceToggle` puts under `clickable` (MapSourcesCard.kt:177).
        composeTestRule.onNode(hasClickAction() and hasText(DECLUTTER_TITLE, substring = false)).performClick()

        assertEquals(listOf(false), declutterCalls)
    }

    @Test
    fun mapSourcesCard_declutterRowClickWhenOffRequestsEnabled() {
        val declutterCalls = mutableListOf<Boolean>()

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                markerDeclutterEnabled = false,
                onMarkerDeclutterEnabledChange = { declutterCalls += it },
            )
        }

        composeTestRule.onNode(hasClickAction() and hasText(DECLUTTER_TITLE, substring = false)).performClick()

        assertEquals(listOf(true), declutterCalls)
    }

    @Test
    fun mapSourcesCard_switchesTrackTheirOwnParameters() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                markerDeclutterEnabled = false,
                onMarkerDeclutterEnabledChange = {},
            )
        }

        // Two switches, in document order: HTTP then marker declutter. Each tracks its own parameter, so
        // one is on and the other off — a wiring that crossed them would show two equal states.
        val toggles = composeTestRule.onAllNodes(isToggleable())
        toggles.assertCountEquals(2)
        toggles[0].assertIsOn()
        toggles[1].assertIsOff()
    }

    // ========== Collapse / expand contract ==========

    @Test
    fun mapSourcesCard_collapseChevronClickRequestsCollapse() {
        val expansionRequests = mutableListOf<Boolean>()

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = { expansionRequests += it },
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        composeTestRule.onNodeWithContentDescription("Collapse").performClick()

        assertEquals(listOf(false), expansionRequests)
    }

    @Test
    fun mapSourcesCard_collapsedHeaderClickRequestsExpand() {
        val expansionRequests = mutableListOf<Boolean>()

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = false,
                onExpandedChange = { expansionRequests += it },
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
            )
        }

        // The header's icon+title row, not the chevron: `CollapsibleSettingsCard.kt:91` puts `clickable`
        // on it, so tapping the card title is a second way to open it.
        composeTestRule.onNode(hasClickAction() and hasText("Map", substring = false)).performClick()

        assertEquals(listOf(true), expansionRequests)
    }

    @Test
    fun mapSourcesCard_collapsedCardHidesBodyAndSwitches() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = false,
                onExpandedChange = {},
                httpEnabled = true,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = true,
            )
        }

        composeTestRule.onNodeWithText(DECLUTTER_TITLE).assertDoesNotExist()
        composeTestRule
            .onNodeWithText("Offline maps available - they will be used when location is covered")
            .assertDoesNotExist()
        composeTestRule.onAllNodes(isToggleable()).assertCountEquals(0)
    }

    // ========== No-source warning: the presence side ==========

    @Test
    fun mapSourcesCard_showsWarningAndItsIconWhenNoSourceIsEnabled() {
        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = {},
                rmspEnabled = false,
                onRmspEnabledChange = {},
                hasOfflineMaps = false,
            )
        }

        // Below the fold under Robolectric's stub text metrics, so existence and count — not
        // `assertIsDisplayed`: geometry is layer C's job, and this file's offline-maps tests already count
        // nodes rather than asserting display for the same reason (plan §2.1 item 1).
        composeTestRule.onAllNodesWithText(NO_SOURCES_WARNING).assertCountEquals(1)
        composeTestRule.onNodeWithContentDescription("Warning").assertExists()
    }

    @Test
    fun mapSourcesCard_rmspToggleNeverRendersWhileFeatureFlagIsOff() {
        val rmspCalls = mutableListOf<Boolean>()

        composeTestRule.setContent {
            MapSourcesCard(
                isExpanded = true,
                onExpandedChange = {},
                httpEnabled = false,
                onHttpEnabledChange = {},
                rmspEnabled = true,
                onRmspEnabledChange = { rmspCalls += it },
                rmspServerCount = 2,
                hasOfflineMaps = false,
            )
        }

        // `RMSP_FEATURE_ENABLED` is false (MapSourcesCard.kt:30), so none of the RMSP row's strings —
        // title, description or the resolved plural — compose at all, and an enabled `rmspEnabled` must
        // not hold the no-sources warning off either.
        composeTestRule.onNodeWithText("RMSP (Mesh Network)", substring = false).assertDoesNotExist()
        composeTestRule.onNodeWithText("2 servers available", substring = false).assertDoesNotExist()
        composeTestRule.onAllNodesWithText(NO_SOURCES_WARNING).assertCountEquals(1)
    }

    companion object {
        private const val DECLUTTER_TITLE = "Marker declutter"
        private const val NO_SOURCES_WARNING =
            "No map tiles will load until a source is enabled or offline maps are downloaded"
    }
}
