package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [AutoAnnounceCard] (issue 118).
 *
 * The card is one short non-lazy body (`AutoAnnounceCard.kt:78-117`) with no scroll container of its own:
 * in the app the Settings screen hosts it in its single `Column(Modifier.verticalScroll(…))`
 * (`SettingsScreen.kt:328-330`), and that is the shape rendered here, so reachability means the band's:
 * every control must be bringable whole into the window, and the last content row must be the tail of the
 * scrollable content rather than something still below it.
 *
 * The card's user-facing surface is seven controls with announce on — the collapse chevron, the enable
 * switch (`onToggle`), the four preset interval chips and the custom chip (`onIntervalChange` / the dialog)
 * — plus the `Announce Now` button (`onManualAnnounce`) at the foot of the body. With announce off only the
 * chevron and the switch remain, which is why the enabled render is the one measured: it is the taller card
 * and the strictest band. The layer-A goldens preserve all of these as text but nothing about their
 * geometry, so the geometry is pinned here and only here.
 *
 * Every geometric check is containment on `getUnclippedBoundsInRoot`: clipped bounds report a control that
 * straddles the band's foot as exactly the sliver visible, so an action that cannot be operated whole would
 * pass on them. Scrolling is `performScrollToNode` on the hosting column — injected swipes do not move a
 * `verticalScroll` column under Robolectric (finding `robolectric-verticalscroll-scroll-execution.md`) —
 * and its non-vacuity is measured first: the column must publish a positive scroll range, which is also
 * what reddens a card that cannot be scrolled. Because a `Column` measures each child against the height
 * left in the band, a control squeezed to a sliver still lies wholly inside the window, so each control
 * additionally carries a height floor.
 *
 * **Window:** each runner pins the device shape with its `@Config` qualifier, and the composition is
 * wrapped in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment
 * checks measure against is *the* window the rule shows — [assertFrameIsWindow] proves it measures the
 * width and height the runner claims and that it coincides with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is deliberately not used: it pins the width at 640 dp, and the
 * extra width over a real phone (411 dp) removes exactly the wrapping pressure that makes the 2x-font chip
 * row taller than the band. The scroll container's band is asserted separately from the window even though
 * the two coincide in this rig, because that is the shape the card is being extracted into —
 * `SettingsScreen` starts its column under an app bar, where they do not.
 *
 * The runners are `AutoAnnounceCardFontScaleTest` and `AutoAnnounceCardLandscapeTest` — one class per file
 * so CI's filename-based shard discovery selects them.
 */
