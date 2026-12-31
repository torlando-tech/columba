package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.screens.settings.cards.assertSemanticsSnapshot
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FirstChatPanelSemanticsTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(RegisterComponentActivityRule()).around(composeRule)

    @Test
    fun firstUseActionsMatchAccessibilityTree() {
        composeRule.setContent {
            MaterialTheme {
                FirstChatPanel(
                    onScanQrCode = {},
                    onEnterAddress = {},
                    onShareMyAddress = {},
                    onExploreNetwork = {},
                )
            }
        }
        assertSemanticsSnapshot(
            name = "FirstChatPanel-firstUse",
            state = "Empty Text tab with address exchange and discovery actions",
            tree = composeRule.onRoot().snapshotTree(),
        )
    }
}
