package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Interaction contract for [FirstChatPanel] (first-message plan §3): the
 * first-use empty-Chats guidance. Every action must be reachable and must
 * fire its callback exactly once — scan, enter address, share, explore.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FirstChatPanelTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun mount(
        onScanQrCode: () -> Unit = {},
        onEnterAddress: () -> Unit = {},
        onShareMyAddress: () -> Unit = {},
        onExploreNetwork: () -> Unit = {},
    ) {
        composeRule.setContent {
            FirstChatPanel(
                onScanQrCode = onScanQrCode,
                onEnterAddress = onEnterAddress,
                onShareMyAddress = onShareMyAddress,
                onExploreNetwork = onExploreNetwork,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun showsHeadlineBodyAndAllFourActions() {
        mount()
        composeRule.onNodeWithText(resText(R.string.first_chat_title)).assertExists()
        composeRule.onNodeWithText(resText(R.string.first_chat_body)).assertExists()
        composeRule.onNodeWithText(resText(R.string.first_chat_scan_qr)).assertExists()
        composeRule.onNodeWithText(resText(R.string.first_chat_enter_address)).assertExists()
        composeRule.onNodeWithText(resText(R.string.first_chat_share_address)).assertExists()
        composeRule.onNodeWithText(resText(R.string.first_chat_explore_network)).assertExists()
    }

    @Test
    fun scanActionFiresItsCallback() {
        var clicks = 0
        mount(onScanQrCode = { clicks++ })
        composeRule.onNodeWithText(resText(R.string.first_chat_scan_qr)).performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun enterAddressActionFiresItsCallback() {
        var clicks = 0
        mount(onEnterAddress = { clicks++ })
        composeRule.onNodeWithText(resText(R.string.first_chat_enter_address)).performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun shareActionFiresItsCallback() {
        var clicks = 0
        mount(onShareMyAddress = { clicks++ })
        composeRule.onNodeWithText(resText(R.string.first_chat_share_address)).performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun exploreActionFiresItsCallback() {
        var clicks = 0
        mount(onExploreNetwork = { clicks++ })
        composeRule.onNodeWithText(resText(R.string.first_chat_explore_network)).performClick()
        assertEquals(1, clicks)
    }
}
