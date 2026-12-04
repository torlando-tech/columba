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
import androidx.compose.ui.semantics.getOrNull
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
import network.columba.app.data.model.ImageCompressionPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [ImageCompressionCard] (issue 123).
 *
 * The card is a non-lazy body inside `CollapsibleSettingsCard` with no scroll container of its own; on the
 * Settings screen it sits between `MessageDeliveryRetrievalCard` and `BottomNavigationCard` in the page's
 * single scrolling column (`SettingsScreen.kt:603`, behind nine unconditional cards plus two conditional
 * banners, `SettingsScreen.kt:336-601`), and that is the shape rendered here — band modifiers included,
 * plus a stand-in block for the content the page stacks ahead of the card. The stand-in is not decoration:
 * the card's whole body is ~300 dp at 1x font, which fits a portrait band with room to spare, so without a
 * prefix every "reachable" claim below would be made about a control that never had to be scrolled to.
 *
 * So the contract is the band's. The card's entire interactive surface is its five preset chips and the
 * collapse chevron (`ImageCompressionCard.kt:70-86`, `CollapsibleSettingsCard.kt:115`); the layer-A goldens
 * keep all six as text but keep nothing about their geometry, so geometry is pinned here and only here.
 * The card's last content row — its limit line, or the slow-interface warning when that row is present —
 * must additionally be the tail of the scrollable content, so a row that grew beneath it reddens the rig.
 *
 * Whether a scroll is needed is measured, never assumed: [assertActionReachable] reads the column's
 * published `ScrollAxisRange` and takes the branch the layout is in. A card that fits its band must have
 * every control wholly inside it *at rest* (no scroll position involved, the stronger claim); a card that
 * overflows must have each control arrive whole after scrolling. Both branches end in the same four-edge
 * containment plus measured floors, which is what makes taking the branch safe: a control that cannot be
 * operated whole fails either way.
 *
 * Containment is on `getUnclippedBoundsInRoot` against both the [reachableBand] (the harness window
 * narrowed to the scroll column's own box — a chip that slips under the settings app bar is neither
 * readable nor pressable, and the window alone cannot see that) and the window. The shared
 * [assertWithinWindow] accepts any overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict
 * version lives here and both run (finding `assert-within-window-only-requires-overlap.md`). Clipped
 * bounds report a half-cut row as exactly the band visible, which is why they are not used for the
 * containment checks.
 *
 * The width floors and [assertLabelNotSqueezed] are the sideways-squeeze guard of issue 120's lesson, and
 * this card has the shape it applies to: its chips live in a `FlowRow` (`ImageCompressionCard.kt:65-68`),
 * which hands each chip the full row width as its ceiling and therefore cannot crush one. Swap that
 * `FlowRow` for a plain `Row` — the easy "simplification" of an experimental layout — and five labels at 2x
 * font in a 411 dp card have to share one line: containment still sees boxes inside the band, only the
 * chips' measured widths and their labels' see the crush. Both floors were probed, not guessed: set
 * deliberately above the real measurement, read the printed `DpRect`, then set far below it.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short — measured on
 * the sibling settings cards — so [scrollUntilInsideBand] closes the remaining distance in bounded steps in
 * the direction the measurement says is short, with the sign convention calibrated rather than assumed
 * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks
 * measure against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width
 * and height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over
 * a real phone (411 dp) measures away exactly the wrapping pressure this card's chip row is under.
 *
 * The runners are `ImageCompressionCardFontScaleTest` and `ImageCompressionCardLandscapeTest` — one class
 * per file so CI's filename-based shard discovery selects them.
 */
