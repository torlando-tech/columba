package network.columba.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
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
 * NavigationBar's footprint is reserved by MainActivity's NavHost (the
 * bottom-edge single owner), which the rig models with its own owner-inset box.
 * Its only touch targets are the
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
                    // MainActivity's NavHost pads every destination by
                    // max(ime, navClearance); for a nav-visible tab that is the 80dp bar
                    // height (the system strip term reads 0 in this JVM window). The
                    // list no longer reserves the bar itself, so the rig models the owner.
                    Box(
                        modifier =
                            Modifier
                                .testTag("navHostOwnerInset")
                                .padding(bottom = OWNER_BOTTOM_INSET_DP),
                    ) {
                        wrapper {
                            VoiceHistoryContent(
                                state = VoiceHistoryState(records = RECORDS, isLoading = false),
                                onRecordClick = {},
                            )
                        }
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

        // The deepest record is the one a lost bottom-bar clearance strands. Scroll to it by
        // index, not a minimal scroll-to-node: aligning the last item to the start clamps the
        // list at maximum scroll, where its trailing contentPadding is actually realized and
        // the card rests clear of the reserved band (a minimal scroll would instead bottom-align
        // the card to the raw viewport edge, hiding the clearance whether or not it is present).
        list.performScrollToIndex(LAST_CARD_INDEX)
        val lastCard = composeRule.onNode(hasContentDescription(LAST_PEER, substring = true))
        assertFullyWithinViewport(lastCard, LAST_PEER)
        // Since the bottom-edge single-owner fix the list no longer reserves the bar itself
        // (the owner box's padding does), so the card legitimately rests at the list's bottom
        // edge. What must still hold: it comes to rest inside the owner-padded region, and the
        // owner model is present at all — a dropped wrapper fails the tag lookup below.
        assertAboveOwnerBand(lastCard, LAST_PEER)
    }

    /**
     * The node must come to rest at or above the top edge of the owner's reserved bottom band -
     * the 80dp the [renderRecords] owner box pads. Content inside the box can never overlap the
     * band by construction, so this fails only if the deepest record fails to scroll into the
     * owner-padded region (a font-scale or landscape stranding) or the owner model is gone.
     */
    private fun assertAboveOwnerBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val bandTop =
            composeRule
                .onNodeWithTag("navHostOwnerInset")
                .getUnclippedBoundsInRoot()
                .bottom - OWNER_BOTTOM_INSET_DP
        assertTrue(
            "'$label' rests at $bounds, below the owner's reserved band top at ${bandTop.value}dp: " +
                "the deepest record must scroll wholly into the owner-padded region",
            bounds.bottom <= bandTop + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The node's full measured box, at its full measured size, wholly inside the
     * scrolling viewport - "the user can see and press this whole card". Clipped bounds are
     * deliberately not used; see the class doc.
     *
     * [CONTAINMENT_TOLERANCE_DP] absorbs the px->dp rounding of two independently
     * computed edges, the same slack compose-ui-test's own bounds assertions use.
     */
    private fun assertFullyWithinViewport(
        node: SemanticsNodeInteraction,
        label: String,
        bottomClearance: Dp = 0.dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val viewport = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val reachBottom = viewport.bottom - bottomClearance
        assertTrue(
            "'$label' sits at $bounds, bottom ${bounds.bottom.value}dp past the reachable limit " +
                "${reachBottom.value}dp (viewport ${(viewport.bottom - viewport.top).value}dp tall " +
                "minus ${bottomClearance.value}dp bottom-bar clearance): not wholly inside the " +
                "reachable region, so this record cannot be opened whole at this window size",
            bounds.left >= viewport.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= viewport.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= viewport.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= reachBottom + CONTAINMENT_TOLERANCE_DP,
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

        /** The owner's bottom inset: the app NavigationBar's 80dp content height. */
        private val OWNER_BOTTOM_INSET_DP = 80.dp

        /** Lazy-list item index of the last card: one day header, then `RECORD_COUNT` cards. */
        const val LAST_CARD_INDEX = RECORD_COUNT
    }
}
