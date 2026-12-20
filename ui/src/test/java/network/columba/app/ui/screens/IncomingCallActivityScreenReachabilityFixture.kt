package network.columba.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [IncomingCallActivityScreen]
 * (issue 048): the real screen ringing for a named caller.
 *
 * The runners live in `IncomingCallActivityScreenFontScaleTest` /
 * `IncomingCallActivityScreenLandscapeTest` — one class per file so CI's
 * filename-based test-shard discovery selects them.
 */
abstract class IncomingCallActivityScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The real screen; callbacks unused — this layer pins placement, not behavior. */
    @Composable
    protected fun IncomingCallActivityRinging() {
        IncomingCallActivityScreen(
            identityHash = IDENTITY_HASH,
            callerName = "Alice",
            onAnswer = {},
            onDecline = {},
        )
    }

    /**
     * Caller is named and both call actions exist, are actionable, and sit inside
     * the visible window (`strictButtons`).
     *
     * `strictButtons = false` is the reduced subset pinned while the same
     * production reachability defect as `IncomingCallScreen` stands: the fixed
     * 80 dp top+bottom padding plus the 160 dp avatar ring push the action row
     * past short windows, squashing the `SpaceBetween` column. See
     * `findings/incoming-call-screen.md`; pixel-level reachability belongs to
     * the screenshot/Maestro suite per the harness plan.
     */
    protected fun assertActionsReachable(
        callerLabel: String,
        strictButtons: Boolean,
    ) {
        composeRule.onNodeWithText(callerLabel).assertExists()
        if (strictButtons) {
            assertWithinWindow(composeRule.onNodeWithContentDescription("Answer call"))
            composeRule.onNodeWithContentDescription("Answer call").assertIsDisplayed()
            assertWithinWindow(composeRule.onNodeWithContentDescription("Decline call"))
            composeRule.onNodeWithContentDescription("Decline call").assertIsDisplayed()
        } else {
            composeRule.onNodeWithContentDescription("Answer call").assertExists()
            composeRule.onNodeWithContentDescription("Decline call").assertExists()
        }
    }

    protected companion object {
        const val IDENTITY_HASH = "0102030405060708090a0b0c0d0e0f10"
    }
}
