package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.clearAllMocks
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared layer-C fixture for [SettingsScreen] (issue 094). The screen is a Scaffold with a pinned top
 * bar above one long `Column(Modifier.verticalScroll(...))` holding eighteen collapsed cards and a
 * bottom spacer, so the reachability contract pinned here is:
 *
 *  - the top bar and the first card header — the two things a user meets without touching anything —
 *    sit inside the harness window as rendered,
 *  - the column publishes a non-zero `VerticalScrollAxisRange.maxValue`, i.e. this window really does
 *    not fit the settings list and the column can scroll it (dropping `.verticalScroll(...)` reddens
 *    both variants),
 *  - the last content row (the About card header) can be scrolled wholly inside the reachable band —
 *    wholly, not merely overlapping it, because `assertWithinWindow` accepts a one-pixel overlap
 *    (finding `assert-within-window-only-requires-overlap.md`) — and the scroll really moved the axis,
 *  - the content lying under that row is exactly the screen's reserved navigation-bar band: at least
 *    the reservation, so the row rests clear of the strip the app draws over the bottom of the tab
 *    host, and at most the reservation plus the insets around it, so nothing may grow under the last
 *    card without this fixture noticing.
 *
 * The last claim is measured from the **row's own bottom edge**, as the sum of two terms printed
 * separately (finding `tail-check-must-measure-from-control-edge-not-viewport.md`, WAVES "Tail-check
 * correction"): the part of the reachable band under it, and the part the published axis says is still
 * to come. Their sum is the distance from the row to the end of the content, so it does not depend on
 * where the reveal stopped — the axis alone answered "how much is below the fold", never "how much is
 * below the row", and the previous shape of this assertion (`leftover >= reserved`) accepted any amount
 * of content added under the last card: grow the tail and the leftover only grows, which is what made
 * it inverted as a tail bound (`findings/tail-bound-audit-results.md`, issue 143).
 *
 * The branch the sweep's 130 datum demands — on `maxValue > 0`, never on the axis's presence — is the
 * non-vacuity assertion above rather than a code path: this window overflows the settings list by
 * 1156 px of published axis at 2x font and 3196 px in short landscape, and a column whose content
 * fits its band publishes the axis *with* zero extent, where the band term would count empty band
 * instead of content and redden correct code.
 *
 * The reservation is measured as scrollable extent below the last row, not from `WindowInsets`: under
 * Robolectric a published root-window inset never reaches Compose's `WindowInsets.systemBars`, so the
 * inset term of a bottom reservation is unobservable here (see
 * `.scratch/ui-extraction-harness/findings/robolectric-compose-windowinsets-not-publishable.md`). What
 * *is* observable — and what the reservation actually is on this screen, a `Spacer(100.dp)` inside the
 * scrolling column — is pinned directly.
 *
 * The runners live in `SettingsScreenFontScaleTest` / `SettingsScreenLandscapeTest`, one class per
 * file so CI's filename-based shard discovery selects them.
 */
abstract class SettingsScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @After
    fun clearHarnessMocks() {
        clearAllMocks()
    }

    protected fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    protected fun assertReachability() {
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.settings_title)))
        assertWithinWindow(composeRule.onNodeWithText(resText(R.string.settings_network_title)))

        val atRest = scrollAxis()
        assertTrue(
            "the settings column must overflow this window so the cards below the fold are " +
                "scroll-reachable; published VerticalScrollAxisRange maxValue = ${atRest.maxValue}",
            atRest.maxValue > 0f,
        )

        val lastRow = composeRule.onNodeWithText(resText(R.string.about_title))
        lastRow.performScrollTo()
        val band = reachableBand()
        assertWhollyInsideBand(lastRow, band, "About card header")

        val atTail = scrollAxis()
        assertTrue(
            "performScrollTo should have moved the settings axis (value ${atRest.value} -> " +
                "${atTail.value}); the last row was never scrolled to",
            atTail.value > atRest.value,
        )

        // Both terms are read from the row's edge, never from the viewport, and printed apart so a
        // failure says which half moved: a large band term means the reveal stopped short of the row,
        // a large axis term means the content grew under the last card.
        val inBandBelow = band.bottom - lastRow.getUnclippedBoundsInRoot().bottom
        val hiddenBelow = ((atTail.maxValue - atTail.value) / density()).dp
        val belowLastRow = inBandBelow + hiddenBelow
        val measured =
            "${inBandBelow.value}dp of reachable band and ${hiddenBelow.value}dp of scrollable content " +
                "(axis at ${atTail.value} of ${atTail.maxValue} px) lie below the About card header"
        assertTrue(
            "$measured, a total of ${belowLastRow.value}dp: the settings column must still hold at least " +
                "${MIN_TAIL_BELOW_LAST_ROW_DP.value}dp beneath its deepest row — the " +
                "${RESERVED_BOTTOM_CLEARANCE_DP.value}dp `Spacer` that keeps the last card clear of the " +
                "navigation strip the app draws over the bottom of the tab host, less " +
                "${TAIL_SLACK_DP.value}dp of rounding",
            belowLastRow >= MIN_TAIL_BELOW_LAST_ROW_DP,
        )
        assertTrue(
            "$measured, a total of ${belowLastRow.value}dp: the settings list's tail may be no more than " +
                "the ${RESERVED_BOTTOM_CLEARANCE_DP.value}dp reserved for the navigation strip plus " +
                "${MAX_TAIL_SLACK_DP.value}dp of card inset, card spacing and list padding, so a row " +
                "added under the About card cannot hide below the fold of this window",
            belowLastRow <= RESERVED_BOTTOM_CLEARANCE_DP + MAX_TAIL_SLACK_DP,
        )
    }

    /** `ScrollAxisRange` published by the scrolling column; the column is the first node to publish one. */
    private fun scrollAxis(): ScrollAxis {
        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        val match =
            SCROLL_AXIS.find(tree)
                ?: error("the settings column publishes no VerticalScrollAxisRange:\n$tree")
        return ScrollAxis(match.groupValues[1].toFloat(), match.groupValues[2].toFloat())
    }

    /**
     * The band scrolled content can rest in: the tagged harness window narrowed to the settings
     * column's own box. A row that slipped behind the column's top edge — under the settings app bar —
     * is neither readable nor pressable, and the window alone cannot see that. Kept as a private copy
     * because the shared `ComposeUiHarness.kt` is Phase-0-owned.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = scrollColumn().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /** The scrolling settings column; the screen hosts exactly one, so the claim is certified. */
    private fun scrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "the settings screen should host exactly one scrolling column, found $found: every scroll " +
                "claim in this fixture is made about that column's box and axis",
            found == 1,
        )
        return columns[0]
    }

    /**
     * Fail unless [node] has a non-degenerate area and lies wholly inside [band]. `assertWithinWindow`
     * cannot carry the tail row: it asks only that the node share a pixel with the window, so a header
     * 95% below the fold satisfies it while a user cannot read or tap it.
     */
    private fun assertWhollyInsideBand(
        node: SemanticsNodeInteraction,
        band: DpRect,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(band.bottom - band.top).value}dp band: at $bounds it does not lie wholly inside the " +
                "band, so this row cannot be operated whole in this window",
            bounds.bottom > bounds.top &&
                bounds.right > bounds.left &&
                bounds.top >= band.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= band.bottom + CONTAINMENT_TOLERANCE_DP &&
                bounds.left >= band.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= band.right + CONTAINMENT_TOLERANCE_DP,
        )
    }

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private data class ScrollAxis(
        val value: Float,
        val maxValue: Float,
    )

    private companion object {
        /** The `Spacer` height `SettingsScreen` reserves for the app's bottom navigation strip. */
        val RESERVED_BOTTOM_CLEARANCE_DP = 100.dp

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** How far [MIN_TAIL_BELOW_LAST_ROW_DP] may fall short of the reservation before it reddens. */
        val TAIL_SLACK_DP = 8.dp

        /**
         * The reservation must still be present: with less than this under the deepest row the About
         * card would rest under the navigation strip, which is the regression this fixture's floor
         * exists for (the ceiling above is what closes the tail hole).
         */
        val MIN_TAIL_BELOW_LAST_ROW_DP = RESERVED_BOTTOM_CLEARANCE_DP - TAIL_SLACK_DP

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /**
         * What may lie under the settings list's deepest row beyond the reservation: the 16 dp
         * `Arrangement.spacedBy` gap to the reserved `Spacer`, the column's 16 dp bottom padding, the
         * 16 dp inset the collapsed card puts under its header row (`CollapsibleSettingsCard.kt:75`),
         * the distance from the header title's own box down to the bottom of the header row it is
         * centred in, and rounding from the axis' pixel units. Measured unmutated at this head,
         * `inBandBelow + hiddenBelow` = 151.0 dp in the 2x-font runner (axis at 1005.0 of 1156.0 px)
         * and 160.0 dp in the 640x320 one (2876.0 of 3196.0 px): the 132 dp the terms above name, plus
         * 19 dp / 10 dp of that header allowance — which is why the allowance is rounded up to 24 dp,
         * leaving 29 dp / 20 dp of play. `inBandBelow` itself measured 0.0 dp, so `performScrollTo`
         * lands the row's bottom on the band foot and the axis term carries the total here; the band
         * term is what stops a window where the reveal stops short from becoming a false failure.
         * MUTANT-A — branch `harness/settings-fixture-bound-mutA`, a 60 dp row (plus the `spacedBy`
         * gap it brings, 76 dp) added under the About card — lands at 227.0 dp / 236.0 dp and reddens
         * both runners, while the pre-fix fixture passed that same mutant.
         */
        val MAX_TAIL_SLACK_DP = 16.dp + 16.dp + 16.dp + 24.dp + 8.dp

        val SCROLL_AXIS =
            Regex("""VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.Ee+-]+), maxValue=([0-9.Ee+-]+)""")
    }
}
