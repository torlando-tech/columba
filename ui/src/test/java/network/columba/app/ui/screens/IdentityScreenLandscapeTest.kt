package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.BleConnectionsUiState
import network.columba.app.viewmodel.DebugInfo
import network.columba.app.viewmodel.InterfaceInfo
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config


/**
 * Layer C of the UI extraction harness for [IdentityScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the short-landscape contract - a
 * 640x320 dp window, the height phone landscape gives you with the navigation bar taken.
 *
 * Five stacked cards plus 100 dp of navigation-bar spacer in 320 dp of height means almost
 * everything starts below the fold. This screen has no compact-height responsive branch to
 * fall back on - unlike ContactsScreen's collapsing filter row, everything here survives only
 * because the column scrolls - so both halves of the contract need pinning: the fixed top
 * bar's back action inside the window, and the bottom-most content row (Test Actions)
 * reachable by scrolling the column. A refactor that swaps the scrollable column for a plain
 * one leaves every Layer A/B assertion green while the bottom half of the screen becomes
 * unreachable on a rotated phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
class IdentityScreenLandscapeTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun shortLandscape_backActionStaysWithinWindow() {
        renderInShortLandscape()

        assertWithinWindow(composeTestRule.onNodeWithContentDescription("Back"))
    }

    @Test
    fun shortLandscape_lastContentRowScrollsIntoWindow() {
        renderInShortLandscape()

        // Pull the bottom-most content row into its scroll column's viewport.
        composeTestRule.onNodeWithText(TEST_ACTION_LABEL).performScrollTo()

        composeTestRule.onNodeWithText(TEST_ACTION_LABEL).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(TEST_ACTION_LABEL))
    }

    private fun renderInShortLandscape() {
        composeTestRule.setContent {
            withWindowHeightDp(WINDOW_HEIGHT_DP) {
                IdentityScreen(
                    debugInfo =
                        DebugInfo(
                            isLoading = false,
                            initialized = true,
                            interfaces =
                                listOf(
                                    InterfaceInfo(name = "RNode LoRa", type = "ColumbaRNodeInterface", online = true),
                                    InterfaceInfo(name = "TCP Client", type = "TCPClientInterface", online = false),
                                ),
                        ),
                    networkStatus = "Unknown",
                    isSharedInstance = false,
                    sharedInstanceOnline = false,
                    testResult = null,
                    isRestarting = false,
                    bleConnectionsState =
                        BleConnectionsUiState.Success(
                            connections = emptyList(),
                            totalConnections = 0,
                            centralConnections = 0,
                            peripheralConnections = 0,
                        ),
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    private companion object {
        const val WINDOW_HEIGHT_DP = 320

        const val TEST_ACTION_LABEL = "Send Test Announce"
    }
}
