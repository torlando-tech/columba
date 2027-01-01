package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.ChatsScreenFixture
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatsNetworkStatusTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun networkStatusIndicatorHasSpokenLabelAndOpensStatusSheet() {
        composeRule.setContent {
            ChatsScreenFixture().Render()
        }

        composeRule.onNodeWithContentDescription("Open network status")
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithText("Network status").assertIsDisplayed()
        composeRule.onNodeWithText("Offline messages").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun offlineMessagesRowOpensRelayManagement() {
        var manageRelaysCount = 0
        composeRule.setContent {
            ChatsScreenFixture().Render(onManageRelays = { manageRelaysCount++ })
        }

        composeRule.onNodeWithContentDescription("Open network status").performClick()
        composeRule.onNodeWithText("Offline messages").performScrollTo().performClick()

        assertEquals(1, manageRelaysCount)
    }

    @Test
    fun sharedInstanceDisablesManageConnections() {
        composeRule.setContent {
            ChatsScreenFixture(isSharedInstance = true, sharedInstanceOnline = true).Render()
        }

        composeRule.onNodeWithContentDescription("Open network status").performClick()
        composeRule.onNodeWithText("Manage connections")
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun ownInstanceAfterSharedFallbackEnablesManageConnections() {
        var manageInterfacesCount = 0
        composeRule.setContent {
            ChatsScreenFixture(isSharedInstance = true, sharedInstanceOnline = false)
                .Render(onManageInterfaces = { manageInterfacesCount++ })
        }

        composeRule.onNodeWithContentDescription("Open network status").performClick()
        composeRule.onNodeWithText("Manage connections")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()

        assertEquals(1, manageInterfacesCount)
    }

    @Test
    fun checkNowUsesTheExistingChatsSyncAction() {
        var checkNowCount = 0
        composeRule.setContent {
            ChatsScreenFixture().Render(onSyncNow = { checkNowCount++ })
        }

        composeRule.onNodeWithContentDescription("Open network status").performClick()
        composeRule.onNodeWithText("Check now").performScrollTo().performClick()

        assertEquals(1, checkNowCount)
    }
}