abstract class ImageCompressionCardReachabilityFixture {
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
     * window. [wrapper] lets a runner re-wrap the card (the font-scale variant does); the state parameters
     * select which of the card's rows exist, and therefore which row the tail check has to reach.
     */
    protected fun renderExpandedCard(
        selectedPreset: ImageCompressionPreset = ImageCompressionPreset.LOW,
        detectedPreset: ImageCompressionPreset? = null,
        hasSlowInterface: Boolean = false,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-334`), and that `paddingValues` is the 64 dp `TopAppBar`
                    // (`SettingsScreen.kt:305-314`). Left out, this rig would hand the card a band 64 dp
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
                        // Stand-in for the nine cards and two conditional banners the page places ahead of
                        // this one (`SettingsScreen.kt:336-601`); see [PAGE_ABOVE_CARD_DP].
                        Box(modifier = Modifier.fillMaxWidth().height(PAGE_ABOVE_CARD_DP.dp))
                        // The card is boxed in a size-less, tag-only container so the tail claims can
                        // measure to the card's own bottom edge when the column publishes no scroll
                        // extent (see [assertRestsAtTheEndOfTheContent]); a `Box` with nothing but a
                        // `testTag` wraps its child exactly, so this makes the card's edge addressable
                        // without changing where anything sits.
                        Box(modifier = Modifier.testTag(CARD_UNDER_TEST_TAG)) {
                            wrapper {
                                ImageCompressionCard(
                                    isExpanded = true,
                                    onExpandedChange = {},
                                    selectedPreset = selectedPreset,
                                    detectedPreset = detectedPreset,
                                    hasSlowInterface = hasSlowInterface,
                                    onPresetChange = {},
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
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another size
     * — or a box taller than the window the rule actually shows — in which case a control stranded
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
     * The collapse chevron: the card-chrome control that shuts the body being measured, and the only one
     * of the card's controls that sits outside it.
     *
     * No width floor: the chevron is the `IconButton` of `CollapsibleSettingsCard.kt:115-129`, 40x40 dp of
     * icon by design, so the chip floor below — which exists for labels that grow with the font — would
     * redden correct code here.
     */
    protected fun assertCollapseChevronReachable() {
        val label = resText(R.string.collapsible_card_collapse)
        assertActionReachable(
            hasContentDescription(label),
            composeRule.onNodeWithContentDescription(label),
            "collapse chevron",
        )
    }

    /**
     * All five preset chips, each whole inside the band and wide enough to be a chip. The card renders one
     * per `ImageCompressionPreset.entries` in enum order (`ImageCompressionCard.kt:70`), so an extraction
     * that drops an entry also fails here rather than silently shrinking the row.
     *
     * [detectedPreset] renders the state the row is in whenever `AUTO` detection has run: the `Auto` chip is
     * then labelled `Auto (<detected>)` (`buildPresetLabel`, `ImageCompressionCard.kt:109-114`), the widest
     * label this row can carry and the one `SettingsViewModel` puts on the chip in normal use. It is
     * therefore the label that puts the most pressure on the row's wrapping, and a variant that measured
     * only the plain `Auto` would keep passing while that chip was being squeezed.
     */
    protected fun assertAllPresetChipsReachable(detectedPreset: ImageCompressionPreset? = null) {
        ImageCompressionPreset.entries.forEach { preset ->
            val label =
                if (preset == ImageCompressionPreset.AUTO && detectedPreset != null) {
                    resText(R.string.settings_imgcomp_auto_label, resText(detectedPreset.displayNameRes))
                } else {
                    resText(preset.displayNameRes)
                }
            assertChipReachable(label)
        }
    }

    /**
     * The card's warning row, which is its deepest content while `ORIGINAL` is selected with a slow
     * interface (`ImageCompressionCard.kt:94-96`). It is a plain text row — not an action — so the claim
     * here is the issue's "(a) the last content row can be scrolled to": it arrives whole in the band, and
     * the card ends with it — only the card's own insets lie under it, never a row that grew below it.
     */
    protected fun assertWarningRowIsTheCardTail() {
        val text = resText(R.string.settings_imgcomp_slow_warning)
        assertLastRowIsTheCardTail(hasText(text, substring = false), "'$text' warning row")
    }

    /**
     * The limit line — the card's last row when no warning is showing (`ImageCompressionCard.kt:150-159`).
     * It is the row a `:ui` extraction is most likely to lose (it is the one built by concatenation, in the
     * branch that only exists for a non-AUTO display preset), so it gets the same tail contract as the
     * warning.
     */
    protected fun assertMaxDimensionRowIsTheCardTail() {
        val prefix = resText(R.string.settings_imgcomp_max_dim_prefix, ImageCompressionPreset.LOW.maxDimensionPx.toString())
        assertLastRowIsTheCardTail(hasTextStartingWith(prefix), "'$prefix…' limit line")
    }

    private fun assertChipReachable(label: String) {
        val matcher = hasClickAction() and hasText(label, substring = false)
        assertActionReachable(matcher, composeRule.onNode(matcher), "'$label' chip", MIN_OPERABLE_CHIP_WIDTH_DP)
        assertLabelNotSqueezed(label)
    }

    /**
     * Scroll the deepest row of the card into view and require that nothing but padding separate it from the
     * end of the content, measured from the row's own bottom edge: the row's container insets, the card
     * body's inset, this band's bottom pad, and rounding from the axis' pixel units to dp. A row that grew
     * below it — or a card whose tail cannot be reached — fails here even though every single containment
     * check above passed, because those only ask that the row fit where the viewport happens to rest.
     *
     * This used to read `maxValue - value` alone — the content below the VIEWPORT — and call that the
     * distance below the row. It is not one (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`): the two are equal only when the reveal
     * leaves the row's bottom exactly on the foot of the band, and [scrollUntilInsideBand] stops at the first
     * position that contains the row, so a stop `g` short of the foot hides any row shorter than `g + bound`
     * under it — inside the viewport, invisible to the axis, and wholly contained for every four-edge check.
     * Once the last flick clamps at `value == maxValue` the axis term is `0` however much still lies under
     * the row.
     */
    private fun assertLastRowIsTheCardTail(
        row: SemanticsMatcher,
        label: String,
    ) {
        val column = requireSingleScrollColumn()
        val node = composeRule.onNode(row, useUnmergedTree = true)
        node.assertExists("the expanded card must render its last content row ($label)")
        if (remainingScrollDp(column) > 0.dp) {
            column.performScrollToNode(row)
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }

        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)

