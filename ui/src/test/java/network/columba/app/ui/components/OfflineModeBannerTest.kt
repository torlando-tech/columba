package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavior contract for [OfflineModeBanner] (issue 027).
 *
 * The pure [shouldShowOfflineBanner] gate (kept from the pre-harness suite), and
 * the rendered contract on top of it: both offline statuses show their own copy
 * and fire `onReconnect` from the Reconnect button; the restarting state is the
 * guarded path — the button is gone, only the described spinner remains, so no
 * reconnect can be requested mid-restart; and the banner stays hidden while the
 * network is up or before onboarding completes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineModeBannerTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `shouldShowOfflineBanner returns true for SHUTDOWN`() {
        assertTrue(shouldShowOfflineBanner(NetworkStatus.SHUTDOWN))
    }

    @Test
    fun `shouldShowOfflineBanner returns true for ERROR`() {
        assertTrue(shouldShowOfflineBanner(NetworkStatus.ERROR("test error")))
    }

    @Test
    fun `shouldShowOfflineBanner returns false for READY`() {
        assertFalse(shouldShowOfflineBanner(NetworkStatus.READY))
    }

    @Test
    fun `shouldShowOfflineBanner returns false for CONNECTING`() {
        assertFalse(shouldShowOfflineBanner(NetworkStatus.CONNECTING))
    }

    @Test
    fun `shouldShowOfflineBanner returns false for INITIALIZING`() {
        assertFalse(shouldShowOfflineBanner(NetworkStatus.INITIALIZING))
    }

    @Test
    fun shutdownStatus_offersReconnectAndFiresCallback() {
        var reconnectInvoked = false
        composeRule.setContent {
            OfflineModeBanner(
                networkStatus = NetworkStatus.SHUTDOWN,
                isRestarting = false,
                onReconnect = { reconnectInvoked = true },
            )
        }

        composeRule.onNodeWithText("Columba is offline").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Reconnecting in progress").assertDoesNotExist()

        composeRule.onNodeWithText("Reconnect").performClick()

        assertTrue("the shutdown banner must expose a working Reconnect action", reconnectInvoked)
    }

    @Test
    fun errorStatus_showsErrorCopyAndFiresCallback() {
        var reconnectInvoked = false
        composeRule.setContent {
            OfflineModeBanner(
                networkStatus = NetworkStatus.ERROR(message = "interface down"),
                isRestarting = false,
                onReconnect = { reconnectInvoked = true },
            )
        }

        composeRule.onNodeWithText("Connection error").assertIsDisplayed()
        composeRule.onNodeWithText("Columba is offline").assertDoesNotExist()

        composeRule.onNodeWithText("Reconnect").performClick()

        assertTrue("the error banner must expose a working Reconnect action", reconnectInvoked)
    }

    @Test
    fun restarting_swapsReconnectForSpinner() {
        var reconnectInvoked = false
        composeRule.setContent {
            OfflineModeBanner(
                networkStatus = NetworkStatus.SHUTDOWN,
                isRestarting = true,
                onReconnect = { reconnectInvoked = true },
            )
        }

        composeRule.onNodeWithText("Reconnecting…").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Reconnecting in progress").assertIsDisplayed()
        composeRule.onNodeWithText("Reconnect").assertDoesNotExist()

        assertTrue("no reconnect callback may exist while a restart is in flight", !reconnectInvoked)
    }

    @Test
    fun readyStatus_hidesBanner() {
        composeRule.setContent {
            OfflineModeBanner(
                networkStatus = NetworkStatus.READY,
                isRestarting = false,
                onReconnect = {},
            )
        }

        composeRule.onNodeWithText("Reconnect").assertDoesNotExist()
        composeRule.onNodeWithText("Columba is offline").assertDoesNotExist()
    }

    @Test
    fun beforeOnboardingCompletion_hidesShutdownBanner() {
        composeRule.setContent {
            OfflineModeBanner(
                networkStatus = NetworkStatus.SHUTDOWN,
                isRestarting = false,
                onReconnect = {},
                hasCompletedOnboarding = false,
            )
        }

        composeRule.onNodeWithText("Reconnect").assertDoesNotExist()
        composeRule.onNodeWithText("Columba is offline").assertDoesNotExist()
    }
}
