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
 * The card's whole touch surface is three controls: the collapse chevron (`CollapsibleSettingsCard.kt:115`),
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
     *
     * [pageAboveCardDp] is the stand-in's height: at the default the card sits below the fold and the column
     * publishes a real scroll range. At `0.dp` the card is the page, the band contains it, and the column
     * publishes an axis with **zero** extent — the state [assertRestsAtTheEndOfTheContent] measures against
     * the card's own bottom edge.
     *
     * [belowCard] composes inside the card's tagged container, after the card itself: content the card grew
     * under its deepest control. Empty by default, so the ordinary runners measure the card's own edge.
     */
    protected fun renderExpandedCard(
        pageAboveCardDp: Dp = PAGE_ABOVE_CARD_DP.dp,
        belowCard: @Composable () -> Unit = {},
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:303-312`). Left out, this rig would hand the card a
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
                        Box(modifier = Modifier.fillMaxWidth().height(pageAboveCardDp))
                        // The card is boxed in a size-less, tag-only container so the tail claim can
                        // measure to the card's own bottom edge when the column publishes no scroll
                        // extent (see [assertRestsAtTheEndOfTheContent]); a `Box` with nothing but a
                        // `testTag` wraps its child exactly, so this makes the card's edge addressable
                        // without changing where anything sits.
                        Box(modifier = Modifier.testTag(CARD_UNDER_TEST_TAG)) {
                            // A `Column`, not the card alone, so [belowCard] lands inside the tagged
                            // container: with nothing composed there the column's bounds are the card's
                            // bounds, so the card-edge measurement of the ordinary runners is unaffected.
                            Column {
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
                                belowCard()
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
     * No width floor: it is the `IconButton` of `CollapsibleSettingsCard.kt:115-124`, which measures 40 dp
     * wide by design (measured `DpRect(left=335.0, right=375.0)` at 2x font in the 411 dp portrait runner),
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
     * The card's deepest control is the tail of the scrollable content: measured from its own bottom edge,
     * only the card's bottom inset and this band's bottom pad may separate it from the end of the content. A
     * row that grew below it — or a scroll that could not be finished — fails here even though every single
     * containment check above passed, because those only ask that the control fit where the viewport happens
     * to rest.
     *
     * This used to read `maxValue - value` alone — the content below the VIEWPORT — and call that the
     * distance below the control. It is not one (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`, and the "same measurement as nothing left
     * under the viewport" argument this KDoc used to repeat is the refuted form of it): the two are equal
     * only when the reveal leaves the control's bottom exactly on the foot of the band, and
     * [scrollUntilInsideBand] stops at the first position that contains the control, so a stop `g` short of
     * the foot hides any row shorter than `g + bound` under the last row — inside the viewport, invisible to
     * the axis, and wholly contained for every four-edge check. Once the last flick clamps at
     * `value == maxValue` the axis term is `0` however much content still lies under the control.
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

        assertRestsAtTheEndOfTheContent(
            column,
            row,
            "'$label' row",
            MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
            MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ACTION_DP,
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
     * How far [node]'s own bottom edge sits from the end of the scrollable content — the card's bottom inset
     * and this band's bottom pad here, and nothing else — which containment at wherever the reveal happened
     * to stop cannot see. It is the sum of two terms: the part of the [reachableBand] still under the
     * control, and the part the published axis reports as under the viewport. Their sum is the distance from
     * the control to the end of the content, so it is the same number wherever the scroll stopped, with the
     * reveal's overshoot simply moving the length from one term to the other (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`).
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term means the
     * reveal never reached the end of the range, so the control was measured mid-content; an in-band term over
     * the bound while the axis reads `value == maxValue` — where a reveal of a card's tail lands, the tail
     * being within one 48 dp flick of the content end — means content really does lie between the control's
     * bottom edge and the end of the content.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c)): a control taller than the band
     * overhangs the foot on its own account, and collapsing that overhang would push the whole complaint onto
     * the axis term and redden correct code instead of degrading the measurement the way the layout does.
     *
     * The branch is on the axis' **extent**, never on the axis's mere presence: a `verticalScroll` column
     * whose content fits its band publishes either no `VerticalScrollAxisRange` or one with `maxValue = 0`
     * depending on the Compose version (findings
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md` and
     * `tail-check-must-measure-from-control-edge-not-viewport.md` §second audit), and in that state the end of
     * the content is the card's own bottom edge, not the foot of the band: measured to the foot the term
     * counts the empty band under the card and reddens correct code — 367.5 dp on the unmutated card in the
     * 411x891 dp runner of the second audit. With no extent the whole page is visible, so what is left to
     * claim is the card-internal one: the deepest control must be the card's last row, measured to
     * [CARD_UNDER_TEST_TAG].
     *
     * The axis is published in pixels (`verticalScroll` publishes px offsets), so it is converted through the
     * display density before being compared with a dp bound. The host column is a plain `verticalScroll` and
     * not a lazy list, so every child has been measured and `maxValue` is exact rather than extrapolated
     * (contrast finding `mutation-proofs-invisible-to-bounds-and-axis.md` §2).
     */
    private fun assertRestsAtTheEndOfTheContent(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
        label: String,
        maxBelowContentEndDp: Dp,
        maxInsideCardBelowDp: Dp,
    ) {
        val controlBottom = node.getUnclippedBoundsInRoot().bottom
        val axis = SCROLL_AXIS.find(column.snapshotTree())
        val value = axis?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val maxValue = axis?.groupValues?.get(2)?.toFloatOrNull() ?: 0f
        if (maxValue > 0f) {
            val bandBottom = reachableBand().bottom
            val inBandBelow = bandBottom - controlBottom
            val hiddenBelow = ((maxValue - value) / density()).dp
            assertTrue(
                "$label ends at $controlBottom inside a band that stops at $bandBottom: " +
                    "${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of still-unscrolled " +
                    "content lie below it (axis $value of $maxValue px), so " +
                    "${(inBandBelow + hiddenBelow).value}dp separates the control's bottom edge from the end " +
                    "of the scrollable content where at most $maxBelowContentEndDp of card inset and screen " +
                    "padding may in this ${windowWidthDp}x$windowHeightDp window",
                inBandBelow + hiddenBelow <= maxBelowContentEndDp,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_UNDER_TEST_TAG).getUnclippedBoundsInRoot().bottom
            val insideCardBelow = cardBottom - controlBottom
            assertTrue(
                "$label ends at $controlBottom and its card at $cardBottom while the column reports no " +
                    "scroll extent at all (${axisText(column)}), so the whole page is visible and only the " +
                    "card's own body can lie under its deepest control: $insideCardBelow of card lies there, " +
                    "where at most $maxInsideCardBelowDp of bottom inset may in this " +
                    "${windowWidthDp}x$windowHeightDp window",
                insideCardBelow <= maxInsideCardBelowDp,
            )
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

    /**
     * A plain row of [ROW_UNDER_CARD_DP] for [renderExpandedCard]'s `belowCard` slot: the stand-in for a row
     * this card grew under its deepest control. Deliberately unlabelled — it is content, not a control, and
     * the tail claim is about what sits below the controls, not about whether they can be reached.
     */
    @Composable
    protected fun RowUnderCard() {
        Box(modifier = Modifier.fillMaxWidth().height(ROW_UNDER_CARD_DP))
    }

    companion object {
        /**
         * Height of the stand-in block above the card, in dp: a lower bound on what `SettingsScreen`
         * stacks between the scroll column's top padding and this card — eight cards, the first of them
         * the conditional shared-instance banner (`SettingsScreen.kt:344-529`). It exists so the card is
         * not handed the whole band to itself.
         */
        private const val PAGE_ABOVE_CARD_DP = 240

        /** Height of the stand-in row the zero-extent tail test grows under the card's last control. */
        protected val ROW_UNDER_CARD_DP: Dp = 32.dp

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
         * How far the card's deepest control may sit from the end of the scrollable content, measured from the
         * control's own bottom edge: the card content's own 16 dp inset (`CollapsibleSettingsCard.kt:75`),
         * this band's bottom pad (`SCREEN_PADDING_DP`, which the host composes too), and rounding from the
         * axis' pixel units to dp. A row that grew below the control is a whole row tall, so a bound this
         * tight still reddens one — and unlike the viewport-only number it reddens one however far the reveal
         * stopped short of the content end.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /**
         * The same claim in the state where the column reports no extent, measured to the card's own bottom
         * edge instead of the content end: the card content's 16 dp bottom inset plus rounding. The band's own
         * bottom pad is deliberately not budgeted here, because this measurement stops at the card's edge.
         */
        private val MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ACTION_DP = 16.dp + 8.dp

        /** This rig's card container, so the zero-extent branch can measure to the card's own bottom edge. */
        private const val CARD_UNDER_TEST_TAG = "map-sources-card-under-test"

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
