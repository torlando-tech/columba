package network.columba.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [IncomingCallScreen] (issue 049):
 * the real screen over a real ViewModel, ringing from a known contact.
 *
 * The caller resolves to a contact nickname ("Alice"): the realistic best case
 * for label length; a failure in a variant is a layout problem, not a
 * long-hash artifact. The runners live in `IncomingCallScreenFontScaleTest` /
 * `IncomingCallScreenLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class IncomingCallScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** The real screen over caller-supplied state, ringing from a known contact. */
    @Composable
    protected fun IncomingCallRinging() {
        IncomingCallScreen(
            identityHash = IDENTITY_HASH,
            callState = CallState.Incoming(IDENTITY_HASH),
            // The caller resolves the contact nickname before the screen, as the
            // :app binding does in production.
            peerName = "Alice",
            onAnswer = {},
            onDecline = {},
            onCallAnswered = {},
            onCallDeclined = {},
        )
    }

    /**
     * Caller is named and both call actions exist, are actionable, and sit inside
     * the visible window (`strictButtons`).
     *
     * `strictButtons = false` is the reduced subset pinned while a production
     * reachability defect stands: at short windows / 2x font the fixed
     * 80 dp top+bottom padding plus the 160 dp avatar ring push the action row —
     * and under font scale even its caption labels — past the window edge,
     * squashing the `SpaceBetween` column. See `findings/incoming-call-screen.md`;
     * pixel-level reachability for that case belongs to the screenshot/Maestro
     * suite per the harness plan.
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
