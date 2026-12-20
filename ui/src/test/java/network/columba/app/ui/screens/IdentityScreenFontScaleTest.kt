package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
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
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): reachability at the largest
 * supported font scale.
 *
 * The screen stacks five cards in one `verticalScroll` column; at font scale 2 every card
 * grows and the Test Actions card - the bottom-most content and the screen's primary
 * verb ("Send Test Announce") - starts far below the fold. It must stay reachable by
 * scrolling that column (the back action in the fixed top bar must stay within the window
 * the whole time). Layers A and B run at the default scale and assert existence, which
 * passes just as happily for content no gesture can bring on screen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IdentityScreenFontScaleTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun fontScale2_backActionStaysWithinWindow() {
        renderAtFontScale2()

        assertWithinWindow(composeTestRule.onNodeWithContentDescription("Back"))
    }

    @Test
    fun fontScale2_lastContentRowScrollsIntoWindow() {
        renderAtFontScale2()

        // Pull the bottom-most content row into its scroll column's viewport.
        composeTestRule.onNodeWithText(TEST_ACTION_LABEL).performScrollTo()

        composeTestRule.onNodeWithText(TEST_ACTION_LABEL).assertIsDisplayed()
        assertWithinWindow(composeTestRule.onNodeWithText(TEST_ACTION_LABEL))
    }

    private fun renderAtFontScale2() {
        composeTestRule.setContent {
            WithFontScale(2f) {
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
        const val TEST_ACTION_LABEL = "Send Test Announce"
    }
}
