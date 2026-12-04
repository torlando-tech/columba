package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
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
 * Shared wiring for the layer-C variants of [ShareColumbaCard] (issue 131).
 *
 * The card is a header plus a two-row body — one description paragraph and one full-width `OutlinedButton`
 * (`ShareColumbaCard.kt:26-50`) — with no scroll container of its own. In the app it is the fifteenth entry
 * of `SettingsScreen`'s single scrolling column (`SettingsScreen.kt:324-334`, the card emitted at `:617`,
 * behind fourteen sibling cards and the conditional banners), and that is the shape rendered here: the band
 * modifiers are the host's, and a [PAGE_ABOVE_CARD_DP] stand-in puts the card where the page puts it. Its
 * touch surface is exactly two things — the header chevron and the "Share Columba APK" action — and the
 * card's last content row is that same action, so the card's layer-C contract is geometric and small.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertCardSitsBelowTheBandAtRest] — non-vacuity, run first: this rig must actually be showing the
 *    page position, i.e. the column publishes a positive scroll extent and the card's tail action starts
 *    below the band. Without it the checks below could be run on a card the window happens to already
 *    display, which is a different (weaker) claim.
 *  - [assertEveryControlReachableAndUnsquizzed] — chevron, description paragraph and APK action each arrive
 *    whole inside the reachable band and the window, and the two pressables are tall enough to press.
 *  - [assertApkActionIsTheCardTail] — the card's last content row is the END of the scrollable content: the
 *    distance from the action's own bottom edge to the end of the content may be padding only. That distance
 *    is read as the part still visible inside the band plus the part the axis reports under the viewport, so
 *    it does not depend on where the reveal happened to stop. The containment checks alone would keep passing
 *    if something grew beneath the action, because they only ask that a control fit where the viewport rests.
 *  - [assertLayoutGrewUnder] — non-vacuity of the font-scale runner: the nodes just measured really are the
 *    enlarged ones (plan §2.1 item 1: without `@GraphicsMode(NATIVE)` the legacy renderer measures text as
 *    5 px/char at any size and every claim above would characterize a 1x card).
 *
 * Every geometric check is four-edge containment on `getUnclippedBoundsInRoot` against both the
 * [reachableBand] (the harness window narrowed to the scroll column's own box — a row that slips under the
 * settings app bar is neither readable nor pressable, and the window alone cannot see that) and the window,
 * plus measured floors. Clipped bounds report a half-cut control as exactly the band that happens to be
 * visible, so an action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floors refuse.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short — measured on
 * the sibling settings cards — so [scrollUntilInsideBand] closes the remaining distance in bounded steps, in
 * the direction the measurement says is short, with the sign convention calibrated rather than assumed
 * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped in
 * a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * The two certified windows, as the probe branch measured them: portrait `DpRect(left=0.0.dp,
 * top=0.0.dp, right=411.0.dp, bottom=835.0.dp)` (the `h891dp` qualifier's frame inside the 56 dp of status
 * band this theme does not draw under) and landscape `DpRect(0.0, 0.0, 640.0, 272.0)` (320 less 48 dp),
 * leaving bands of **771 dp** and **208 dp** below the 64 dp app bar the column starts under.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font paragraph tall — which is
 * the pressure this card's single long description is all about.
 *
 * The runners are `ShareColumbaCardFontScaleTest` and `ShareColumbaCardLandscapeTest` — one class per file so
 * CI's filename-based shard discovery selects them.
 */
