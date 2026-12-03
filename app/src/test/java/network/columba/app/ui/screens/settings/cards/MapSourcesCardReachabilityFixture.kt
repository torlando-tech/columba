package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
 * Shared wiring for the layer-C variants of [MapSourcesCard] (issue 125).
 *
 * The card is one non-lazy `Column` inside `CollapsibleSettingsCard`, with no scroll container of its own;
 * in the app it sits behind eight other cards on the Settings screen (`SettingsScreen.kt:344-529` — the
 * conditional shared-instance banner, then `NetworkCard`, `IdentityCard`, `PrivacyCard`,
 * `NotificationSettingsCard`, `VoiceCallPermissionsCard`, `AutoAnnounceCard`, `LocationSharingCard`, with
 * `MapSourcesCard` itself at `SettingsScreen.kt:530`), and that is the shape rendered here: band modifiers
 * included, plus a stand-in block for what the page stacks ahead of the card. The stand-in is not
 * decoration — with the card alone in a portrait frame a 2x-font body would fit the band untouched, and
 * "nothing here needs scrolling" is a far weaker claim about a page this long than the one the app gives
 * its users. Its height is a lower bound on the real page content, not a measured value.
 *
 * The card's whole touch surface is three controls: the collapse chevron (`CollapsibleSettingsCard.kt:116`),
 * the HTTP source row and the marker-declutter row, both clickable rows of `MapSourceToggle`
 * (`MapSourcesCard.kt:173-179`) whose `Switch` sits inside them. The RMSP toggle is not among them —
 * `RMSP_FEATURE_ENABLED` is `false` (`MapSourcesCard.kt:30`), so a layer-C rig that measured it would be
 * measuring a composable the app never renders.
 *
 * Whether reaching a control needs a scroll is measured, never assumed: [assertActionReachable] compares the
 * control with the band first, and only scrolls when it is outside. A card whose control already lies whole
 * inside the band must stay there — the stronger claim, no scroll position involved — and one that needs a
 * scroll must arrive whole. Both branches end in the same four-edge containment plus measured floors, so a
 * control that cannot be operated whole fails either way. The branch is safe here because the column is a
 * plain `verticalScroll` over a non-lazy `Column`: every child is laid out, so a node outside the band is
 * genuinely off-screen rather than uncomposed-yet, which is what makes "no axis published" read as "nothing
 * left under the viewport" rather than as "the list has not measured that far" (contrast finding
 * `mutation-proofs-invisible-to-bounds-and-axis.md` §2).
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the harness
 * window narrowed to the scroll column's own box — a row that slips under the settings app bar is neither
 * readable nor pressable, and the window alone cannot see that) and the window, plus measured height, width
 * and label floors. Clipped bounds report a half-cut row as exactly the band that happens to be visible, so
 * an action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared `assertWithinWindow` accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floors refuse; and a row that keeps its width while its label is crushed into
 * a stack of single words is invisible to the row's box alone, which is what [assertLabelNotSqueezed]
 * exists for (issue 120's lesson, `bottom-navigation-card-chip-row-squeezes-at-large-font.md`). No floor is
 * guessed: a measurement pass over this rig printed every control's `DpRect` in both runners, each constant
 * quotes what it measured there, and each floor sits far below that number — high enough that a control
 * collapsed to a sliver, or a label crushed into a stack of words, still reddens it.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short — measured on
 * the sibling settings cards — so [scrollUntilInsideBand] closes the remaining distance in bounded steps,
 * in the direction the measurement says is short, with the sign convention calibrated rather than assumed
 * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) measures away exactly the wrapping pressure that makes a 2x-font row too tall for the
 * band.
 *
 * The runners are `MapSourcesCardFontScaleTest` and `MapSourcesCardLandscapeTest` — one class per file so
 * CI's filename-based shard discovery selects them.
 */
