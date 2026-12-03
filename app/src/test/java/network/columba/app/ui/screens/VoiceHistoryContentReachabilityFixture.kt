package network.columba.app.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.VoiceHistoryState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import java.time.Instant

/**
 * Shared wiring for the layer-C variants of [VoiceHistoryContent] (issue 102).
 *
 * [VoiceHistoryContent] is tab content with no bar of its own: the app's
 * NavigationBar is drawn over it, and the list reserves that height through
 * `contentPadding` (`BottomBarClearance.kt`). Its only touch targets are the
 * call-history cards themselves, so the reachability contract is about the list:
 * the first card must sit whole inside the harness window without scrolling, and
 * the last one must be bringable fully inside it - the bottom-bar clearance that
 * keeps the deepest record clear of the overlay is exactly what a font-scale or
 * landscape regression could strand below the fold.
 *
 * Scrolling is pinned, not waved at. The published scroll extent is asserted
 * positive first, so a list that quietly fits inside the window cannot let the
 * per-card checks below pass vacuously; only then is the last card scrolled to
 * and required to land whole inside the viewport. Containment uses
 * `getUnclippedBoundsInRoot`, not the clipped `boundsInRoot` - a card cut off at
 * the bottom edge reports exactly the band that is visible, so clipped bounds
 * would certify a half-off action as reachable (finding
 * `assert-within-window-only-requires-overlap.md`). The shared `assertWithinWindow`
 * accepts any overlap and `ComposeUiHarness.kt` is Phase-0-owned (plan §0.1), so
 * the strict version lives here.
 *
 * The runners live in `VoiceHistoryContentFontScaleTest` /
 * `VoiceHistoryContentLandscapeTest` - one class per file so CI's filename-based
 * test-shard discovery selects them.
 */
abstract class VoiceHistoryContentReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    protected fun renderRecords(
        windowHeightDp: Int,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(windowHeightDp) {
                    wrapper {
                        VoiceHistoryContent(
                            state = VoiceHistoryState(records = RECORDS, isLoading = false),
                            onRecordClick = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    protected fun assertRecordsReachable() {
        val list = composeRule.onNode(hasScrollAction())
        assertEquals(
            "expected exactly one scrolling list in the voice-history content",
            1,
            composeRule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size,
        )

        // Non-vacuity: the list must genuinely overflow this window, otherwise the
        // scroll-to-last and per-card containment checks below would pass with the
        // whole list already on screen and never exercise the clearance.
        val scrollExtent =
            SCROLL_RANGE
                .find(list.snapshotTree())
                ?.groupValues
                ?.get(1)
                ?.toFloatOrNull()
        assertTrue(
            "the voice-history list publishes no positive scroll range (got $scrollExtent) at this " +
                "window size, so scrolling to the last card would prove nothing about reachability",
            scrollExtent != null && scrollExtent > 0f,
        )

        // The first card is the primary action that must not need a scroll.
        assertFullyWithinViewport(composeRule.onNode(hasContentDescription(FIRST_PEER, substring = true)), FIRST_PEER)

        // The deepest record is the one a lost bottom-bar clearance strands: bring it
        // fully into the window and require it to be whole.
        list.performScrollToNode(hasContentDescription(LAST_PEER, substring = true))
        assertFullyWithinViewport(composeRule.onNode(hasContentDescription(LAST_PEER, substring = true)), LAST_PEER)
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the
     * scrolling viewport - "the user can see and press this whole card". Clipped
     * bounds are deliberately not used; see the class doc.
     *
     * [CONTAINMENT_TOLERANCE_DP] absorbs the px->dp rounding of two independently
     * computed edges, the same slack compose-ui-test's own bounds assertions use.
     */
    private fun assertFullyWithinViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val viewport = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(viewport.bottom - viewport.top).value}dp scrolling viewport: at $bounds it is " +
                "not wholly inside $viewport, so this record cannot be opened whole at this window size",
            bounds.left >= viewport.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= viewport.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= viewport.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= viewport.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    companion object {
        /** A fixed past day, so the day group never renders as "Today"/"Yesterday". */
        private val DAY_START: Long = Instant.parse("2026-01-02T12:30:00Z").toEpochMilli()

        /** Enough cards that the list genuinely overflows a large-font or landscape window. */
        const val RECORD_COUNT = 8

        private val PEER_NAMES =
            listOf("Alice", "Bob", "Carol", "Dave", "Erin", "Frank", "Gina", "Zoe")

        const val FIRST_PEER = "Alice"

        const val LAST_PEER = "Zoe"

        val RECORDS: List<CallHistoryRecord> =
            (1..RECORD_COUNT).map { index ->
                val started = DAY_START + index * 60_000L
                CallHistoryRecord(
                    callAttemptId = "attempt-$index",
                    localIdentityHash = "local",
                    remoteIdentityHash = "remoteidentity$index",
                    direction = if (index % 2 == 0) "INCOMING" else "OUTGOING",
                    peerDisplayNameSnapshot = null,
                    codecProfileCode = 2,
                    attemptedAt = started,
                    ringingAt = null,
                    connectedAt = started,
                    endedAt = started + 65_000L,
                    outcome = "CONNECTED_ENDED",
                    inferredEnding = false,
                    failureReason = null,
                    displayName = PEER_NAMES[index - 1],
                    currentDestinationHash = null,
                )
            }

        /** `VerticalScrollAxisRange = 'ScrollAxisRange(value=…, maxValue=…)'` from the tree. */
        private val SCROLL_RANGE =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=[0-9.]+, maxValue=([0-9.]+)""")

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp
    }
}