abstract class ShareColumbaCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card in the band the Settings screen gives it, then certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        renderBand(listOf(wrapper))
    }

    /**
     * The host band — `SettingsScreen`'s card column and nothing else — holding one card per entry of
     * [cards], each rendered through its own wrapper. One `setContent` per test is what the rule allows, so
     * the font-scale non-vacuity comparison puts both copies of the card in this single composition and tells
     * them apart by position instead of by a second render.
     */
    private fun renderBand(cards: List<@Composable (@Composable () -> Unit) -> Unit>) {
        composeRule.setContent {
            ColumbaTheme {
                // The window the containment checks measure against: a `requiredSize` frame carrying the
                // reserved harness tag — never a `fillMaxSize` box, which reports whatever the host handed
                // out — certified by [assertFrameIsWindow] against the size the runner states and against
                // the composition root.
                Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp).testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between them
                    // (`SettingsScreen.kt:324-334`), and that `paddingValues` is the 64 dp `TopAppBar`
                    // (`SettingsScreen.kt:302-311`). Left out, this rig would hand the card a band 64 dp
                    // taller than the user's, so a control could pass here and be stranded on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        // Stand-in for the fourteen cards and conditional banners the page places ahead of
                        // this one (`SettingsScreen.kt:336-615`); see [PAGE_ABOVE_CARD_DP].
                        Box(modifier = Modifier.fillMaxWidth().height(PAGE_ABOVE_CARD_DP.dp))
                        cards.forEach { wrapper -> shareCard(wrapper) }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once, must
     * measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another size —
     * or a box taller than the window the rule actually shows — in which case a control stranded off-screen
     * would still lie "inside the window".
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
            "the harness window $frame does not coincide with the composition root $root, so assertions " +
                "against it are not assertions about the window the rule shows",
            dpNear(frame.left, root.left) &&
                dpNear(frame.top, root.top) &&
                dpNear(frame.right, root.right) &&
                dpNear(frame.bottom, root.bottom),
        )
    }

    /**
     * Non-vacuity of the whole rig: this window must be showing the card in the position the page gives it.
     * The column must publish a positive scroll extent, and the card's tail action must start below the band
     * at rest — otherwise "reachable by scrolling" could be satisfied by content that never left the screen,
     * and a layout that strands it would pass here anyway.
     */
    protected fun assertCardSitsBelowTheBandAtRest() {
        val column = requireSingleScrollColumn()
        val remaining = remainingScrollDp(column)
        assertTrue(
            "the column hosting the card reports $remaining of content under the viewport " +
                "(${axisText(column)}) in this ${windowWidthDp}x$windowHeightDp window: with the " +
                "${PAGE_ABOVE_CARD_DP}dp of page above it, this rig is not measuring the position " +
                "SettingsScreen gives the card",
            remaining > 0.dp,
        )
        val bounds = composeRule.onNode(apkMatcher()).getUnclippedBoundsInRoot()
        val band = reachableBand()
        assertTrue(
            "'${apkLabel()}' starts at ${bounds.top} inside a band ending at ${band.bottom}, so this variant's " +
                "scroll-to checks below would be re-asserting a first-paint claim about a card that never " +
                "left the screen rather than reaching one the user has to scroll to",
            bounds.top > band.bottom,
        )
    }

    /**
     * Chevron, description paragraph and APK action: each brought whole inside the reachable band and the
     * window, the pressables measured tall enough to press, the paragraph measured wide enough to read.
     */
    protected fun assertEveryControlReachableAndUnsquizzed() {
        forEveryControl { control -> assertControlReachable(control) }
    }

    /**
     * The card's last content row — the APK action, `ShareColumbaCard.kt:38-49` — is the end of the
     * scrollable content: measured from the action's own bottom edge, only padding may separate it from the
     * end of the content. A row that grew below the action (or a scroll that could not be finished) fails
     * here even though every containment check above passed, because those only ask that a control fit where
     * the viewport happens to rest.
     *
     * The measurement is scroll-position independent, which is what makes it a claim about the card rather
     * than about the reveal. `scrollUntilInsideBand` stops at the first position where the action is
     * contained, and its 48 dp flicks can leave a gap between the action's bottom and the foot of the band;
     * the distance from the action to the end of the content is therefore the part of it still visible inside
     * the band **plus** the part the axis reports as under the viewport — one number, wherever the scroll
     * stopped. Reading only the second term would let a row shorter than the leftover gap hide in the first.
     */
    protected fun assertApkActionIsTheCardTail() {
        val label = "'${apkLabel()}' action"
        val control = Control(label, apkMatcher(), composeRule.onNode(apkMatcher()))
        val column = requireSingleScrollColumn()
        column.performScrollToNode(control.matcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, control.node)

        assertWithinWindow(control.node)
        assertContainedInBand(control.node, label)
        assertContainedInWindow(control.node, label)

        val bounds = control.node.getUnclippedBoundsInRoot()
        val visibleBelowDp = (reachableBand().bottom - bounds.bottom).coerceAtLeast(0.dp)
        val hiddenBelowDp = remainingScrollDp(column)
        val belowActionDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "after bringing $label into view, ${belowActionDp} of content lies below it " +
                "(${visibleBelowDp} between its bottom edge at ${bounds.bottom} and the foot of the band, " +
                "${hiddenBelowDp} still under the viewport, ${axisText(column)}): at most " +
                "${MAX_TAIL_BELOW_DEEPEST_ROW} of card and screen padding may separate the card's last row " +
                "from the end of the scrollable content in this ${windowWidthDp}x$windowHeightDp window",
            belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ROW,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the nodes the checks above measured really are the enlarged
     * ones. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim
     * kept passing (plan §2.1 item 1).
     *
     * The rule permits one `setContent` per test, so the comparison happens side by side: the same band holds
     * the card twice, unscaled and scaled, and the two copies of the description are told apart by vertical
     * position rather than traversal order — the unscaled card is the band's second child, after the
     * stand-in. The claim is ordering, never a multiple: Android's font-scale table is non-linear, and `2f`
     * renders at an effective ~1.7x (plan §2.1 item 2).
     *
     * The paragraph is the right node to compare: it is the only content of this card whose size is a
     * function of the text at all, so a wrapper that silently dropped the density override shows up here even
     * though the card's fixed-height chrome (40 dp chevron, button insets) would measure the same either way.
     */
    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderBand(listOf({ content -> content() }, scaled))
        val paragraphs = composeRule.onAllNodes(hasText(description(), substring = false))
        val found = paragraphs.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two copies of the card's " +
                "description paragraph between them, found $found: the comparison below could otherwise " +
                "measure one node twice and call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> paragraphs[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the description paragraph measured $enlarged tall in the lower (scaled) card and $unscaled " +
                "tall in the unscaled card above it, in the same ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: the containment checks above would then be " +
                "characterizing a 1x card, not the large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /** Something on or in the card that a user must be able to read or press. */
    private data class Control(
        val label: String,
        val matcher: SemanticsMatcher,
        val node: SemanticsNodeInteraction,
        /** Null for a text row: its height grows with the font by design, so only its width is floored. */
        val heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        /** Null for a pressable: only the paragraph's sideways squeeze is the failure worth catching. */
        val widthFloor: Dp? = null,
    )

    private fun forEveryControl(block: (Control) -> Unit) {
        listOf(
            Control(
                "collapse chevron",
                hasContentDescription(resText(R.string.collapsible_card_collapse)),
                composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            ),
            Control(
                "'${apkLabel()}' action",
                apkMatcher(),
                composeRule.onNode(apkMatcher()),
            ),
            Control(
                "description paragraph",
                hasText(description(), substring = false),
                composeRule.onNode(hasText(description(), substring = false)),
                heightFloor = null,
                widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
            ),
        ).forEach { control ->
            control.node.assertExists("${control.label} must be present in the expanded card")
            block(control)
        }
    }

    /**
     * Reach [control] and measure it: wholly inside the reachable band, wholly inside the window, and inside
     * its own floors. The shared [assertWithinWindow] runs too — it is what the plan prescribes, and it
     * catches overflow on the clipped bounds the containment checks skip.
     *
     * Whether a scroll is involved is measured rather than assumed: no remaining scroll would mean the page
     * already fits this band, so the control would have to be inside it at rest, which is the stricter claim.
     * [assertCardSitsBelowTheBandAtRest] establishes that this rig does need scrolling.
     */
    private fun assertControlReachable(control: Control) {
        val column = requireSingleScrollColumn()
        if (remainingScrollDp(column) > 0.dp) {
            column.performScrollToNode(control.matcher)
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, control.node)
        }

        assertWithinWindow(control.node)
        assertContainedInBand(control.node, control.label)
        assertContainedInWindow(control.node, control.label)
        control.heightFloor?.let { floor -> assertOperableHeight(control.node, control.label, floor) }
        control.widthFloor?.let { floor -> assertReadableWidth(control.node, control.label, floor) }
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a
     * control there still straddled the foot of the band after it (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action until the control lies
     * wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving, so
     * a control that no scroll position can bring inside still fails, on the containment assertions that
     * follow, with the position it reached in the message.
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
     * box. A row that slips behind the column's top edge — under the settings app bar in this rig — is
     * neither readable nor pressable, and the window alone cannot see that.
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

    /**
     * How much of the column's content still lies below the viewport, in dp: `maxValue - value` from the
     * published axis, converted through the display density. A column whose content fits its viewport
     * publishes no `VerticalScrollAxisRange`, which measures as none remaining.
     */
    private fun remainingScrollDp(column: SemanticsNodeInteraction): Dp {
        val axis = SCROLL_AXIS.find(column.snapshotTree()) ?: return 0.dp
        return (axis.groupValues[2].toFloat() - axis.groupValues[1].toFloat()).dp / density()
    }

    /** The axis as the column published it, for failure messages; says so when there is no axis. */
    private fun axisText(column: SemanticsNodeInteraction): String =
        SCROLL_AXIS.find(column.snapshotTree())?.let { "axis at ${it.groupValues[1]} of ${it.groupValues[2]} px" }
            ?: "no VerticalScrollAxisRange published"

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? {
        val config =
            composeRule
                .onNode(hasScrollAction())
                .fetchSemanticsNode("scroll column")
                .config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does not
        // publish throws — which would turn "this column cannot scroll" into a confusing crash.
        return if (config.contains(AXIS_KEY)) config[AXIS_KEY].value() else null
    }

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version reads
     * the delta as the gesture instead (whose positive direction moves content back). Calibrated on the first
     * flick that moves the axis rather than assumed: a layer-C failure must mean "this layout strands a
     * control", never "compose-ui-test changed a sign convention".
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

    /** The node's full measured box, wholly inside the reachable band — operable whole. */
    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, reachableBand(), label, "reachable band")

    /**
     * The node's full measured box, wholly inside the harness window on all four edges. The shared
     * [assertWithinWindow] accepts any overlap, so the strict version lives here and both run.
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
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not wholly " +
                "inside $container, so it cannot be operated or read whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(container, bounds),
        )
    }

    private fun containedBy(
        container: DpRect,
        bounds: DpRect,
    ): Boolean =
        bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
            bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
            bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
            bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP

    /**
     * The control's own height, measured: [floor] or more. Containment alone is not enough — once the rows
     * above have consumed the band, `Column` measures the next child against the height left, and a control
     * squeezed that way still sits wholly inside the window with nothing of it left to press.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor there is nothing to press, even though a " +
                "squeezed box still lies wholly inside the window",
            height >= floor,
        )
    }

    /**
     * The text row's own width, measured: [floor] or more. This is the only check in the rig that can see a
     * paragraph squeezed sideways into a stack of one-word lines — such a row grows taller, stays wholly
     * inside the band, and keeps reporting a plausible box.
     */
    private fun assertReadableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $floor it is no longer a readable paragraph but a " +
                "stack of wrapped fragments",
            width >= floor,
        )
    }

    @Composable
    private fun shareCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            ShareColumbaCard(
                isExpanded = true,
                onExpandedChange = {},
                onNavigateToApkSharing = {},
            )
        }
    }

    /** The card's one action: found by label plus click action, never by enabled-state or substring. */
    private fun apkMatcher(): SemanticsMatcher = hasClickAction() and hasText(apkLabel(), substring = false)

    private fun apkLabel(): String = resText(R.string.settings_share_columba_apk)

    private fun description(): String = resText(R.string.settings_share_columba_description)

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /**
         * Height of the stand-in block above the card, in dp: a lower bound on what `SettingsScreen` stacks
         * between the scroll column's top padding and this card — `NetworkCard`, `IdentityCard`,
         * `PrivacyCard`, `NotificationSettingsCard`, `VoiceCallPermissionsCard`, `AutoAnnounceCard`,
         * `LocationSharingCard`, `MapSourcesCard`, `MessageDeliveryRetrievalCard`, `ImageCompressionCard`,
         * `BottomNavigationCard`, `ThemeSelectionCard`, `BatteryOptimizationCard`, `DataMigrationCard` plus
         * the conditional banners and location/announce blocks between them (`SettingsScreen.kt:336-615`, the
         * share card emitted at `:617`). A collapsed `CollapsibleSettingsCard` is ~80 dp (32 dp of body inset
         * over a 48 dp header row, `CollapsibleSettingsCard.kt:71-129`) and the page spaces cards by 16 dp, so
         * fourteen of them alone exceed this. It exists so the card is not handed the whole band: on the real
         * page this card is reached by scrolling, and that is the claim layer C pins.
         */
        private const val PAGE_ABOVE_CARD_DP = 1300

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:333`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** `ScrollAxisRange(value=…, maxValue=…)` as the column publishes it in the semantics tree. */
        private val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        /** The scroll axis the column publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Measured in both runners: the collapse chevron is 40.0 dp tall (`DpRect(left=564.0, top=1416.0,
         * right=604.0, bottom=1456.0)` in the landscape runner, `left=335.0 … bottom=1456.0` in the portrait
         * one) and the 'Share Columba APK' action 53.5 dp at 2x font
         * (`DpRect(left=32.0, top=1667.5, right=379.0, bottom=1721.0)`) / 40.0 dp at 1x
         * (`DpRect(left=32.0, top=1524.0, right=608.0, bottom=1564.0)`). A floor this low — half the smallest
         * of those — cannot redden correct code, while a row the band squeezed toward zero still reddens it,
         * which is what the floor exists to catch.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest strip the card's description paragraph may render at.
         *
         * Probed, not guessed (throwaway `harness/share-card-probe` branch, whose failure messages printed
         * these boxes): the paragraph is **347.0 dp** wide at 2x font in the 411 dp portrait runner
         * (`DpRect(left=32.0, top=1468.0, right=379.0, bottom=1655.5)`) and **576.0 dp** at 1x in the 640 dp
         * landscape runner (`DpRect(left=32.0, top=1468.0, right=608.0, bottom=1508.0)`). The floor sits at
         * ~28% of the narrowest measurement: far below any correct rendering, far above the one-word-per-line
         * stack (issue 120 measured 34.5 dp for a row squeezed that way) it exists to catch.
         */
        private val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this card. */
        private const val MAX_SCROLL_STEPS = 60

        /**
         * Between the card's last row and the end of the scrollable content only padding may lie: the card
         * body's own 16 dp inset (`CollapsibleSettingsCard.kt:75`), this band's bottom pad
         * (`SCREEN_PADDING_DP`, which the host composes too), and rounding — the axis is reported in pixels,
         * and the in-band part of the distance comes from dp bounds measured at the runner's density. A row
         * that appeared below the action is a whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ROW = 16.dp + SCREEN_PADDING_DP + 8.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
