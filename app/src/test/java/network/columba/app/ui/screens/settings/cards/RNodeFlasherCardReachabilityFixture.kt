package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared wiring for the layer-C variants of [RNodeFlasherCard] (issue 130).
 *
 * The card is a header plus four body nodes — two hint lines and *two* stacked full-width route buttons
 * (`RNodeFlasherCard.kt:49-89`) — with no scroll container of its own; in the app it sits in the Settings
 * screen's scrolling column (`SettingsScreen.kt:329-334`, the card emitted at `:623-628`), and that is the
 * shape rendered here, band modifiers included. Its reachability contract is therefore about a stack the
 * user works top-down: the collapse chevron and the primary route ("Open RNode Flasher") must be operable
 * the moment the card opens, the secondary one ("Update Pyxis"), which is the tail of the whole card, must
 * be bringable whole into the band, and the card must not grow into something taller than the band.
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against the [reachableBand] (the harness window
 * narrowed to the scroll column's own box) and against the window: clipped bounds report a half-cut control
 * as exactly the band that happens to be visible, so an action that cannot be operated whole would pass on
 * them (finding `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any
 * overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because
 * a `Column` measures each child against the height left in the band, a control squeezed to a sliver still
 * lies wholly inside it, so each control additionally carries measured size floors, including a width floor:
 * both route buttons are `fillMaxWidth`, so a horizontally collapsed body would otherwise pass every other
 * check (see [assertOperable]).
 *
 * Where a control is not in the band on first paint the distance is closed with the band's own
 * `performScrollToNode`, and the residual is asserted rather than assumed: measured on unmodified
 * production in the 640x320dp window the card is 16 dp taller than the band (its tail button measures
 * `DpRect(left=32.0, top=296.0, right=608.0, bottom=336.0)` against a band foot of 320) and the reveal
 * lands it wholly inside, so no further flick is attempted. The finding that a reveal can stop a few dp
 * short (`compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`) would therefore show up
 * here as a containment failure naming the position reached. Which controls need a reveal at all is the
 * measurement above: [assertPrimaryActionVisibleWithoutScrolling] and
 * [assertSecondaryActionVisibleWithoutScrolling] demand first-paint containment; only the landscape runner
 * lets the tail button be revealed.
 *
 * The one residual claim — nothing may hide below the card's deepest action — is measured from that
 * control's own bottom edge, never from the viewport, per
 * `.scratch/ui-extraction-harness/findings/tail-check-must-measure-from-control-edge-not-viewport.md`;
 * [assertDeepestActionRestsAtTheScrollEnd] prints its two terms apart so a rig shortfall and a grown
 * card body cannot be confused for each other.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font row too tall for the band.
 *
 * The runners are `RNodeFlasherCardFontScaleTest` and `RNodeFlasherCardLandscapeTest` — one class per file
 * so CI's filename-based shard discovery selects them.
 */
abstract class RNodeFlasherCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card inside the band the app actually gives it, then certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        renderInHostBand { flasherCard(wrapper) }
    }

    /**
     * The band [RNodeFlasherCard] has to live in, with nothing else in it: certification that the frame the
     * containment checks measure against really is this window comes from [assertFrameIsWindow].
     */
    private fun renderInHostBand(content: @Composable ColumnScope.() -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:329-334`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:305-315`). Left out, this rig would hand the card a
                    // band 64 dp taller than the user's, so a control could pass here and be stranded on
                    // the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                        content = content,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    @Composable
    private fun flasherCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            RNodeFlasherCard(
                isExpanded = true,
                onExpandedChange = {},
                onOpenFlasher = {},
                onOpenPyxisUpdater = {},
            )
        }
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another
     * size — or a box taller than the window the rule actually shows — in which case an action stranded
     * off-screen would still lie "inside the window".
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

    /**
     * The collapse chevron: the card-chrome control that must never need a scroll. Matched in the MERGED
     * tree so the box measured is the 48 dp `IconButton` touch target, not the 24 dp icon inside it
     * (`CollapsibleSettingsCard.kt:115-131`) — the smaller node would pass containment while the target
     * still hung over the band edge.
     */
    protected fun assertCollapseChevronStaysInsideWindow() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
        chevron.assertExists("the expanded card must offer a collapse action")
        assertReachable(chevron, "collapse chevron", widthFloor = false)
    }

    /**
     * The primary route without any scrolling: whole inside the band, whole inside the window, big enough
     * to press. Everything the user needs is painted above it, so this is where a grown hint line or a
     * taller gap strands the action the card was opened for.
     */
    protected fun assertPrimaryActionVisibleWithoutScrolling() {
        assertReachable(flasherAction(), flasherLabel(), widthFloor = true)
    }

    /** The secondary route on first paint as well — the claim the tall portrait band can honestly make. */
    protected fun assertSecondaryActionVisibleWithoutScrolling() {
        assertReachable(pyxisAction(), pyxisLabel(), widthFloor = true)
    }

    /**
     * The secondary route after the band has revealed it, then the same strict checks. [revealIntoBand]
     * refuses to scroll a column that publishes no positive range, so a control stranded by a body that
     * grew past the band — rather than merely below the fold — fails there instead of being asserted in
     * place.
     */
    protected fun assertSecondaryActionReachableByScrolling() {
        val label = pyxisLabel()
        val node = pyxisAction()
        revealIntoBand(node, label)
        assertReachable(node, label, widthFloor = true)
    }

    /**
     * The card as it stands must not make the settings column scrollable: with this one card in the band
     * the published scroll extent is at most padding. The short card is what makes the first-paint claims
     * above the right contract, and the moment the body grows past the band — a longer hint, an extra
     * action — the extent goes positive and this reddens instead of quietly turning "visible" into
     * "reachable after scrolling".
     *
     * The axis may be read as-is in this one: there is no reveal in play, so the claim is precisely that
     * the fold already coincides with the end of the content and nothing waits under it. What it cannot
     * see is a row that grows beneath the tail while the card still fits the band — the extent stays zero
     * then — and that is covered by [assertDeepestActionRestsAtTheScrollEnd], measured from the action's
     * own bottom edge instead of the viewport's.
     */
    protected fun assertNothingLiesBelowTheActionOnFirstPaint() {
        val extent = scrollExtent()
        val extentDp = extent?.let { it.maxValue / density() } ?: 0f
        assertTrue(
            "the band hosting the expanded card publishes a ${extentDp}dp scroll extent in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: this card ends with its deepest " +
                "action and must leave nothing to scroll for, so at most " +
                "$MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and screen padding may fall outside the band",
            extentDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP.value,
        )
    }

    /**
     * The tail of the card is the tail of the scrollable content: once the band has revealed the deepest
     * action it lies whole inside band and window, and the content below that action's own bottom edge is
     * at most [MAX_TAIL_BELOW_DEEPEST_ACTION_DP] — the card's inset plus this band's page padding plus
     * rounding from the axis' pixel units. Catches the shape issue 115 recorded for the offline-map cards
     * — a card taller than the band, whose tail row can never be shown whole at any scroll position — and
     * any content added beneath the button, which would leave the axis with real extent even after the
     * reveal.
     *
     * The bound is measured from the CONTROL's edge, never from the viewport
     * (`findings/tail-check-must-measure-from-control-edge-not-viewport.md`): `maxValue - value` answers
     * "how much content sits under the fold", not "how much sits under the action", and the two agree only
     * when the reveal happens to set the action's bottom on the foot of the band — so a reveal that stops
     * `g` short of the foot hides any row shorter than `g + bound` from the viewport form while every
     * containment check still passes. The distance from the action's edge to the end of the content is
     * scroll-position independent, so it is taken as two separately printed terms: the part still visible
     * between the action's bottom and the band foot, plus the part the axis reports under the viewport.
     * They are not interchangeable — a large first term means the reveal stopped short (a rig problem), a
     * large second term means content grew beneath the tail (a product problem).
     *
     * The band-foot term is meaningful only while the content reaches the foot. A `verticalScroll` column
     * whose content fits the band still publishes an axis, it just reports zero extent (measured in the
     * 411x891dp runner: `axis at 0.0 of 0.0px`), and there the band's foot is not the end of the content —
     * what lies under a short card is empty band. So that regime takes the same distance to the card's own
     * bottom edge against [MAX_TAIL_INSIDE_CARD_DP]; a bound measured to the foot would characterize the
     * window instead of the card, and would fail correct code in a band three times the card's height.
     */
    protected fun assertDeepestActionRestsAtTheScrollEnd() {
        val label = pyxisLabel()
        val node = pyxisAction()
        revealIntoBand(node, label)
        assertReachable(node, label, widthFloor = true)
        val bounds = node.getUnclippedBoundsInRoot()

        val extent = scrollExtent()
        if (extent == null || extent.maxValue == 0f) {
            val cardBottom = cardContainer().getUnclippedBoundsInRoot().bottom
            val belowActionDp = (cardBottom - bounds.bottom).coerceAtLeast(0.dp)
            assertTrue(
                "'$label' bottoms out at ${bounds.bottom} but the card's own box runs to $cardBottom, so " +
                    "$belowActionDp of the card lies below its deepest action in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window: at most " +
                    "$MAX_TAIL_INSIDE_CARD_DP of card inset may do that. The band reports no scroll extent " +
                    "here, so nothing is waiting under the fold — the row is on screen and the card has " +
                    "simply grown taller beneath its tail action than its own padding explains",
                belowActionDp <= MAX_TAIL_INSIDE_CARD_DP,
            )
            return
        }

        val band = reachableBand()
        val visibleBelowDp = (band.bottom - bounds.bottom).coerceAtLeast(0.dp)
        val hiddenBelowDp = ((extent.maxValue - extent.value) / density()).dp
        val belowActionDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "after revealing the card's deepest action '$label' there is $belowActionDp of content " +
                "below it: $visibleBelowDp visible between its bottom edge at ${bounds.bottom} and the foot " +
                "of the band at ${band.bottom}, $hiddenBelowDp more reported by the axis as under the " +
                "viewport (axis at ${extent.value} of ${extent.maxValue}px). At most " +
                "$MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and screen padding may separate the card's tail " +
                "from the end of the content in this ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window — a large visible term means the reveal stopped short of the band foot, a large " +
                "hidden term means content grew beneath the action",
            belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
        )
    }

    /**
     * Non-vacuity of the whole font-scale variant: the action the checks above measured really is the
     * enlarged one. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment
     * claim kept passing (plan §2.1 item 1).
     *
     * `createAndroidComposeRule` permits one `setContent` per test, so the comparison happens side by
     * side: the same band holds the card twice, unscaled and scaled, and the two primary actions are told
     * apart by vertical position rather than by traversal order — the unscaled card is the band's first
     * child, so its action is the upper one. The claim is ordering, never a multiple: Android's font-scale
     * table is non-linear, and `2f` renders at an effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertRouteActionGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderInHostBand {
            flasherCard { content -> content() }
            flasherCard(scaled)
        }
        val label = flasherLabel()
        val actions = composeRule.onAllNodes(matcherFor(label))
        val found = actions.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two '$label' actions " +
                "between them, found $found: the comparison below could otherwise measure one control " +
                "twice and call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> actions[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the '$label' action measured $enlarged tall in the lower (scaled) card and $unscaled tall " +
                "in the unscaled card above it, in the same ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: the containment checks above would then be " +
                "characterizing a 1x card, not the large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /**
     * Whole-in-band, whole-in-window, operably sized, plus the plan's overlap check. [widthFloor] applies
     * only to the card's two `fillMaxWidth` route buttons: the chevron's own box is a 48 dp icon target,
     * so a floor that means "not a collapsed column" would fail it on correct code.
     */
    private fun assertReachable(
        node: SemanticsNodeInteraction,
        label: String,
        widthFloor: Boolean,
    ) {
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperable(node, label, widthFloor)
    }

    /**
     * Bring [node] into the band with the column's own `performScrollToNode`, or explain why that is not
     * possible. Already-contained controls return untouched, which is what makes the portrait variant's
     * claims first-paint claims even through this helper.
     */
    private fun revealIntoBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        if (containedBy(reachableBand(), node.getUnclippedBoundsInRoot())) return
        // Out of the band with nothing to scroll is stranded, not merely below the fold.
        val extent = scrollExtent()
        assertTrue(
            "'$label' lies outside the band of this ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window at ${node.getUnclippedBoundsInRoot()} and the hosting column publishes no " +
                "positive scroll range (got $extent): no scroll position can bring it inside",
            extent != null && extent.maxValue > 0f,
        )
        requireSingleScrollColumn().performScrollToNode(matcherFor(label))
        composeRule.waitForIdle()
    }

    /** The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's own box. */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = requireSingleScrollColumn().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /** The column's published scroll extent in px, or null when it publishes no vertical scroll axis. */
    private fun scrollExtent(): ScrollExtent? {
        val config = requireSingleScrollColumn().fetchSemanticsNode("scroll column").config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does
        // not publish throws — which would turn "this column cannot scroll" into a confusing crash.
        if (!config.contains(AXIS_KEY)) return null
        val axis = config[AXIS_KEY]
        return ScrollExtent(axis.value(), axis.maxValue())
    }

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column around the card, found $found: the containment " +
                "checks below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /**
     * The card's own box, for the tail bound when the band outgrows the card.
     * `CollapsibleSettingsCard`'s rounded surface publishes a `Shape` semantics node — the `IsContainer`
     * node with the 12 dp `RoundedCornerShape` that both goldens record — and it is the only node whose
     * direct children include the title, so `hasAnyChild` pins the card and not one of its ancestors
     * (the idiom that makes a semantics-less container measurable at all).
     */
    private fun cardContainer(): SemanticsNodeInteraction {
        val cards = composeRule.onAllNodes(hasAnyChild(hasText(resText(R.string.firmware_flashers_title), substring = false)))
        val found = cards.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one node whose direct children carry the card title (the card's own box), " +
                "found $found: the tail bound would not know which edge ends the card",
            found == 1,
        )
        return cards[0]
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
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not " +
                "wholly inside $container, so this action cannot be operated whole in this " +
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
     * The control's own box, measured: at least [MIN_OPERABLE_HEIGHT_DP] tall, and for the two route
     * buttons also [MIN_OPERABLE_WIDTH_DP] wide. Containment alone is not enough — once the rows above
     * have consumed the band, `Column` measures the next child against the height left, and a button
     * squeezed that way still sits wholly inside the window with nothing of it left to press; and both
     * route buttons are `fillMaxWidth`, so a horizontal collapse of the card body would otherwise pass
     * every check above.
     */
    private fun assertOperable(
        node: SemanticsNodeInteraction,
        label: String,
        widthFloor: Boolean,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to " +
                "press, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
        if (!widthFloor) return
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: both route buttons are `fillMaxWidth` (natural " +
                "${(windowWidthDp - (SCREEN_PADDING_DP + CARD_PADDING_DP) * 2).value}dp here), so a box " +
                "this narrow is a collapsed body rather than a button",
            width >= MIN_OPERABLE_WIDTH_DP,
        )
    }

    private fun flasherAction(): SemanticsNodeInteraction = composeRule.onNode(matcherFor(flasherLabel()))

    private fun pyxisAction(): SemanticsNodeInteraction = composeRule.onNode(matcherFor(pyxisLabel()))

    /** The clickable node whose merged label is [label]; its `description` names the control in failures. */
    private fun matcherFor(label: String) = hasClickAction() and hasText(label, substring = false)

    private fun flasherLabel(): String = resText(R.string.firmware_flashers_open_rnode)

    private fun pyxisLabel(): String = resText(R.string.pyxis_update_attachment_action)

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    /** The `ScrollAxisRange` the band publishes, in pixels. */
    private data class ScrollExtent(
        val value: Float,
        val maxValue: Float,
    )

    companion object {
        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under both buttons' natural 48 dp and the chevron's, well above a squeezed control's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * A fraction of either button's natural width, which is the window minus this band's side padding
         * and the card's own 16 dp inset — 347 dp in the 411 dp portrait runner, 576 dp in the 640 dp
         * landscape one. Far above a collapsed box, far below either real value, so it reddens a squeeze
         * without pinning the window width.
         */
        private val MIN_OPERABLE_WIDTH_DP = 100.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:333`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** `CollapsibleSettingsCard`'s own inner padding (`CollapsibleSettingsCard.kt:75`). */
        private val CARD_PADDING_DP = 16.dp

        /**
         * From the card's deepest action's own bottom edge to the end of the scrolled content, only
         * padding may count: the card body's own 16 dp inset (`CollapsibleSettingsCard.kt:75`) plus this
         * band's bottom pad (`SCREEN_PADDING_DP`), and rounding from the axis' pixel units. A row inserted
         * under the action grows the measured distance by its full height, so a bound this tight still
         * reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = CARD_PADDING_DP + SCREEN_PADDING_DP + 8.dp

        /**
         * Where the band reports no scroll extent the card is the whole content, so its tail action may
         * have only the card's own 16 dp inner inset beneath it. A row inserted under the button grows
         * this by its full height, which is the failure that branch exists to see.
         */
        private val MAX_TAIL_INSIDE_CARD_DP = CARD_PADDING_DP + 8.dp

        /** The scroll axis the band publishes once it is scrollable (`VerticalScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