        assertRestsAtTheEndOfTheContent(
            column,
            node,
            label,
            MAX_TAIL_BELOW_DEEPEST_ROW,
            MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ROW,
        )
    }

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content — this card's row
     * container, body inset and the band's bottom pad here, and nothing else — which containment at wherever
     * the reveal happened to stop cannot see. It is the sum of two terms: the part of the [reachableBand]
     * still under the row, and the part the published axis reports as under the viewport. Their sum is the
     * distance from the row to the end of the content, so it is the same number wherever the scroll stopped,
     * with the reveal's overshoot simply moving the length from one term to the other (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`).
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term means the
     * flick loop never reached the end of the range, so the row was measured mid-content; an in-band term over
     * the bound while the axis reads `value == maxValue` — where a reveal of a card's tail lands, the tail
     * being within one 48 dp flick of the content end — means content really does lie between the row's
     * bottom edge and the end of the content.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c)): a row taller than the band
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
     * claim is the card-internal one that gives this check its name: the row must be the card's last row,
     * measured to [CARD_UNDER_TEST_TAG].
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
                    "${(inBandBelow + hiddenBelow).value}dp separates the row's bottom edge from the end of " +
                    "the scrollable content where at most $maxBelowContentEndDp of card and screen padding " +
                    "may in this ${windowWidthDp}x$windowHeightDp window",
                inBandBelow + hiddenBelow <= maxBelowContentEndDp,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_UNDER_TEST_TAG).getUnclippedBoundsInRoot().bottom
            val insideCardBelow = cardBottom - controlBottom
            assertTrue(
                "$label ends at $controlBottom and its card at $cardBottom while the column reports no " +
                    "scroll extent at all (${axisText(column)}), so the whole page is visible and only the " +
                    "card's own body can lie under its last row: $insideCardBelow of card lies there, where " +
                    "at most $maxInsideCardBelowDp of inset may in this ${windowWidthDp}x$windowHeightDp " +
                    "window",
                insideCardBelow <= maxInsideCardBelowDp,
            )
        }
    }

    /**
     * Reach [node] and measure it: wholly inside the reachable band, wholly inside the window, tall enough
     * to press and — for the chips — wide enough to be a chip. The shared [assertWithinWindow] runs too: it
     * is what the plan prescribes, and it catches overflow on the clipped bounds the containment checks skip.
     *
     * Whether a scroll is involved is measured here: no remaining scroll means the page already fits this
     * band, so the control must be inside it at rest — a stricter claim than "reachable from some scroll
     * position". A control that only a scroll can deliver is scrolled to, and both branches end in the same
     * four-edge containment plus floors.
     */
    private fun assertActionReachable(
        matcher: SemanticsMatcher,
        node: SemanticsNodeInteraction,
        label: String,
        widthFloor: Dp? = null,
    ) {
        val column = requireSingleScrollColumn()
        if (remainingScrollDp(column) > 0.dp) {
            column.performScrollToNode(matcher)
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }

        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
        if (widthFloor != null) {
            assertOperableWidth(node, label, widthFloor)
        }
    }

    /**
     * The label of a chip, read out of the unmerged tree, must still be a paragraph-shaped strip of text:
     * its own width floored at [MIN_READABLE_LABEL_WIDTH_DP]. This is the only check in the rig that can
     * see a label wrapped down into a stack of one-word lines — a chip squeezed that way grows taller,
     * stays wholly inside the band, and keeps reporting a plausible box.
     */
    private fun assertLabelNotSqueezed(label: String) {
        val text = composeRule.onNode(hasText(label, substring = false), useUnmergedTree = true)
        val bounds = text.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' renders ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $MIN_READABLE_LABEL_WIDTH_DP the label has been " +
                "squeezed sideways into a stack of lines rather than a readable chip",
            width >= MIN_READABLE_LABEL_WIDTH_DP,
        )
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a
     * control there still straddled the foot of the band after it (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action until the control lies
     * wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving,
     * so a control that no scroll position can bring inside still fails, on the containment assertions that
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
     * publishes no `VerticalScrollAxisRange`, which measures as none remaining — which is exactly why no tail
     * claim here may read this as the distance below a row; see [assertRestsAtTheEndOfTheContent].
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
     * the delta as the gesture instead (whose positive direction moves content back). Calibrated on the
     * first flick that moves the axis rather than assumed: a layer-C failure must mean "this layout strands
     * a control", never "compose-ui-test changed a sign convention".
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
                "wholly inside $container, so this element cannot be operated or read whole in this " +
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
     * The element's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against the
     * height left, and a chip squeezed that way still sits wholly inside the window with nothing of it left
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

    /** The element's own width, measured: [floor] or more. See [MIN_OPERABLE_CHIP_WIDTH_DP]. */
    private fun assertOperableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor it is no longer a tappable chip, even " +
                "though a squeezed box still lies wholly inside the band",
            width >= floor,
        )
    }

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

    /**
     * Matches a node whose text starts with [prefix]. Used for the limit line, which the card builds by
     * concatenating a resource with its own byte formatter: matching the prefix keeps the expected string a
     * resource value instead of a second implementation of `formatBytes`, so a formatter change shows up as
     * a missing row rather than a stale match.
     */
    private fun hasTextStartingWith(prefix: String): SemanticsMatcher =
        SemanticsMatcher("text starts with '$prefix'") { node ->
            node.config.getOrNull(SemanticsProperties.Text)?.any { it.startsWith(prefix) } == true
        }

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /**
         * Height of the stand-in block above the card, in dp: a lower bound on what `SettingsScreen`
         * stacks between the scroll column's top padding and this card — the conditional shared-instance
         * banner, the conditional service-restart banner, and `NetworkCard`, `IdentityCard`, `PrivacyCard`,
         * `NotificationSettingsCard`, `VoiceCallPermissionsCard`, `AutoAnnounceCard`, `LocationSharingCard`,
         * `MapSourcesCard`, `MessageDeliveryRetrievalCard` (`SettingsScreen.kt:336-601`). A collapsed
         * `CollapsibleSettingsCard` is ~80 dp (32 dp of body inset over a 48 dp header row,
         * `CollapsibleSettingsCard.kt:71-129`) and the page spaces cards by 16 dp, so nine of them exceed
         * this even when every one is collapsed. It exists so the card is not handed the whole band.
         */
        private const val PAGE_ABOVE_CARD_DP = 800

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

        /** Well under every control's natural 32-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest chip that still counts as one of this card's preset chips.
         *
         * Probed, not guessed: with the floor set above every real value the assertion message printed the
         * offender's box, and the narrowest chip in both runners is `LOW` — **82.0 dp** wide in the 411 dp
         * portrait runner at 2x font (`DpRect(left=32.0, top=797.5, right=114.0, bottom=835.0)`, 37.5 dp
         * tall) and **59.0 dp** in the 640 dp landscape runner at 1x (`DpRect(left=32.0, top=240.0,
         * right=91.0, bottom=272.0)`, 32 dp tall). The floor sits at ~40% of the narrowest measurement: far
         * enough below it that no correct rendering of any of the five labels approaches it, far enough
         * above zero that a chip crushed sideways by a non-wrapping layout reddens here.
         */
        private val MIN_OPERABLE_CHIP_WIDTH_DP = 24.dp

        /**
         * Narrowest label strip a preset chip may render at, read out of the unmerged tree because the
         * merged chip node reports the chip's box and never its label's.
         *
         * Measured for the same `LOW` chip: **50.0 dp** at 2x font in the 411 dp portrait runner
         * (`DpRect(left=48.0, top=797.5, right=98.0, bottom=835.0)`) and only **27.0 dp** at 1x in the
         * 640 dp landscape runner (`DpRect(left=48.0, top=246.0, right=75.0, bottom=266.0)`) — short labels
         * are short at small font, which is why this floor is lower than the chip floor rather than a
         * proportion of it. 24 dp was tried and rejected: 3 dp under the 1x landscape measurement, so it
         * would have reddened correct code on any machine whose font metrics differ slightly. 16 dp still
         * reddens a label stacked into one-word lines (issue 120 measured 34.5 dp for such a chip, and the
         * strip inside it about half that).
         */
        private val MIN_READABLE_LABEL_WIDTH_DP = 16.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this card. */
        private const val MAX_SCROLL_STEPS = 60

        /**
         * How far the card's last content row may sit from the end of the scrollable content, measured from
         * the row's own bottom edge: the `Surface`'s own 12 dp inset around that row
         * (`ImageCompressionCard.kt:141` / `ImageCompressionCard.kt:177`), the card body's 16 dp inset
         * (`CollapsibleSettingsCard.kt:75`), this band's bottom pad (`SCREEN_PADDING_DP`, which the host
         * composes too), and rounding from the axis' pixel units to dp. A row that appeared below the deepest
         * one is a whole row tall, so a bound this tight still reddens one — and unlike the viewport-only
         * number it reddens one however far the reveal stopped short of the content end.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ROW = 12.dp + 16.dp + SCREEN_PADDING_DP + 8.dp

        /**
         * The same claim in the state where the column reports no extent, measured to the card's own bottom
         * edge instead of the content end: the row's `Surface` inset and the card body's inset, plus rounding.
         * The band's own bottom pad is deliberately not budgeted here, because this measurement stops at the
         * card's edge.
         */
        private val MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ROW = 12.dp + 16.dp + 8.dp

        /** This rig's card container, so the zero-extent branch can measure to the card's own bottom edge. */
        private const val CARD_UNDER_TEST_TAG = "image-compression-card-under-test"

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