abstract class MapSourcesCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card below the page block it follows on the Settings screen, then certify the
     * window. The parameters are the ones that leave the card's own tail as the declutter row — no warning
     * row and no offline note under it — so the tail claim below is about a control, not about a label.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:302-315`). Left out, this rig would hand the card a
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
                        // Stand-in for the eight cards `SettingsScreen` places ahead of this one
                        // (`SettingsScreen.kt:344-529`), at about two collapsed cards' worth — a lower
                        // bound on what really sits there.
                        Box(modifier = Modifier.fillMaxWidth().height(PAGE_ABOVE_CARD_DP.dp))
                        wrapper {
                            MapSourcesCard(
                                isExpanded = true,
                                onExpandedChange = {},
                                httpEnabled = true,
                                onHttpEnabledChange = {},
                                rmspEnabled = false,
                                onRmspEnabledChange = {},
                                markerDeclutterEnabled = true,
                                onMarkerDeclutterEnabledChange = {},
                                rmspServerCount = 0,
                                hasOfflineMaps = false,
                            )
                        }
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
     * The collapse chevron: the card-chrome control that opens and shuts the body being measured.
     *
     * No width floor: it is the `IconButton` of `CollapsibleSettingsCard.kt:116-124`, which measures 40 dp
     * wide by design (measured `DpRect(left=339.0, right=379.0)` at 2x font in the 411 dp portrait runner),
     * so the row-width floor below — which exists for this card's full-width toggle rows — would redden
     * correct code here.
     */
    protected fun assertCollapseChevronReachable() {
        val label = resText(R.string.collapsible_card_collapse)
        assertActionReachable(
            hasContentDescription(label),
            composeRule.onNodeWithContentDescription(label),
            "collapse chevron",
        )
    }

    /** The HTTP source row: the touch surface behind `onHttpEnabledChange`, label and switch together. */
    protected fun assertHttpSourceRowReachable() {
        assertToggleRowReachable(resText(R.string.settings_map_http_title))
    }

    /** The marker-declutter row: the touch surface behind `onMarkerDeclutterEnabledChange`. */
    protected fun assertDeclutterRowReachable() {
        assertToggleRowReachable(resText(R.string.settings_map_declutter_title))
    }

    /**
     * The card's deepest control is the tail of the scrollable content: with the declutter row brought into
     * view, only card and screen padding may still lie under the viewport. A row that grew below it — or a
     * scroll that could not be finished — fails here even though every single containment check above
     * passed, because those only ask that the control fit once it is where the viewport is.
     *
     * The published `ScrollAxisRange` is in pixels (the `verticalScroll` modifier publishes px offsets), so
     * the axis is converted through the display density before it is compared with a dp bound. A column
     * whose content fits its band publishes no axis at all, which is the same measurement as "nothing left
     * under the viewport" — trustworthy here only because the column is non-lazy, as the class note argues.
     */
    protected fun assertDeepestActionRestsAtTheScrollEnd() {
        val label = resText(R.string.settings_map_declutter_title)
        val column = requireSingleScrollColumn()
        val row = composeRule.onNode(hasClickAction() and hasText(label, substring = false))
        reveal(column, row, hasText(label, substring = false))

        assertWithinWindow(row)
        assertContainedInBand(row, label)
        assertContainedInWindow(row, label)
        assertOperableHeight(row, label)
        assertOperableWidth(row, label, MIN_OPERABLE_ROW_WIDTH_DP)

        val leftoverDp = remainingScrollDp(column)
        assertTrue(
            "after bringing '$label' into view the column still reports $leftoverDp of content under " +
                "the viewport (${axisText(column)}): at most ${MAX_TAIL_BELOW_DEEPEST_ACTION_DP} of card " +
                "and screen padding may remain below its deepest action in this " +
                "${windowWidthDp}x$windowHeightDp window",
            leftoverDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
        )
    }

    private fun assertToggleRowReachable(label: String) {
        val matcher = hasClickAction() and hasText(label, substring = false)
        assertActionReachable(matcher, composeRule.onNode(matcher), "'$label' row", MIN_OPERABLE_ROW_WIDTH_DP)
        assertLabelNotSqueezed(label)
    }

    /**
     * Reach [node] and measure it: wholly inside the reachable band, wholly inside the window, tall enough
     * to press and wide enough to be a target. The shared [assertWithinWindow] runs too — it is what the
     * plan prescribes, and it catches overflow on the clipped bounds the containment checks skip.
     *
     * Whether a scroll is involved is measured, not assumed: a control already whole inside the band is not
     * scrolled at all, which makes the at-rest claim whenever the layout allows it.
     */
    private fun assertActionReachable(
        matcher: SemanticsMatcher,
        node: SemanticsNodeInteraction,
        label: String,
        widthFloor: Dp? = null,
    ) {
        val column = requireSingleScrollColumn()
        reveal(column, node, matcher)

        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
        if (widthFloor != null) {
            assertOperableWidth(node, label, widthFloor)
        }
    }

    /** Scroll only when the measurement says the control is outside the band; see [assertActionReachable]. */
    private fun reveal(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
        matcher: SemanticsMatcher,
    ) {
        if (containedBy(reachableBand(), node.getUnclippedBoundsInRoot())) return
        column.performScrollToNode(matcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, node)
    }

    /**
     * The label of a toggle row, read out of the unmerged tree, must still be a paragraph-shaped strip of
     * text: its own width floored at [MIN_READABLE_LABEL_WIDTH_DP]. This is the only check in the rig that
     * can see a sideways squeeze, because the clickable row keeps its full width while the `Column` that
     * holds the label (`MapSourcesCard.kt:183-185`, `Modifier.weight(1f)`) loses it, growing taller instead
     * and staying wholly inside the band on the way.
     */
    private fun assertLabelNotSqueezed(label: String) {
        val text = composeRule.onNode(hasText(label, substring = false), useUnmergedTree = true)
        val bounds = text.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' renders ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $MIN_READABLE_LABEL_WIDTH_DP the label has been " +
                "squeezed sideways into a stack of lines rather than a readable row title",
            width >= MIN_READABLE_LABEL_WIDTH_DP,
        )
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a
     * switch there still straddled the foot of the band after it (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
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
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does
        // not publish throws — which would turn "this column cannot scroll" into a confusing crash.
        return if (config.contains(AXIS_KEY)) config[AXIS_KEY].value() else null
    }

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
     * The action's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against the
     * height left, and a row squeezed that way still sits wholly inside the window with nothing of it left
     * to press.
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

    /** The action's own width, measured: [floor] or more. See [MIN_OPERABLE_ROW_WIDTH_DP]. */
    private fun assertOperableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor it is no longer a full-width toggle row, " +
                "even though a squeezed box still lies wholly inside the band",
            width >= floor,
        )
    }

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
         * Height of the stand-in block above the card, in dp: a lower bound on what `SettingsScreen`
         * stacks between the scroll column's top padding and this card — eight cards, the first of them
         * the conditional shared-instance banner (`SettingsScreen.kt:344-529`). It exists so the card is
         * not handed the whole band to itself.
         */
        private const val PAGE_ABOVE_CARD_DP = 240

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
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

        /** Well under every row's natural height, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest toggle row that still counts as this card's row. Both rows are
         * `Modifier.fillMaxWidth()` inside the card body (`MapSourcesCard.kt:176`), so their width is the
         * card content's, not their labels'. Measured: **347.0 dp** (`DpRect(left=32.0, right=379.0)`, both
         * rows) in the 411 dp portrait runner at 2x font, and **576.0 dp**
         * (`DpRect(left=32.0, right=608.0)`) in the 640 dp landscape runner at 1x. The floor sits between
         * those measurements and what the layout would produce if an extraction ever put the label column
         * and the switch side by side with a second row — so that change reddens here instead of passing
         * containment, while a narrower device than either tested window stays green.
         */
        private val MIN_OPERABLE_ROW_WIDTH_DP = 200.dp

        /**
         * Narrowest row title the two toggles may render at, read out of the unmerged tree because the
         * merged clickable row reports its own full width and never its label's. Measured:
         * **262.5 dp** (`DpRect(left=32.0, right=294.5)`, the HTTP title) and **199.0 dp**
         * (`DpRect(left=32.0, right=231.0)`, the declutter title) in the 411 dp portrait runner at 2x font,
         * and **142.0 dp** / **108.5 dp** for the same two titles in the 640 dp landscape runner at 1x. The
         * floor sits well under a third of the narrowest measurement, high enough that a title squeezed
         * sideways into a stack of words reddens it.
         */
        private val MIN_READABLE_LABEL_WIDTH_DP = 48.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this card. */
        private const val MAX_SCROLL_STEPS = 60

        /**
         * With the card's deepest action scrolled into view, only padding may still lie under the
         * viewport: the card content's own 16 dp inset (`CollapsibleSettingsCard.kt:75`), this band's
         * bottom pad (`SCREEN_PADDING_DP`, which the host composes too), and rounding from the axis' pixel
         * units to dp. A stranded control is a whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
