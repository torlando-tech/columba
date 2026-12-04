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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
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
 * Shared wiring for the layer-C variants of [SharedInstanceBannerCard] (issue 132).
 *
 * The card is one non-lazy `Column` body with no scroll container of its own; in the app it is the FIRST
 * entry of the Settings screen's scrolling column (`SettingsScreen.kt:324-333`, the banner emitted at
 * `:343-357` above the cards), and that is the shape rendered here, band modifiers included. Its seam makes
 * it the tallest of the settings cards in the client state — body, three bullets, the toggle row, the hint,
 * the RPC key label, the field-and-Save row, and a trailing hint — so it is the settings card whose tail is
 * most likely to strand below a short band, and the one whose reachability claim matters most.
 *
 * Two windows, therefore two honest claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertCardBodyVisibleAtRestWithoutScrolling] — the band is tall enough that the card's tail control
 *    must be operable *without scrolling anything*. It is only worth making because the band publishes no
 *    positive scroll extent, and that is measured first rather than assumed (finding
 *    `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`).
 *  - [assertEveryActionReachableByScrolling] + [assertLastContentRowRestsAtTheScrollEnd] — the short band,
 *    where the same content overflows: every control must be bringable whole into the band, and the card's
 *    last row (the RPC-key paste hint) must sit at the END of the scrollable content rather than still below
 *    it, so no row exists that no scroll position can show.
 *
 * Every check is four-edge containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the
 * harness window narrowed to the scroll column's own box — a control that slips under the settings app bar
 * is neither readable nor pressable, and the window alone cannot see that) and the window, plus a measured
 * height floor. Clipped bounds report a half-cut control as exactly the band that happens to be visible, so
 * an action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floor refuses.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal can stop short, so
 * [scrollUntilInsideBand] closes the remaining distance in bounded steps, in the direction the measurement
 * says is short, with the sign convention calibrated rather than assumed (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped in
 * a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes this card's paragraphs too tall for
 * the band.
 *
 * The runners are `SharedInstanceBannerCardFontScaleTest` and `SharedInstanceBannerCardLandscapeTest` — one
 * class per file so CI's filename-based shard discovery selects them.
 */
abstract class SharedInstanceBannerCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded client-state card in the band the Settings screen gives it, then certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        renderBand(listOf(wrapper))
    }

    /**
     * The host band — `SettingsScreen`'s card column and nothing else — holding one card per entry of
     * [cards], each rendered through its own wrapper. One `setContent` per test is what the rule allows, so
     * the font-scale non-vacuity comparison puts both copies of the card in this single composition and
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
                    // `TopAppBar` (`SettingsScreen.kt:303-311`). Left out, this rig would hand the card a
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
                        cards.forEach { wrapper -> sharedInstanceBannerCard(wrapper) }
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
            "the harness window $frame does not coincide with the composition root $root, so " +
                "assertions against it are not assertions about the window the rule shows",
            dpNear(frame.left, root.left) &&
                dpNear(frame.top, root.top) &&
                dpNear(frame.right, root.right) &&
                dpNear(frame.bottom, root.bottom),
        )
    }

    /**
     * The first-paint contract: chevron plus every body control whole inside the band and the window, at the
     * scroll position the user meets the card at — none. The band must publish no positive scroll extent for
     * this to mean anything, and that is asserted first rather than assumed away.
     */
    protected fun assertCardBodyVisibleAtRestWithoutScrolling() {
        assertNothingIsHiddenBelowTheFold()
        forEveryControl { control -> assertControlAtRest(control) }
    }

    /**
     * The overflow contract, used by the runner whose band is too short for the card: the column must
     * publish a positive range (non-vacuity), then each control must arrive whole inside the band after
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
     * The card's last content row — the RPC-key paste hint under the Save button — is the tail of the
     * scrollable content: with it brought into view, only card and screen padding may still lie under the
     * viewport. A row that grew below the hint (or a scroll that could not be finished) fails here even
     * though every single containment check passed, because those only ask that a control fit once it is
     * where the viewport rests.
     *
     * The published `ScrollAxisRange` is in pixels (the `verticalScroll` modifier publishes px offsets), so
     * the axis is converted through the display density before it is compared with a dp bound. This column
     * is a plain `verticalScroll`, not a lazy list, so every child has been measured and `maxValue` is exact
     * rather than extrapolated.
     */
    protected fun assertLastContentRowRestsAtTheScrollEnd() {
        val row = lastContentRow()
        val label = resText(R.string.settings_shared_rpc_key_hint)
        row.assertExists("the RPC key hint row must be the card's last content row")
        val column = requireSingleScrollColumn()
        column.performScrollToNode(hasText(label, substring = false))
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, row)

        assertWithinWindow(row)
        assertContainedInBand(row, label)
        assertContainedInWindow(row, label)

        val axis = requireNotNull(scrollExtent()) { "the column hosting the card published no VerticalScrollAxisRange" }
        val leftoverDp = (axis.maxValue - axis.value) / density()
        assertTrue(
            "after scrolling to the '$label' row the column still reports ${leftoverDp}dp of content " +
                "under the viewport (axis at ${axis.value} of ${axis.maxValue} px): at most " +
                "${MAX_TAIL_BELOW_LAST_ROW_DP} of card and screen padding may remain below the " +
                "deepest row in this ${windowWidthDp}x$windowHeightDp window",
            leftoverDp <= MAX_TAIL_BELOW_LAST_ROW_DP.value,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the controls the checks above measured really are the enlarged
     * ones. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim
     * kept passing (plan §2.1 item 1).
     *
     * The rule permits one `setContent` per test, so the comparison happens side by side: the same band holds
     * the card twice, unscaled and scaled, and the two copies of a control are told apart by vertical
     * position rather than traversal order — the unscaled card is the band's first child. The claim is
     * ordering, never a multiple: Android's font-scale table is non-linear, and `2f` renders at an effective
     * ~1.7x (plan §2.1 item 2).
     *
     * The measured control is the RPC key field: its height is text-derived (`bodySmall` inside a bordered
     * box), so it grows with the font scale, and it is the one node of this card that carries a `SetText`
     * action and can therefore be located without depending on a label's exact wording.
     */
    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderBand(listOf({ content -> content() }, scaled))
        val fields = composeRule.onAllNodes(hasSetTextAction())
        val found = fields.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two RPC key fields between " +
                "them, found $found: the comparison below could otherwise measure one field twice and " +
                "call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> fields[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the RPC key field measured $enlarged tall in the lower (scaled) card and $unscaled tall in " +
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

    /**
     * Every operable surface of the expanded client-state card, in layout order. Each locator is asserted to
     * match exactly one node by [composeRule.onNode] when the interaction is built, so a matcher that
     * drifted onto the card's own clickable surface (which merges descendants and carries every label in the
     * body) fails here rather than measuring the wrong box.
     */
    private fun forEveryControl(block: (Control) -> Unit) {
        listOf(
            Control(
                "collapse chevron",
                hasContentDescription(resText(R.string.collapsible_card_collapse)),
                composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            ),
            Control(
                "'${resText(R.string.settings_shared_use_own)}' switch",
                switchMatcher(),
                composeRule.onNode(switchMatcher()),
            ),
            Control(
                "RPC key field",
                hasSetTextAction(),
                composeRule.onNode(hasSetTextAction()),
            ),
            Control(
                "'${resText(R.string.settings_shared_save)}' button",
                hasText(resText(R.string.settings_shared_save), substring = false),
                composeRule.onNode(hasText(resText(R.string.settings_shared_save), substring = false)),
            ),
        ).forEach { control ->
            control.node.assertExists("${control.label} must be present in the expanded card")
            block(control)
        }
    }

    private fun switchMatcher(): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

    private fun lastContentRow(): SemanticsNodeInteraction =
        composeRule.onNode(hasText(resText(R.string.settings_shared_rpc_key_hint), substring = false))

    @Composable
    private fun sharedInstanceBannerCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            // The client state: the branch with the most content and the most controls (body, bullets,
            // toggle, RPC key row), i.e. the shape whose tail a short band is most likely to strand.
            SharedInstanceBannerCard(
                isExpanded = true,
                isUsingSharedInstance = true,
                rpcKey = null,
                sharedInstanceOnline = true,
                onExpandToggle = {},
                onTogglePreferOwnInstance = {},
                onRpcKeyChange = {},
            )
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
     * The band publishes no positive scroll extent: everything the card holds is above the fold at rest.
     * Read from the axis rather than from `assertIsDisplayed` on each label, because a `verticalScroll`
     * column drops the axis entirely when its content fits, and "no axis" is the measurement that says so
     * (finding `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`).
     */
    private fun assertNothingIsHiddenBelowTheFold() {
        val extent = scrollExtent()
        val leftoverDp = if (extent == null) 0f else (extent.maxValue - extent.value) / density()
        assertTrue(
            "the column hosting the card still has ${leftoverDp}dp of content under the viewport " +
                "(axis ${extent?.value ?: 0f} of ${extent?.maxValue ?: 0f}px) in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window, so this variant can no longer " +
                "claim the card's tail control is reachable without scrolling",
            leftoverDp <= MAX_TAIL_BELOW_LAST_ROW_DP.value,
        )
    }

    /**
     * `performScrollToNode` reveals the target row and may stop short of the position the containment checks
     * need (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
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
                "wholly inside $container, so this control cannot be operated whole in this " +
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
     * height left, and a control squeezed that way still sits wholly inside the window with nothing of it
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
         * Measured in the portrait runner at 2x font, and deliberately far below every real control of this
         * card: a row the band squeezed to nothing trends toward zero, which is what the floor exists to
         * catch, while a 48 dp floor would redden correct code on a wrapped row.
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
        private const val MAX_SCROLL_STEPS = 80

        /**
         * With the card's last row in view, only padding may still lie under the viewport: the card body's
         * own 16 dp inset (`SharedInstanceBannerCard.kt:168`), this band's bottom pad (`SCREEN_PADDING_DP`,
         * which the host composes too), and rounding from the axis' pixel units to dp. A stranded row is a
         * whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_LAST_ROW_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /** The scroll axis the band publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
