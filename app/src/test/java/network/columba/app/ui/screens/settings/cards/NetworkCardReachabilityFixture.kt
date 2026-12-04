package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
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
 * Shared wiring for the layer-C variants of [NetworkCard] (issue 127).
 *
 * The card is one non-lazy `Column` body inside `CollapsibleSettingsCard` with no scroll container of its
 * own; in the app it is the first card of the Settings screen's scrolling column
 * (`SettingsScreen.kt:324-334`, the card emitted at `:363-370`, the banners above it conditional and off
 * by default), and that is the shape rendered here, band modifiers included. Its touch surface is the
 * header chevron plus three full-width actions in a fixed order (`NetworkCard.kt:83-127`), so the card's
 * whole contract is geometric: nothing here depends on state the layer-B tests cannot already fake.
 *
 * Two windows, therefore two honest claims, and the fixture states them separately rather than blending
 * them into one "reachable" verb:
 *
 *  - [assertCardBodyVisibleAtRestWithoutScrolling] — phone portrait at 2x font: the band is tall enough
 *    that the card's tail action must be operable *without scrolling anything*. Measured in that window the
 *    band is `DpRect(left=0.0.dp, top=64.0.dp, right=411.0.dp, bottom=891.0.dp)` (827 dp) and the deepest
 *    action's lower edge rests at 735.5 dp, so ~155 dp of band is left over. The check reads the axis and
 *    reddens on a positive range instead of treating a missing one as vacuous, but it does not stop there:
 *    a column that fits its band publishes an axis with `maxValue = 0`, and a bound on `maxValue - value`
 *    is then identically zero whatever lies under the action (the 130 datum in finding
 *    `tail-bound-audit-results.md`), so the portrait tail claim is measured to the card's own container
 *    bottom — a `testTag`-ed box the rig wraps the card in, since `NetworkCard` exposes no `modifier` and
 *    this PR changes no production code.
 *  - [assertEveryActionReachableByScrolling] + [assertDeepestActionRestsAtTheScrollEnd] — short landscape,
 *    where the same content overflows a 256 dp band (`DpRect(left=0.0.dp, top=64.0.dp, right=640.0.dp,
 *    bottom=320.0.dp)` as measured): every action must be bringable whole into the band, and the deepest one
 *    (BLE Connections) must sit at the end of the scrollable content rather than still below it.
 *
 * Every check is four-edge containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the
 * harness window narrowed to the scroll column's own box — a row that slips under the settings app bar is
 * neither readable nor pressable, and the window alone cannot see that) and the window, plus a measured
 * height floor. Clipped bounds report a half-cut control as exactly the band that happens to be visible,
 * so an action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floor refuses.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short — measured on
 * the sibling settings cards and reproduced on this exact band shape — so [scrollUntilInsideBand] closes
 * the remaining distance in bounded steps, in the direction the measurement says is short, with the sign
 * convention calibrated rather than assumed (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks
 * measure against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width
 * and height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over
 * a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font paragraph too tall for
 * the band.
 *
 * The runners are `NetworkCardFontScaleTest` and `NetworkCardLandscapeTest` — one class per file so CI's
 * filename-based shard discovery selects them.
 */
abstract class NetworkCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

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
     * [cards], each rendered through its own wrapper. One `setContent` per test is what the rule allows,
     * so the font-scale non-vacuity comparison puts both copies of the card in this single composition and
     * tells them apart by position instead of by a second render.
     */
    private fun renderBand(cards: List<@Composable (@Composable () -> Unit) -> Unit>) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:302-311`). Left out, this rig would hand the card a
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
                    ) {
                        cards.forEach { wrapper -> networkCard(wrapper) }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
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
     * The first-paint contract: chevron plus all three actions whole inside the band and the window, at the
     * scroll position the user meets the card at — none. The band must publish no positive scroll extent
     * for this to mean anything, and that is asserted first rather than assumed away.
     */
    protected fun assertCardBodyVisibleAtRestWithoutScrolling() {
        assertNothingIsHiddenBelowTheFold()
        forEveryControl { control -> assertControlAtRest(control) }
    }

    /**
     * The overflow contract, used by the runner whose band is too short for the card: the column must
     * publish a positive range (non-vacuity), then each action must arrive whole inside the band after
     * `performScrollToNode` plus the closing `ScrollBy` flicks.
     */
    protected fun assertEveryActionReachableByScrolling() {
        val extent =
            requireNotNull(scrollExtent()) {
                "the column hosting the card publishes no VerticalScrollAxisRange, so nothing in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window needed scrolling and the " +
                    "scroll-to checks below would prove nothing"
            }
        assertTrue(
            "the column hosting the card reports a zero scroll range (axis $extent) in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window, so the scroll-to checks below " +
                "would prove nothing about reachability",
            extent.maxValue - extent.value > 0f,
        )
        forEveryControl { control -> assertControlByScrolling(control) }
    }

    /**
     * The card's deepest control is the tail of the scrollable content: with it brought into view, only
     * card and screen padding may still lie under the viewport. A row that grew below the BLE action — or a
     * scroll that could not be finished — fails here even though every single containment check above
     * passed, because those only ask that a control fit once it is where the viewport rests.
     *
     * The published `ScrollAxisRange` is in pixels (the `verticalScroll` modifier publishes px offsets), so
     * the axis is converted through the display density before it is compared with a dp bound. This column
     * is a plain `verticalScroll`, not a lazy list, so every child has been measured and `maxValue` is
     * exact rather than extrapolated.
     */
    protected fun assertDeepestActionRestsAtTheScrollEnd() {
        val label = resText(R.string.settings_network_ble_connections)
        val control = Control("BLE Connections action", bleMatcher(), composeRule.onNode(bleMatcher()))
        val column = requireSingleScrollColumn()
        column.performScrollToNode(control.matcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, control.node)

        assertWithinWindow(control.node)
        assertContainedInBand(control.node, control.label)
        assertContainedInWindow(control.node, control.label)
        assertOperableHeight(control.node, control.label)

        val axis = requireNotNull(scrollExtent()) { "the column hosting the card published no VerticalScrollAxisRange" }
        val leftoverDp = (axis.maxValue - axis.value) / density()
        assertTrue(
            "after scrolling to the '$label' action the column still reports ${leftoverDp}dp of content " +
                "under the viewport (axis at ${axis.value} of ${axis.maxValue} px): at most " +
                "${MAX_TAIL_BELOW_DEEPEST_ACTION_DP} of card and screen padding may remain below the " +
                "deepest control in this ${windowWidthDp}x$windowHeightDp window",
            leftoverDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP.value,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the actions the checks above measured really are the enlarged
     * ones. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim
     * kept passing (plan §2.1 item 1).
     *
     * The rule permits one `setContent` per test, so the comparison happens side by side: the same band
     * holds the card twice, unscaled and scaled, and the two copies of an action are told apart by vertical
     * position rather than traversal order — the unscaled card is the band's first child. The claim is
     * ordering, never a multiple: Android's font-scale table is non-linear, and `2f` renders at an
     * effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderBand(listOf({ content -> content() }, scaled))
        val label = resText(R.string.settings_network_view_status)
        val actions = composeRule.onAllNodes(statusMatcher())
        val found = actions.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two '$label' actions between " +
                "them, found $found: the comparison below could otherwise measure one control twice and " +
                "call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> actions[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the '$label' action measured $enlarged tall in the lower (scaled) card and $unscaled tall in " +
                "the unscaled card above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window: the containment checks above would then be characterizing a 1x card, not the " +
                "large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /** A touch surface of the card: how to find it, and what to call it in a failure. */
    private data class Control(
        val label: String,
        val matcher: SemanticsMatcher,
        val node: SemanticsNodeInteraction,
    )

    private fun forEveryControl(block: (Control) -> Unit) {
        listOf(
            Control(
                "collapse chevron",
                hasContentDescription(resText(R.string.collapsible_card_collapse)),
                composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            ),
            Control(
                "'${resText(R.string.settings_network_view_status)}' action",
                statusMatcher(),
                composeRule.onNode(statusMatcher()),
            ),
            Control(
                "'${resText(R.string.settings_network_manage_interfaces)}' action",
                manageMatcher(),
                composeRule.onNode(manageMatcher()),
            ),
            Control(
                "'${resText(R.string.settings_network_ble_connections)}' action",
                bleMatcher(),
                composeRule.onNode(bleMatcher()),
            ),
        ).forEach { control ->
            control.node.assertExists("${control.label} must be present in the expanded card")
            block(control)
        }
    }

    private fun statusMatcher(): SemanticsMatcher = hasClickAction() and hasText(resText(R.string.settings_network_view_status), substring = false)

    /**
     * The interface-management action is found by its label, not by an enabled-state matcher: this rig
     * renders the non-shared values, so it is enabled, and a matcher that keyed on enabled/disabled would
     * silently stop matching the moment the card's guard changed shape.
     */
    private fun manageMatcher(): SemanticsMatcher = hasClickAction() and hasText(resText(R.string.settings_network_manage_interfaces), substring = false)

    private fun bleMatcher(): SemanticsMatcher = hasClickAction() and hasText(resText(R.string.settings_network_ble_connections), substring = false)

    /**
     * The card inside the box the portrait tail claim measures against. `NetworkCard` takes no `modifier`, so
     * the tag has to live on a wrapper the rig owns.
     */
    @Composable
    private fun networkCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            Box(modifier = Modifier.testTag(CARD_CONTAINER_TAG)) {
                NetworkCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    onViewStatus = {},
                    onManageInterfaces = {},
                    onBleConnections = {},
                )
            }
        }
    }

    /** Whole inside the band, whole inside the window, tall enough to press — at the rest position. */
    private fun assertControlAtRest(control: Control) {
        assertWithinWindow(control.node)
        assertContainedInBand(control.node, control.label)
        assertContainedInWindow(control.node, control.label)
        assertOperableHeight(control.node, control.label)
    }

    /** Scroll [control] into the band, close any distance the reveal leaves, then measure it whole. */
    private fun assertControlByScrolling(control: Control) {
        val column = requireSingleScrollColumn()
        column.performScrollToNode(control.matcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, control.node)
        assertWithinWindow(control.node)
        assertContainedInBand(control.node, control.label)
        assertContainedInWindow(control.node, control.label)
        assertOperableHeight(control.node, control.label)
    }

    /**
     * The band publishes no positive scroll extent, and the card keeps nothing below its deepest action:
     * everything the card holds is above the fold at rest.
     *
     * Read from the axis rather than from `assertIsDisplayed` on each label, because a `verticalScroll`
     * column either drops the axis or publishes it with zero extent when its content fits, and either way
     * "nothing under the viewport" is the measurement that says so (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`). Precisely because that is what
     * the reading reports, the axis cannot also be the tail bound: `maxValue - value` is identically `0` for
     * every layout that keeps the card inside the band, so a row grown beneath the BLE action is invisible
     * to it up to the ~155 dp of free band plus the bound — the 130 datum in finding
     * `tail-bound-audit-results.md`, where the same form passed 252 dp of hidden content on a sibling card.
     *
     * So the two shapes are asserted separately. With a positive extent the card has outgrown the band and
     * the claim is the two-term one: the distance from the action's own bottom edge to the end of the
     * content, i.e. what is still visible inside the band **plus** what the axis reports under the viewport
     * (terms unclamped, per 137 datum (c): a tail row taller than the band pays with its own overhang, not
     * with a false failure). With the extent at zero — measured in this runner — the visible term goes to the
     * **card's own container bottom**, where anything the card grows under its tail action must show up in
     * full; measured to the raw band foot instead it would count ~155 dp of empty band and redden correct
     * code. Both terms are printed, so a failure attributes itself.
     */
    private fun assertNothingIsHiddenBelowTheFold() {
        val bounds = composeRule.onNode(bleMatcher()).getUnclippedBoundsInRoot()
        val extent = scrollExtent()
        val value = extent?.value ?: 0f
        val maxValue = extent?.maxValue ?: 0f
        if (maxValue > 0f) {
            val visibleBelowDp = reachableBand().bottom - bounds.bottom
            val hiddenBelowDp = ((maxValue - value) / density()).dp
            val belowActionDp = visibleBelowDp + hiddenBelowDp
            assertTrue(
                "the column hosting the card has $belowActionDp below its deepest action " +
                    "'${resText(R.string.settings_network_ble_connections)}' — $visibleBelowDp between its " +
                    "bottom edge at ${bounds.bottom} and the foot of the band, plus $hiddenBelowDp under the " +
                    "viewport (axis at $value of $maxValue px) — in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window, so this variant can no longer " +
                    "claim the card's tail action is reachable without scrolling: at most " +
                    "$MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and screen padding may separate it from the " +
                    "end of the content",
                belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_CONTAINER_TAG).getUnclippedBoundsInRoot().bottom
            val belowActionDp = cardBottom - bounds.bottom
            assertTrue(
                "the card still holds $belowActionDp beneath its deepest action " +
                    "'${resText(R.string.settings_network_ble_connections)}' (bottom edge ${bounds.bottom}) " +
                    "inside its own container, which ends at $cardBottom, in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window (axis at $value of $maxValue px, " +
                    "so nothing hides under the viewport and every dp below the action belongs to the card): " +
                    "at most $MAX_TAIL_INSIDE_CARD_DP of card inset may sit below it",
                belowActionDp <= MAX_TAIL_INSIDE_CARD_DP,
            )
        }
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a
     * switch there still straddled the foot of the 272 dp band by 6.5 dp after it, the shape issue 115
     * recorded (`compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action until the control lies
     * wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving,
     * so a control that no scroll position can bring inside still fails, on the containment assertions
     * that follow, with the position it reached in the message.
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

    /** The column's published scroll range in px, or null when it publishes no vertical scroll axis. */
    private fun scrollExtent(): ScrollExtent? {
        val config =
            requireSingleScrollColumn()
                .fetchSemanticsNode("scroll column")
                .config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does
        // not publish throws — which would turn "this column cannot scroll" into a confusing crash.
        if (!config.contains(AXIS_KEY)) return null
        val axis = config[AXIS_KEY]
        return ScrollExtent(axis.value(), axis.maxValue())
    }

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? = scrollExtent()?.value

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version
     * reads the delta as the gesture instead (whose positive direction moves content back). Calibrated on
     * the first flick that moves the axis rather than assumed: a layer-C failure must mean "this layout
     * strands a control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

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
     * The control's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against the
     * height left, and a button squeezed that way still sits wholly inside the window with nothing of it
     * left to press.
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
                "press, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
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

    /** The `ScrollAxisRange` the band publishes, in pixels. */
    private data class ScrollExtent(
        val value: Float,
        val maxValue: Float,
    )

    companion object {
        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Measured in the portrait runner at 2x font: the collapse chevron is 40.0 dp tall and each of the
         * three actions 53.5 dp (`w=347.0`), so a floor this low cannot redden correct code, while a row the
         * band squeezed to nothing still trends to zero — which is what the floor exists to catch.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this card. */
        private const val MAX_SCROLL_STEPS = 60

        /**
         * With the card's deepest control in view, only padding may still lie under the viewport: the card
         * body's own 16 dp inset (`CollapsibleSettingsCard.kt:75`), this band's bottom pad
         * (`SCREEN_PADDING_DP`, which the host composes too), and rounding from the axis' pixel units to
         * dp. A stranded control is a whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /**
         * The portrait check's zero-extent bound. With the axis at rest (`axis at 0.0 of 0.0 px`, measured)
         * nothing hides under the viewport, so everything between the deepest action and the card's own lower
         * edge has to be the `CollapsibleSettingsCard` body's 16 dp bottom inset
         * (`CollapsibleSettingsCard.kt:66-74`) — measured **16.0 dp** here, the BLE button's lower edge at
         * 735.5 dp inside a container ending at 751.5 dp. The 120 dp proof mutant pushes this card 17.0 dp
         * past the viewport, so it leaves this branch and lands in the two-term one, which measures
         * **164.0 dp** (155.5 dp of empty band under the action + 8.5 dp under the viewport) and reddens.
         */
        private val MAX_TAIL_INSIDE_CARD_DP = 16.dp + 8.dp

        /** The scroll axis the band publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** The rig's own box around the card, for the zero-extent tail measurement (no production tag). */
        private const val CARD_CONTAINER_TAG = "network-card-container"
    }
}
