package network.columba.app.ui.screens

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [CallDetailsRecord] (issue 071).
 *
 * The record body is one `LazyColumn`: the peer header at the top, a dozen detail rows,
 * then the actions (Call again, View peer details, Block peer) at the very bottom.
 * Reachability contract — the peer header must be inside the harness window without any
 * scrolling, and each of the three actions must be reachable by scrolling and must land
 * inside that window once it is. A LazyColumn row is only composed while visible, so
 * every request goes to the list itself (`performScrollToNode`); asking the button node
 * to scroll into view would pass vacuously when it is not there yet.
 *
 * The runners live in `CallDetailsRecordFontScaleTest` /
 * `CallDetailsRecordLandscapeTest` — one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class CallDetailsRecordReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun assertActionsReachable() {
        assertWithinWindow(composeRule.onNodeWithText(DISPLAY_NAME))

        scrollToAction(CALL_AGAIN)
        scrollToAction(VIEW_PEER)
        scrollToAction(BLOCK)
    }

    private fun scrollToAction(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text))
        assertWithinWindow(composeRule.onNodeWithText(text))
    }

    companion object {
        const val DISPLAY_NAME = "Alice Nomad"

        const val CALL_AGAIN = "Call again"

        const val VIEW_PEER = "View peer details"

        const val BLOCK = "Block peer"

        /**
         * A record with every optional field filled, so the row count is the tallest the
         * body can render: a window that fits this one fits every state.
         */
        val record: CallHistoryRecord =
            CallHistoryRecord(
                callAttemptId = "attempt-reachability",
                localIdentityHash = "a".repeat(32),
                localIdentityName = "Home",
                remoteIdentityHash = "b".repeat(32),
                direction = "OUTGOING",
                peerDisplayNameSnapshot = "Snapshot name",
                codecProfileCode = 0x40,
                attemptedAt = 1_764_601_200_000L,
                ringingAt = 1_764_601_202_000L,
                connectedAt = 1_764_601_205_000L,
                endedAt = 1_764_601_265_000L,
                outcome = "CONNECTED_ENDED",
                inferredEnding = true,
                failureReason = "NETWORK_UNAVAILABLE",
                displayName = DISPLAY_NAME,
                currentDestinationHash = "c".repeat(32),
            )
    }
}