abstract class AutoAnnounceCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card with announce on — the tallest body the card can have — inside the scrolling
     * column the Settings screen hosts it in, then certify the window before any reachability claim runs.
     *
     * [wrapper] lets a runner add the variant's condition (`WithFontScale`) around the card only, so the
     * window box stays the rule's own. [intervalHours] selects whether the custom chip renders as `Custom`
     * or as `Custom (Nh)`; both labels are measured, so each needs its own render.
     *
     * The column carries the host's 16 dp padding in the host's modifier order, so the card is measured at
     * the width a user actually gets (379 dp in a 411 dp portrait, not the full 411) while the window box
     * the assertions measure against stays the rule's own. Without it the text wraps later than it does in
     * `SettingsScreen`, and a section that only overflows at the real width would read as reachable.
     */
    protected fun renderExpandedCard(
        intervalHours: Int = CUSTOM_INTERVAL_HOURS,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                        // The box the tail claim measures against: `AutoAnnounceCard` takes no `modifier`, so
                        // the tag has to live on a wrapper the rig owns (no production change).
                        wrapper {
                            Box(modifier = Modifier.testTag(CARD_CONTAINER_TAG)) {
                                AutoAnnounceCard(
                                    isExpanded = true,
                                    onExpandedChange = {},
                                    enabled = true,
                                    intervalHours = intervalHours,
                                    lastAnnounceTime = System.currentTimeMillis() - TWO_HOURS_MS,
                                    nextAnnounceTime = System.currentTimeMillis() + TWO_HOURS_MS,
                                    isManualAnnouncing = false,
                                    showManualAnnounceSuccess = false,
                                    manualAnnounceError = null,
                                    onToggle = {},
                                    onIntervalChange = {},
                                    onManualAnnounce = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must measure the size this
     * variant states and coincide with the composition root. Without this, the containment assertions
     * below could measure a box its parent coerced to another size — or a box taller than the window the
     * rule actually shows — and an action stranded off-screen would still lie "inside the window".
     */
    private fun assertFrameIsWindow() {
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        assertTrue(
            "the harness window measured ${(frame.right - frame.left)}x${frame.bottom - frame.top}, " +
                "not the ${windowWidthDp}x$windowHeightDp this variant claims (root $root): the " +
                "reachability numbers below would describe a different screen than the qualifier asks for",
            dpNear(frame.right - frame.left, windowWidthDp) && dpNear(frame.bottom - frame.top, windowHeightDp),
        )
        assertTrue(
            "the harness window $frame does not coincide with the composition root $root, so " +
                "assertions against it are not assertions about the window the rule shows",
            dpNear(frame.left, root.left) &&
                dpNear(frame.top, root.top) &&
                dpNear(frame.right, root.right) &&
                dpNear(frame.bottom, root.bottom),
        )
    }

    /** The collapse chevron: the one control the card offers without scrolling to its body. */
    protected fun assertCollapseChevronStaysInsideWindow() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
        chevron.assertExists("the expanded card must offer a collapse action")
        assertWithinWindow(chevron)
        assertContainedInWindow(chevron, "collapse chevron")
        assertOperableHeight(chevron, "collapse chevron")
    }

    /**
     * The enable switch in the card header, which drives everything else the body shows. The card renders
     * exactly one toggleable node — the `Switch` at `AutoAnnounceCard.kt:75-78`; the chips below it are
     * selectable, not toggleable — so this locator cannot quietly become "whichever switch is first".
     */
    protected fun assertEnableSwitchReachable() {
        val toggles = composeRule.onAllNodes(isToggleable())
        val found = toggles.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one toggleable control in this card — its enable switch — found $found: " +
                "the checks below would have to guess which one carries onToggle",
            found == 1,
        )
        assertControlReachable(
            rowLabel = resText(R.string.settings_announce_title),
            node = toggles[0],
            label = "enable switch",
        )
    }

    /** The four preset interval chips, each whole inside the band after scrolling. */
    protected fun assertPresetChipsReachable() {
        listOf("1h", "3h", "6h", "12h").forEach { label -> assertControlReachable(rowLabel = label, node = chip(label), label = "'$label' chip") }
    }

    /** The custom-interval chip under its preset-covered label. */
    protected fun assertCustomChipReachable() {
        val label = resText(R.string.settings_announce_custom)
        assertControlReachable(rowLabel = label, node = chip(label), label = "'$label' chip")
    }

    /** The same chip when it carries the interval's hours instead of the bare word. */
    protected fun assertCustomChipWithValueReachable() {
        val label = resText(R.string.settings_announce_custom_value, CUSTOM_INTERVAL_HOURS)
        assertControlReachable(rowLabel = label, node = chip(label), label = "'$label' chip")
    }

    /** `Announce Now`, the card's one tail action, whole inside the band. */
    protected fun assertManualAnnounceButtonReachable() {
        assertButtonReachable(resText(R.string.settings_announce_now))
    }

    /**
     * The last content row is the end of the scrollable content: measured from the button's own bottom edge,
     * only padding may separate it from the end of the content. A card that grew a row below its action — or
     * whose scroll could not be finished — fails here even though every single containment check above
     * passed, because those only ask that a control fit once it is where the viewport is.
     *
     * `maxValue = 0` is **not** this claim in its strongest form, which is what an earlier revision of this
     * KDoc asserted and what the 130 datum refutes (finding `tail-bound-audit-results.md`): a column that
     * fits its band publishes an axis whose leftover term is identically `0` no matter what lies under the
     * action, so the viewport form passed 252 dp of hidden content on a sibling card and would pass any row
     * short of the free band here. The two shapes are therefore asserted separately:
     *
     *  - extent > 0 (this runner's short-landscape variant, and the portrait one the moment the card grows):
     *    the distance from the button to the end of the content is what is still visible inside the band
     *    **plus** what the axis reports under the viewport. The terms telescope, so their sum reads the same
     *    wherever [scrollUntilInsideBand] stopped, and neither is clamped — a tail row taller than the band
     *    pays with its own overhang instead of with a false failure (137 datum (c)).
     *  - extent == 0 (the portrait variant as measured): the visible term goes to the **card's own container
     *    bottom**, so a row grown beneath `Announce Now` must pay against a card-padding-sized bound.
     *    Measured to the raw band foot it would count the 258.0 dp of band below the unmutated button
     *    (its lower edge rests at 577.0 dp in an 835.0 dp window) and redden correct code.
     *
     * Both terms are printed separately, so a failure attributes itself. The published `ScrollAxisRange` is
     * in pixels, so the axis term is divided by the display density before it meets a dp bound.
     */
    protected fun assertManualAnnounceRestsAtTheScrollEnd() {
        val column = requireSingleScrollColumn()
        val label = resText(R.string.settings_announce_now)
        val button = composeRule.onAllNodes(hasClickAction() and hasText(label, substring = false))[0]
        if (scrollExtentPx(column) > 0f) {
            column.performScrollToNode(hasText(label, substring = false))
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, button)
        }

        assertContainedInViewport(button, "Announce Now button")
        assertContainedInWindow(button, "Announce Now button")

        val axis =
            requireNotNull(SCROLL_AXIS.find(column.snapshotTree())) {
                "the column hosting the card published no VerticalScrollAxisRange"
            }
        val value = axis.groupValues[1].toFloat()
        val maxValue = axis.groupValues[2].toFloat()
        val bounds = button.getUnclippedBoundsInRoot()
        if (maxValue > 0f) {
            val visibleBelowDp = reachableBand().bottom - bounds.bottom
            val hiddenBelowDp = ((maxValue - value) / density()).dp
            val belowActionDp = visibleBelowDp + hiddenBelowDp
            assertTrue(
                "after bringing the card's last content row into view, $belowActionDp of content still lies " +
                    "below it — $visibleBelowDp between the 'Announce Now' bottom edge at ${bounds.bottom} " +
                    "and the foot of the band, plus $hiddenBelowDp under the viewport (axis at $value of " +
                    "$maxValue px) — in this ${windowWidthDp.value}x${windowHeightDp.value}dp window: at most " +
                    "$MAX_TAIL_BELOW_LAST_ROW_DP of card and column padding may separate the card's last row " +
                    "from the end of the scrollable content",
                belowActionDp <= MAX_TAIL_BELOW_LAST_ROW_DP,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_CONTAINER_TAG).getUnclippedBoundsInRoot().bottom
            val belowActionDp = cardBottom - bounds.bottom
            assertTrue(
                "the card still holds $belowActionDp beneath its tail action ('Announce Now', bottom edge " +
                    "${bounds.bottom}) inside its own container, which ends at $cardBottom, in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window (axis at $value of $maxValue px, " +
                    "so the viewport term is identically zero here and every dp under the action belongs to " +
                    "the card): at most $MAX_TAIL_INSIDE_CARD_DP of card inset may sit below it",
                belowActionDp <= MAX_TAIL_INSIDE_CARD_DP,
            )
        }
    }

    /**
     * The one clickable node that carries [label]. Every check below measures a single node, so a second
     * match would make `[0]` — and the scroll that precedes it — a guess about which affordance the
     * assertion is talking about; the count is asserted rather than assumed.
     */
    private fun singleClickable(
        label: String,
        matcher: SemanticsMatcher = hasClickAction() and hasText(label, substring = false),
    ): SemanticsNodeInteraction {
        val matches = composeRule.onAllNodes(matcher).fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one clickable '$label' affordance in this state, found $matches — the " +
                "checks below would have to guess which node the scroll moved or measured",
            matches == 1,
        )
        return composeRule.onAllNodes(matcher)[0]
    }

    private fun chip(label: String): SemanticsNodeInteraction = singleClickable(label)

    /** `Announce Now` is one merged node whose `Text` and `ContentDescription` both carry the label. */
    private fun assertButtonReachable(label: String) {
        assertControlReachable(
            rowLabel = label,
            node = singleClickable(label),
            label = "'$label' button",
            matcher = hasClickAction() and hasText(label, substring = false),
        )
    }

    /**
     * Bring the control into the band — by scrolling when the band has something to scroll, and by nothing
     * when the card already fits it — then require it whole inside the viewport, whole inside the window,
     * and tall enough to press. The shared [assertWithinWindow] runs too: it is what the plan prescribes,
     * and it catches overflow on the clipped bounds that the containment checks skip.
     */
    private fun assertControlReachable(
        rowLabel: String,
        node: SemanticsNodeInteraction,
        label: String,
        matcher: SemanticsMatcher = hasText(rowLabel, substring = false),
    ) {
        val column = requireSingleScrollColumn()
        if (scrollExtentPx(column) > 0f) {
            column.performScrollToNode(matcher)
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }
        assertWithinWindow(node)
        assertContainedInViewport(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    /**
     * The column's remaining scroll range in px (`maxValue` of its published axis): 0 when the whole card
     * already fits the band, positive when the controls below the fold can only be reached by scrolling.
     * Which of the two it is stays visible in the failure messages rather than being assumed, so a card that
     * grew past the band is reported as scrolled and a band that swallowed it whole is not reported as a
     * scroll that moved nothing.
     */
    private fun scrollExtentPx(column: SemanticsNodeInteraction): Float =
        requireNotNull(SCROLL_AXIS.find(column.snapshotTree())) {
            "the column hosting the card published no VerticalScrollAxisRange, so neither the scroll nor " +
                "the band it scrolls inside can be measured in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window"
        }.groupValues[2].toFloat()

    /**
     * `performScrollToNode` reveals the target row and stops — the shape issues 115 and 117 measured
     * (`compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action, in the direction the
     * measurement says is short, until the control lies wholly inside [reachableBand]. Bounded by
     * [MAX_SCROLL_STEPS] and stopped once the axis stops moving, so a control that no scroll position can
     * bring inside still fails, with the position it reached in the message.
     */
    private fun scrollUntilInsideBand(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS) {
            val band = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            if (containedBy(band, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > band.bottom) 1f else -1f
            val before = scrollOffset() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            val moved = (scrollOffset() ?: 0f) - before
            when {
                moved == 0f -> stalled++
                (moved > 0f) != (wanted > 0f) -> advanceSign = -advanceSign
                else -> stalled = 0
            }
            if (stalled >= 2) {
                return
            }
        }
    }

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's own
     * box. A row that slips behind the column's top edge is neither readable nor pressable, and the window
     * alone cannot see that. In this rig the two boxes coincide — the card has no chrome above it — and the
     * check is kept anyway, because the host the card is being extracted into (`SettingsScreen`) starts its
     * column under an app bar, where they do not.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("scroll column")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value()

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version reads
     * the delta as the gesture instead (whose positive direction moves content back). Calibrated on the
     * first flick that moves the axis rather than assumed: a layer-C failure must mean "this layout strands
     * a control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column around the card, found $found: the containment checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /** The node's full measured box, wholly inside the scrolling viewport — operable whole. */
    private fun assertContainedInViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot(), label, "viewport")

    /**
     * The node's full measured box, wholly inside the harness window on all four edges. The shared
     * [assertWithinWindow] accepts any overlap (finding `assert-within-window-only-requires-overlap.md`), so
     * the strict version lives here and both run.
     */
    private fun assertContainedInWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot(), label, "window")

    private fun assertContained(
        node: SemanticsNodeInteraction,
        container: DpRect,
        label: String,
        containerName: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not " +
                "wholly inside $containerName, so this control cannot be operated whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(container, bounds),
        )
    }

    /** True when [outer] wholly encloses [inner], allowing [CONTAINMENT_TOLERANCE_DP] per edge. */
    private fun containedBy(
        outer: DpRect,
        inner: DpRect,
    ): Boolean =
        inner.left >= outer.left - CONTAINMENT_TOLERANCE_DP &&
            inner.top >= outer.top - CONTAINMENT_TOLERANCE_DP &&
            inner.right <= outer.right + CONTAINMENT_TOLERANCE_DP &&
            inner.bottom <= outer.bottom + CONTAINMENT_TOLERANCE_DP

    /**
     * The control's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against zero
     * remaining height, and a switch squeezed that way still lies wholly inside the window with nothing of
     * it left to hit.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to " +
                "hit, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /** `ScrollAxisRange(value=…, maxValue=…)` as the column publishes it in the semantics tree. */
        private val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        /** A plausible last/next announce for the render; layer A pins the printed sentences. */
        private const val TWO_HOURS_MS = 2 * 60 * 60_000L

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's natural 32-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * The two-term bound. The card is the rig column's only child, so for an unmutated card the two terms
         * sum to exactly the card body's 16 dp bottom inset plus the column's own 16 dp bottom padding —
         * measured **32.0 dp** (`0.0 dp` between the button's lower edge and the foot of the band, `32.0 dp`
         * under the viewport) in the 640x272 landscape runner. `16 + 16` alone therefore sat on a knife edge
         * at exactly that value; `+ 8` is the rounding slack the sibling settings-card fixtures allow. The
         * 120 dp proof mutant measures **152.0 dp** here and reddens it.
         */
        private val MAX_TAIL_BELOW_LAST_ROW_DP = 16.dp + 16.dp + 8.dp

        /**
         * The zero-extent branch's bound: with the axis at rest (`axis at 0.0 of 0.0 px`, measured in the
         * portrait runner) nothing hides under the viewport, so everything between the tail button and the
         * card's own lower edge has to be the `CollapsibleSettingsCard` body's 16 dp bottom inset
         * (`CollapsibleSettingsCard.kt:66-74`) plus slack for dp/px rounding — measured **16.0 dp** here, and
         * **136.0 dp** for the 120 dp proof mutant, which reddens it.
         */
        private val MAX_TAIL_INSIDE_CARD_DP = 16.dp + 8.dp

        /** The interval the runners put the card in, so the chip's value label and the render agree. */
        protected const val CUSTOM_INTERVAL_HOURS = 5

        /** A preset-covered interval, so the custom chip renders its bare `Custom` label. */
        protected const val PRESET_INTERVAL_HOURS = 3

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** The rig's own box around the card, for the zero-extent tail measurement (no production tag). */
        private const val CARD_CONTAINER_TAG = "auto-announce-card-container"

        /**
         * One flick's distance: 48 dp of the density the layer-C runners pin (xhdpi), comfortably larger
         * than the few dp a `performScrollToNode` leaves over, small enough that a near-miss is corrected
         * without overshooting the control past the top edge.
         */
        private val SCROLL_STEP_DP = 48.dp

        /** Ceiling on flicks per control; the loop also stops when the axis stops moving. */
        private const val MAX_SCROLL_STEPS = 40
    }
}
