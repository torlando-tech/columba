package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.TcpClientWizardViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [TcpClientWizardScreen] (issue 139).
 *
 * The shell is a `Scaffold` (`TcpClientWizardScreen.kt:85-141`): a `TopAppBar` (title + back arrow), a
 * pinned `WizardBottomBar` (step dots + the one primary action), and between them the current step in
 * an `AnimatedContent` box that receives the scaffold's `paddingValues`. The step bodies are
 * characterized by issues 137/138; what is the *shell's* own contract, and therefore this rig's, is
 * the geometry it is responsible for:
 *
 *  - [assertWizardChromeReachableAndUnsquizzed] — the four things a user reads or presses that the
 *    shell itself places (back arrow, app-bar title, primary action, and the first body paragraph,
 *    which is the only one of these whose width can be squeezed sideways) each lie wholly inside the
 *    window and pass [assertWithinWindow], and the pressables measure tall enough to press.
 *  - [assertPrimaryActionPinnedToTheWindowFoot] — the control-edge tail bound for the pinned chrome:
 *    measured from the primary action's **own bottom edge**, only the bar's content padding may
 *    separate it from the foot of the window. A bottom bar lifted off the foot still overlaps the
 *    window, so `assertWithinWindow` and containment both stay green on it; this is the check that
 *    does not.
 *  - [assertStepRegionAndItsLastRowReachable] — the region the shell hands the step is bounded by the
 *    shell's own chrome, measured between real nodes: it starts below the app-bar title and ends above
 *    the primary action (`AnimatedContent` gets `padding(paddingValues)`; drop that one modifier and
 *    the step's rows slide under the bar and the top bar, with every node still inside the window).
 *    Inside that region the step overflows at rest — measured, not assumed — and the last community
 *    server row is then brought into it: wholly, where the region can show a row whole, and at least by
 *    its middle where it cannot — in the short-landscape variant the step's non-scrolling header plus
 *    the pinned chrome leave the list a viewport shorter than one card, so no scroll position shows a
 *    row whole (finding `tcp-wizard-server-list-region-shorter-than-a-row-in-landscape.md`). Either way
 *    the tail distance from that row's own bottom edge to the end of the scrollable content is bounded
 *    by what the step itself declares beneath it.
 *  - [assertFontScaleEnlargesTheWizardChrome] — non-vacuity of the font-scale runner: the boxes above
 *    really are the enlarged ones (plan §2.1 item 1).
 *
 * Geometric checks are four-edge containment on `getUnclippedBoundsInRoot` (clipped bounds report a
 * half-cut control as exactly the visible sliver, and the shared [assertWithinWindow] accepts any
 * overlap — so the strict version lives here, and both run).
 *
 * **Window:** each runner's device qualifier plus a `requiredSize` frame carrying the reserved harness
 * tag, so the box containment measures against is *the* window the rule shows;
 * [assertFrameIsWindow] proves it measures what the runner states and coincides with the composition
 * root. `withWindowHeightDp` is deliberately not used here: it pins the width at 640 dp, and the
 * portrait runner's whole stress is the 411 dp of a real phone at 2x font, where the bar's
 * `SpaceBetween` row and the step's paragraphs are under sideways pressure.
 *
 * The measured state is `SERVER_SELECTION` in both runners: the review step's last row is its own
 * 100 dp block, taller than the short-landscape band this screen can leave (`ReviewConfigureStep`
 * 137, finding `tcp-wizard-review-step-taller-than-short-landscape-band.md`), so containment of that
 * row is that step's documented middle-of-band claim and not a shell contract. `isSaving` is left
 * false: an indeterminate spinner under an auto-advancing clock never returns from idle.
 *
 * The runners are `TcpClientWizardScreenFontScaleTest` and `TcpClientWizardScreenLandscapeTest` — one
 * class per file so CI's filename-based shard discovery selects them.
 */
abstract class TcpClientWizardScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Whether this variant's window is expected to leave the step's scrolling column tall enough to show
     * one content row whole. Declared by the runner and never inferred from the measurement, so a variant
     * that promises a whole row cannot quietly fall back to the degraded claim when something squeezes its
     * column — that squeeze has to redden it instead. Only the short-landscape window declares false: its
     * column is measured at 156.0..176.0 dp against a taller community-server card (finding
     * `tcp-wizard-server-list-region-shorter-than-a-row-in-landscape.md`).
     */
    protected abstract val regionShowsLastRowWhole: Boolean

    /**
     * Render the wizard shell on step 1 with a scrollable community-server list, then certify the
     * window. [wrapper] lets a runner re-wrap it (the font-scale variant does).
     */
    protected fun renderWizard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        val viewModel = wizardViewModel()
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp).testTag(HARNESS_WINDOW_TAG)) {
                    wrapper { wizard(viewModel) }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The shell's chrome, measured: back arrow, app-bar title and primary action wholly inside the
     * window, tall or wide enough to be operated, and [assertWithinWindow] on each.
     */
    protected fun assertWizardChromeReachableAndUnsquizzed() {
        forEveryControl { control ->
            control.node.assertExists("${control.label} must be present on step 1")
            assertWithinWindow(control.node)
            assertContainedInWindow(control.node, control.label)
            control.heightFloor?.let { floor -> assertOperableHeight(control.node, control.label, floor) }
            control.widthFloor?.let { floor -> assertReadableWidth(control.node, control.label, floor) }
        }
    }

    /**
     * The control-edge tail bound for the pinned bar: from the primary action's own bottom edge, only
     * [MAX_GAP_BELOW_PRIMARY_ACTION] may lie between it and the foot of the window. Both terms are
     * printed: the action's own bottom edge, and the window foot it is measured against.
     */
    protected fun assertPrimaryActionPinnedToTheWindowFoot() {
        val action = composeRule.onNode(actionMatcher())
        val bounds = action.getUnclippedBoundsInRoot()
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val gapBelowAction = window.bottom - bounds.bottom
        assertTrue(
            "the primary action bottoms out at ${bounds.bottom} in a window whose foot is ${window.bottom}: " +
                "${gapBelowAction.value}dp of window sits below it, more than the ${MAX_GAP_BELOW_PRIMARY_ACTION.value}dp " +
                "the bar's own ${BAR_CONTENT_PADDING_DP.value}dp content padding plus rounding accounts for. " +
                "A bar lifted off the foot still overlaps the window, so no containment check can see this.",
            gapBelowAction <= MAX_GAP_BELOW_PRIMARY_ACTION,
        )
    }

    /**
     * The region the shell reserves for the step, then the step's last row inside it.
     *
     * Claim 1 (the shell's): the step's scrolling column is wholly inside the window, starts below the
     * app-bar title and ends above the primary action, and is big enough to show a row at all.
     * Claim 2 (non-vacuity): the step does not fit that region at rest, so reaching its last row is a
     * scroll claim and not a first-paint one.
     * Claim 3: after the reveal, that row lies wholly inside the region, and measured from the row's
     * bottom edge only the step's own trailing clearance separates it from the end of the content —
     * both terms printed, because a large first term means the reveal stopped short (a rig problem) and
     * a large second means content grew under the tail (a product problem).
     * Claim 4: the pinned chrome still contains after the scroll — the bar is a `Scaffold` slot, not
     * part of the scrolled content.
     */
    protected fun assertStepRegionAndItsLastRowReachable() {
        val scroller = requireSingleScroller()
        val scrollerBox = scroller.getUnclippedBoundsInRoot()
        val titleBox = appBarTitle().getUnclippedBoundsInRoot()
        val actionBox = composeRule.onNode(actionMatcher()).getUnclippedBoundsInRoot()

        assertContainedInWindow(scroller, "the step's scrolling column")
        assertReadableWidth(scroller, "the step's scrolling column", MIN_STEP_REGION_WIDTH_DP)
        assertTrue(
            "the step's scrolling column starts at ${scrollerBox.top}, above the bottom of the app-bar " +
                "title at ${titleBox.bottom}: the scaffold's content padding is not keeping the step " +
                "clear of the top bar in this ${windowWidthDp.value}x${windowHeightDp.value}dp window",
            scrollerBox.top >= titleBox.bottom - CONTAINMENT_TOLERANCE_DP,
        )
        assertTrue(
            "the step's scrolling column reaches ${scrollerBox.bottom}, past the top of the primary action " +
                "at ${actionBox.top}: step rows would render under the pinned bottom bar and the last " +
                "row would be unreachable by scrolling",
            scrollerBox.bottom <= actionBox.top + CONTAINMENT_TOLERANCE_DP,
        )

        val extentAtRest = remainingScrollDp(scroller)
        assertTrue(
            "the step reports $extentAtRest of content under the viewport at rest (${axisText(scroller)}): " +
                "with ${SCROLL_OVERFLOW_SERVERS} community servers in the list this rig expects the step " +
                "to overflow the ${scrollerBox.bottom - scrollerBox.top} region the shell reserves, so " +
                "the reveal below would otherwise be re-asserting a first-paint claim",
            extentAtRest > 0.dp,
        )

        val lastRowMatcher = rowMatcher()
        val lastRow = composeRule.onNode(lastRowMatcher)
        // The list is lazy, so the row this claim is about is not composed while it sits below the
        // viewport: scrolling to it is the first query, not an existence check on a row that cannot be
        // in the tree yet.
        scroller.performScrollToNode(lastRowMatcher)
        composeRule.waitForIdle()
        lastRow.assertExists("the last community server row must exist after scrolling the list to it")
        scrollUntilInsideBand(scroller, lastRow)

        assertWithinWindow(lastRow)
        val rowBounds = lastRow.getUnclippedBoundsInRoot()
        val rowBand = reachableBand()
        assertLastRowInsideTheRegion(lastRow, rowBounds, rowBand)
        assertContainedInWindow(lastRow, "the last community server row")
        assertOperableHeight(lastRow, "the last community server row", MIN_OPERABLE_HEIGHT_DP)

        // Signed on purpose (issue 137 datum (c)): the two terms telescope into "what lies below the last
        // row" only if the row's own overhang below the region counts against them. Clamping that term at
        // zero reads an overhang as if it were content, which turned a 16 dp inset into a false 48 dp
        // shortfall on a sibling screen's short-landscape band.
        val belowRegionDp = rowBand.bottom - rowBounds.bottom
        val hiddenBelowDp = remainingScrollDp(scroller)
        assertTrue(
            "after bringing the last community server row into the region the shell reserves " +
                "(${rowBand.top}..${rowBand.bottom}), ${belowRegionDp + hiddenBelowDp} of content lies below " +
                "it ($belowRegionDp from its bottom edge at ${rowBounds.bottom} to the foot of that region, " +
                "negative when the row hangs past it, then $hiddenBelowDp still under the viewport, " +
                "${axisText(scroller)}): at most ${MAX_TAIL_BELOW_LAST_ROW.value}dp may separate it — the " +
                "step's own ${SERVER_NAV_CLEARANCE_DP.value}dp navigation clearance plus " +
                "${LIST_SPACING_DP.value}dp of list spacing plus rounding — in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            belowRegionDp + hiddenBelowDp <= MAX_TAIL_BELOW_LAST_ROW,
        )

        forEveryControl { control ->
            assertWithinWindow(control.node)
            assertContainedInWindow(control.node, "${control.label} after scrolling the step")
        }
    }

    /**
     * The step's last content row measured against the region the shell reserves for it. Wholly inside,
     * except in the variant that declares its window cannot show a row whole: there the honest floor is
     * that the row's middle — the part a user sees and taps — rests inside the region, and the tail bound
     * in [assertStepRegionAndItsLastRowReachable] is what keeps "scrollable" and "reachable" apart (the
     * same degradation issue 137 documented for the review step's last row). Which regime applies is the
     * runner's [regionShowsLastRowWhole], not this frame's measurement; both print their numbers.
     */
    private fun assertLastRowInsideTheRegion(
        lastRow: SemanticsNodeInteraction,
        rowBounds: DpRect,
        rowBand: DpRect,
    ) {
        val regionHeight = rowBand.bottom - rowBand.top
        val rowHeight = rowBounds.bottom - rowBounds.top
        if (regionShowsLastRowWhole) {
            assertTrue(
                "this variant declares a region tall enough to show the step's last row whole, but the " +
                    "region measures ${regionHeight.value}dp against a row of ${rowHeight.value}dp " +
                    "(region ${rowBand.top}..${rowBand.bottom}, row ${rowBounds.top}..${rowBounds.bottom}) " +
                    "in this ${windowWidthDp.value}x${windowHeightDp.value}dp window: either the chrome has " +
                    "squeezed the step out of a whole row — the defect this claim exists to catch — or this " +
                    "runner's declaration no longer describes the window it pins",
                regionHeight >= rowHeight,
            )
        }
        if (regionHeight >= rowHeight) {
            assertContainedInBand(lastRow, "the last community server row")
        } else {
            val rowCenter = (rowBounds.top + rowBounds.bottom) / 2
            assertTrue(
                "the last community server row spans ${rowBounds.top}..${rowBounds.bottom} with its middle " +
                    "at $rowCenter, outside the ${rowBand.top}..${rowBand.bottom} region this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window leaves it: no scroll position " +
                    "puts any part of the row where the user can tap it",
                middleInsideBand(rowBand, rowBounds),
            )
        }
    }

    /**
     * Non-vacuity of the font-scale runner. One `setContent` per test is what the rule allows, so both
     * copies of the wizard share this composition: the unscaled one fills the certified frame, the
     * `WithFontScale(2f)` copy is stacked below it in a frame of the same size, and the two are told
     * apart by vertical position rather than traversal order.
     *
     * The compared node is the step's header line — the shell renders the same string twice, and only
     * this one sizes itself to its text (the `TopAppBar` title is stretched into its slot, so its box
     * would measure the slot in both copies). Width, not height: Robolectric's legacy renderer stubs
     * glyph advance, so a runner that lost `@GraphicsMode(GraphicsMode.Mode.NATIVE)` keeps both copies
     * at the same width no matter the density override, which is exactly what this catches. The claim
     * is ordering, never a multiple: Android's font-scale table is non-linear and `2f` renders at an
     * effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertFontScaleEnlargesTheWizardChrome() {
        val viewModel = wizardViewModel()
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp).testTag(HARNESS_WINDOW_TAG)) {
                    Column {
                        Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp)) { wizard(viewModel) }
                        Box(modifier = Modifier.requiredSize(windowWidthDp, windowHeightDp)) {
                            WithFontScale(2f) { wizard(viewModel) }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val headers = composeRule.onAllNodesWithText(stepTitle(), substring = false)
        val found = headers.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled wizard and the 2x one to offer exactly four copies of the " +
                "'${stepTitle()}' string between them (app-bar title plus step header in each), found " +
                "$found: the comparison below could otherwise measure one copy's two nodes and call it font scale",
            found == 4,
        )
        val boxes = (0 until found).map { index -> headers[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        assertTrue(
            "the two wizard copies are not stacked the way this comparison pairs their nodes: the unscaled " +
                "copy's header ends at ${boxes[1].bottom} while the scaled copy's title starts at ${boxes[2].top} " +
                "(boxes $boxes)",
            boxes[1].bottom <= boxes[2].top + CONTAINMENT_TOLERANCE_DP,
        )
        val unscaledHeader = boxes[1]
        val scaledHeader = boxes[3]
        val unscaledWidth = unscaledHeader.right - unscaledHeader.left
        val scaledWidth = scaledHeader.right - scaledHeader.left
        assertTrue(
            "the step header measured ${scaledWidth.value}dp wide in the lower (2x font) wizard and " +
                "${unscaledWidth.value}dp in the unscaled one above it (boxes $boxes): a 2x font that does " +
                "not widen the same string means this runner is characterizing a 1x layout",
            scaledWidth > unscaledWidth,
        )
    }

    @Composable
    private fun wizard(viewModel: TcpClientWizardViewModel) {
        TcpClientWizardScreen(
            onNavigateBack = {},
            onComplete = {},
            viewModel = viewModel,
        )
    }

    /**
     * A strict ViewModel double on step 1, pinned to `canProceed = true` so the primary action is live.
     * The list is longer than the fixture pair on purpose: see [SCROLL_OVERFLOW_SERVERS].
     */
    private fun wizardViewModel(): TcpClientWizardViewModel {
        val state = TcpClientWizardTestFixtures.serverSelectionState(selectedServer = TcpClientWizardTestFixtures.testServer)
        val viewModel = mockk<TcpClientWizardViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.canProceed() } returns true
        every { viewModel.getCommunityServers() } returns scrollableServers()
        return viewModel
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly
     * once, must measure the size this variant states, and must coincide with the composition root.
     * Without it, a control stranded off-screen could still lie "inside the window" the assertions use.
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

    /** Something on the shell that a user must be able to read or press. */
    private data class Control(
        val label: String,
        val node: SemanticsNodeInteraction,
        /** Null for a text row: its height grows with the font by design, so only its width is floored. */
        val heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        /** Null for a pressable: only the text rows' sideways squeeze is the failure worth catching. */
        val widthFloor: Dp? = null,
    )

    private fun forEveryControl(block: (Control) -> Unit) {
        listOf(
            Control(
                "back arrow",
                composeRule.onNodeWithContentDescription(resText(R.string.tcp_wizard_cd_back)),
            ),
            Control(
                "app-bar title",
                appBarTitle(),
                heightFloor = null,
                widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
            ),
            Control(
                "'${primaryActionLabel()}' action",
                composeRule.onNode(actionMatcher()),
            ),
            Control(
                "step description paragraph",
                composeRule.onNode(hasText(resText(R.string.tcp_wizard_choose_server_desc), substring = false)),
                heightFloor = null,
                widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
            ),
        ).forEach(block)
    }

    /**
     * The app bar's copy of the step title. The shell renders that string twice (app bar and step
     * header), so the pair is located by position — the app bar's is the upper one — rather than by
     * taking element 0 of an unordered traversal.
     */
    private fun appBarTitle(): SemanticsNodeInteraction {
        val titles = composeRule.onAllNodesWithText(stepTitle(), substring = false)
        val found = titles.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly two copies of '${stepTitle()}' on step 1 (the app-bar title and the step " +
                "header), found $found: the app-bar copy could not be told apart from the step's",
            found == 2,
        )
        val boxes = (0 until found).map { index -> titles[index].getUnclippedBoundsInRoot() }
        return titles[boxes.indices.minBy { boxes[it].top }]
    }

    private fun requireSingleScroller(): SemanticsNodeInteraction {
        val scrollers = composeRule.onAllNodes(hasScrollAction())
        val found = scrollers.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column in the wizard's content area, found $found: the region " +
                "and tail checks below would not know which viewport to measure against",
            found == 1,
        )
        return scrollers[0]
    }

    /**
     * The region scrolled step content can actually rest in: the tagged window narrowed to the step's
     * own scrolling box. A row that slipped behind the app bar — or under the bottom bar — is neither
     * readable nor pressable, and the window alone cannot see either.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = requireSingleScroller().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on sibling harness tasks, it can
     * leave the target straddling the foot of the band. The rest of the distance is closed the way a
     * user's next flick closes it: the column's own `ScrollBy` semantics action, in bounded steps, in
     * the direction the measurement says is short, with the sign convention calibrated rather than
     * assumed. A row no scroll position can bring inside still fails, on the containment assertions
     * that follow, with the position it reached in the message.
     */
    private fun scrollUntilInsideBand(
        scroller: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS) {
            val band = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            // The settle predicate follows the same declaration as the assertion it serves — asking for
            // containment a variant never promised would make the loop oscillate and stop short (issue 137
            // datum (d)) — and in the degraded regime the node is steered by its middle in small
            // increments: a full flick is wider than this region, so one step could carry the middle clean
            // past it, and carry the row out of the lazy list's composed window, where every later
            // measurement of it dies as "Failed to retrieve bounds of the node".
            val degraded = !regionShowsLastRowWhole
            val settled = containedBy(band, bounds) || (degraded && middleInsideBand(band, bounds))
            if (settled) {
                return
            }
            val wanted =
                if (degraded) {
                    if ((bounds.top + bounds.bottom) / 2 < band.top) -1f else 1f
                } else if (bounds.bottom > band.bottom) {
                    1f
                } else {
                    -1f
                }
            val step = if (degraded) (band.bottom - band.top) / 4 else SCROLL_STEP_DP
            val before = scrollOffset() ?: 0f
            scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * stepPx(step)) }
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

    /** One [scrollUntilInsideBand] step, in the pixels the `ScrollBy` action expects. */
    private fun stepPx(step: Dp): Float = step.value * density()

    /**
     * How much of the step's content still lies below the viewport, in dp: `maxValue - value` from the
     * published axis, through the display density. A column whose content fits its viewport reports zero
     * extent, which measures as none remaining.
     */
    private fun remainingScrollDp(scroller: SemanticsNodeInteraction): Dp {
        val axis = SCROLL_AXIS.find(scroller.snapshotTree()) ?: return 0.dp
        return (axis.groupValues[2].toFloat() - axis.groupValues[1].toFloat()).dp / density()
    }

    /** The axis as the step published it, for failure messages; says so when there is none. */
    private fun axisText(scroller: SemanticsNodeInteraction): String =
        SCROLL_AXIS.find(scroller.snapshotTree())?.let { "axis at ${it.groupValues[1]} of ${it.groupValues[2]} px" }
            ?: "no VerticalScrollAxisRange published"

    private fun scrollOffset(): Float? {
        val config =
            requireSingleScroller()
                .fetchSemanticsNode("the step's scrolling column")
                .config
        // `SemanticsConfiguration` has no `getOrNull`, and reading a key the node does not publish
        // throws — which would turn "this column cannot scroll" into a confusing crash.
        return if (config.contains(AXIS_KEY)) config[AXIS_KEY].value() else null
    }

    /** `+1` when a positive `ScrollBy` delta advances toward the end, `-1` when it reads as the gesture. */
    private var advanceSign = -1f

    /** The node's full measured box, wholly inside the region scrolled content rests in. */
    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, reachableBand(), label, "region the shell reserves")

    /** The node's full measured box, wholly inside the harness window on all four edges. */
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
            "'$label' sits at $bounds, not wholly inside the ${(container.bottom - container.top).value}dp " +
                "$containerName (left ${container.left}, top ${container.top}, right ${container.right}, " +
                "bottom ${container.bottom}) of this ${windowWidthDp.value}x${windowHeightDp.value}dp window",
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
     * Whether the node's vertical middle rests inside [band]: the fallback containment claim, and the
     * settle point that goes with it, for a node taller than the region the shell leaves it (see
     * [assertStepRegionAndItsLastRowReachable]).
     */
    private fun middleInsideBand(
        band: DpRect,
        bounds: DpRect,
    ): Boolean {
        val middle = (bounds.top + bounds.bottom) / 2
        return middle >= band.top - CONTAINMENT_TOLERANCE_DP && middle <= band.bottom + CONTAINMENT_TOLERANCE_DP
    }

    /** The control's own height, measured: [floor] or more. Containment alone cannot see a squeeze. */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor there is nothing to press or show, even " +
                "though a squeezed box still lies wholly inside the window",
            height >= floor,
        )
    }

    /** The row's own width, measured: [floor] or more — the only check here that sees a sideways squeeze. */
    private fun assertReadableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $floor it is no longer a readable row but a stack " +
                "of wrapped fragments",
            width >= floor,
        )
    }

    /** The step's last community-server card: the clickable row, so the height floor measures the row and not one label. */
    private fun rowMatcher(): SemanticsMatcher = hasClickAction() and hasText(lastServerName(), substring = false)

    private fun actionMatcher(): SemanticsMatcher = hasClickAction() and hasText(primaryActionLabel(), substring = false)

    private fun primaryActionLabel(): String = resText(R.string.tcp_wizard_next)

    private fun stepTitle(): String = resText(R.string.tcp_wizard_choose_server)

    private fun lastServerName(): String = scrollableServers().last().name

    /** The fixture pair plus enough further entries that the step overflows the shell's region (see [SCROLL_OVERFLOW_SERVERS]). */
    private fun scrollableServers(): List<TcpCommunityServer> =
        TcpClientWizardTestFixtures.testServers +
            listOf(
                TcpCommunityServer(name = "Third Server", host = "third.example.com", port = 6000),
                TcpCommunityServer(name = "Fourth Server", host = "fourth.example.com", port = 7000),
                TcpCommunityServer(name = "Fifth Server", host = "fifth.example.com", port = 8000),
            )

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /**
         * Community servers past the fixture's two. The list is a boundary value the step asks its seam
         * for, and its length is what makes "the last row is reachable" a scroll claim in both runners:
         * the header plus five ~72 dp cards exceed the ~110 dp the short-landscape variant leaves, and
         * even the tall portrait variant's band is shorter than the list at 2x font.
         */
        const val SCROLL_OVERFLOW_SERVERS = 5

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Measured in both runners (see the issue note): the app-bar back icon is 24 dp of glyph inside
         * a 48 dp touch target, the bottom-bar button ~40 dp at 1x and ~48 dp at 2x. Half the smallest
         * of those cannot redden correct code, while a row the band squeezed toward zero still reddens it.
         */
        val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** The step region's own width floor: below this the cards themselves would be unreadable. */
        val MIN_STEP_REGION_WIDTH_DP = 200.dp

        /**
         * Narrowest strip a text row may render at. The sibling settings-card fixtures measured the same
         * floor against one-word-per-line squeezes (issue 120 measured 34.5 dp for one); far below any
         * correct rendering, far above a collapsed stack.
         */
        val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /** The bottom bar's `Row` padding (`WizardComponents.kt`, `padding(16.dp)`), which the tail bound allows for. */
        val BAR_CONTENT_PADDING_DP = 16.dp

        /**
         * Between the primary action and the foot of the window only the bar's 16 dp content padding may
         * lie (Robolectric publishes no `systemBars` insets into Compose, so the bar's
         * `navigationBarsPadding()` resolves to 0 here) plus rounding. A bar pushed up by a stray
         * `padding(bottom = …)` measures hundreds of dp here.
         */
        val MAX_GAP_BELOW_PRIMARY_ACTION = BAR_CONTENT_PADDING_DP + 8.dp

        /** The step's own trailing "bottom spacing for navigation bar" item (`ServerSelectionStep.kt`). */
        val SERVER_NAV_CLEARANCE_DP = 100.dp

        /** `Arrangement.spacedBy(8.dp)` between the step's list items (`ServerSelectionStep.kt`). */
        val LIST_SPACING_DP = 8.dp

        /**
         * Below the last community-server row only the step's own navigation clearance
         * ([SERVER_NAV_CLEARANCE_DP]) plus one list gap ([LIST_SPACING_DP]) plus rounding for the
         * pixel-reported axis may lie. Anything that grows beneath the last server row is a whole row
         * tall, so a bound this tight still reddens it.
         */
        val MAX_TAIL_BELOW_LAST_ROW = SERVER_NAV_CLEARANCE_DP + LIST_SPACING_DP + 8.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any row of this list. */
        const val MAX_SCROLL_STEPS = 60

        /** `ScrollAxisRange(value=…, maxValue=…)` as the step publishes it in the semantics tree. */
        val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
