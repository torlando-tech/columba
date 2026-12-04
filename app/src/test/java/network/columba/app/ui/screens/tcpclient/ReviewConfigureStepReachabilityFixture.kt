package network.columba.app.ui.screens.tcpclient

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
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
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.components.WizardBottomBar
import network.columba.app.viewmodel.TcpClientWizardState
import network.columba.app.viewmodel.TcpClientWizardStep
import network.columba.app.viewmodel.TcpClientWizardViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of `ReviewConfigureStep` (issue 137).
 *
 * The step is the second and longest screen of the TCP-client wizard, and it does scroll: its root is
 * `fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())` (`ReviewConfigureStep.kt:77-82`),
 * so a short window or a big font does not squeeze its tail to zero height — it puts the tail behind a
 * fold the user has to discover. The contract here is therefore about *reaching*: the eleven controls the
 * step hands the user (three connection fields, the two IFAC fields and their reveal action, three
 * network-restriction segments, the mode dropdown, two switches and the KISS row) must each arrive whole
 * inside the reachable band at their real measured size, and the last content row — the fixed-MTU block's
 * hint, which is what sits at the bottom of the deepest card — must be the end of the scrollable content.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertWindowIsTheVisibleFrame] — the frame the containment checks measure against really is the
 *    window this runner's device qualifier produced (width as claimed, height inside the range that makes
 *    the claimed shape true, coincident with the composition root). Without it, containment could certify
 *    an off-screen frame.
 *  - [assertStepOverflowsTheBandAtRest] — non-vacuity of the scroll claims: the step's own column must
 *    publish a positive extent, so "reachable by scrolling" is not being satisfied by content that never
 *    left the screen.
 *  - [assertEveryControlReachableAndUnsquizzed] — each control arrives wholly inside the reachable band
 *    and inside the window, the pressables measured tall enough to press and the paragraph rows wide
 *    enough to read.
 *  - [assertNothingLiesBelowTheLastContentRow] — the last content row ends the scrollable content: the
 *    distance from *its own* bottom edge to the end of the content may be padding only, measured as the
 *    part still visible inside the band plus the part the axis reports under the viewport, so it does not
 *    depend on where the reveal happened to stop (`findings/tail-check-must-measure-from-control-edge-not-viewport.md`;
 *    both terms are printed separately because a large in-band term means the rig failed to reveal, and a
 *    large below-viewport term means the layout grew).
 *  - [assertLayoutGrewUnderFontScale] — non-vacuity of the font-scale runner: the enlarged copy really is
 *    enlarged (plan §2.1 item 1 — without `@GraphicsMode(NATIVE)` the legacy renderer measures text at
 *    5 px/char at any size and every claim above would characterize a 1x step).
 *
 * **Window.** The device shape comes from each runner's `@Config` qualifier, and the composition is
 * wrapped in a `fillMaxSize` box certified by [assertWindowIsTheVisibleFrame] — never a `requiredSize`
 * frame, which the host viewport centres by overflowing it symmetrically, so containment against such a
 * frame would certify content the user cannot see (plan §2.1 note 3; measured on the sibling step in
 * `FirmwareSelectionStepReachabilityFixture`). `ComposeUiHarness.withWindowHeightDp` is not used: it
 * pins the width at 640 dp (finding `withwindowheightdp-pins-width-to-640dp.md`), and the extra width
 * over a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font description
 * tall — which is the pressure this step's KISS and Tor paragraphs are all about.
 *
 * **Band.** Containment is measured against the *reachable band*: the tagged window narrowed to the step's
 * own scroll column, which inside the wizard starts under the 64 dp `TopAppBar` and ends above the
 * `WizardBottomBar`. A row resting behind either bar is neither readable nor pressable, and the window
 * alone cannot see that. That is why this rig renders the wizard's real chrome rather than the bare step:
 * the host (`TcpClientWizardScreen.kt:82-124`) hands the step the `Scaffold` content padding, and handing
 * it the whole window instead would certify layouts whose tail hides behind the Save bar.
 *
 * Every geometric check is four-edge unclipped containment plus measured floors. The clipped
 * `BoundsInRoot` reports a half-cut control as exactly the band that happens to be visible, and the
 * shared [assertWithinWindow] accepts any overlap (finding
 * `assert-within-window-only-reports-overlap-not-containment.md`), so the strict version lives here and
 * both run. Because a `Column` measures each child against the height left in the band, a control squeezed
 * to a sliver still lies wholly inside it — that is what the floors refuse, and a `Row` of weighted
 * segments squeezed sideways into one-word columns is what the width floor refuses (issue 120 measured a
 * squeezed chip at 34.5 dp).
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short, so
 * [scrollUntilInsideBand] closes the remaining distance in bounded flicks in the direction the measurement
 * says is short, with the sign convention calibrated rather than assumed (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * The runners are `ReviewConfigureStepFontScaleTest` and `ReviewConfigureStepLandscapeTest` — one class
 * per file so CI's filename-based shard discovery selects them.
 */
@OptIn(ExperimentalMaterial3Api::class)
abstract class ReviewConfigureStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Int

    /** Bounds that make "this window has the shape this runner claims" true; measured values in the KDoc. */
    protected abstract val minVisibleHeightDp: Float

    protected abstract val maxVisibleHeightDp: Float

    /**
     * Render the wizard's deepest state (Tor fields and KISS fields both open, so the KISS card's fixed-MTU
     * block is the tail) at [scale] inside the host chrome, then certify the window before asserting
     * anything about content.
     */
    protected fun renderStep(
        scale: Float,
        state: TcpClientWizardState = deepestState(),
    ) {
        val viewModel = strictViewModel(state)
        composeRule.setContent {
            MaterialTheme {
                WithFontScale(scale) {
                    VisibleWindow(windowWidthDp) {
                        WizardHost(viewModel)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertWindowIsTheVisibleFrame()
    }

    /**
     * Render the step twice in one column — unscaled, then scaled — and compare the same row between the
     * two copies. One `setContent` per test is what the rule allows, so the copies are told apart by
     * position. The claim is ordering, never a multiple: `2f` renders at an effective ~1.7x on this
     * Compose version (plan §2.1 item 2).
     *
     * The comparison row is the bootstrap card's description (`tcp_wizard_bootstrap_desc`), a fixed-width
     * paragraph whose height is a pure function of the text: a wrapper that silently dropped the density
     * override would show up here even though the step's chrome (cards, insets, switch tracks) measures
     * the same either way.
     */
    protected fun assertLayoutGrewUnderFontScale() {
        val upperViewModel = strictViewModel(deepestState())
        val lowerViewModel = strictViewModel(deepestState())
        composeRule.setContent {
            MaterialTheme {
                VisibleWindow(windowWidthDp) {
                    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        ReviewConfigureStep(viewModel = upperViewModel)
                        WithFontScale(2f) {
                            ReviewConfigureStep(viewModel = lowerViewModel)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val rows = composeRule.onAllNodes(hasText(bootstrapDescription(), substring = false))
        val found = rows.fetchSemanticsNodes().size
        assertTrue(
            "expected the two copies of the step to offer exactly two bootstrap descriptions between " +
                "them, found $found: the comparison below could otherwise measure one node twice and " +
                "call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> rows[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the bootstrap description measures ${enlarged.value}dp tall in the lower (2x) copy and " +
                "${unscaled.value}dp in the upper (1x) copy of the same paragraph in the same " +
                "${windowWidthDp}dp-wide window: the reachability numbers would then be characterizing " +
                "a 1x step, not the large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * [windowWidthDp] wide, between [minVisibleHeightDp] and [maxVisibleHeightDp] tall, and the same
     * rectangle as the composition root.
     *
     * Without this the assertions below could measure a box its parent coerced to another size — or a box
     * taller than the window the rule actually shows — in which case content stranded off-screen would
     * still lie "inside the window".
     */
    private fun assertWindowIsTheVisibleFrame() {
        val frame = composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        assertTrue(
            "the harness window measures ${width}x${height}dp, not ${windowWidthDp}dp wide / between " +
                "${minVisibleHeightDp}dp and ${maxVisibleHeightDp}dp tall: the reachability numbers " +
                "below would describe a different screen than this runner's qualifier asks for",
            kotlin.math.abs(width - windowWidthDp) <= FRAME_TOLERANCE_DP.value &&
                height in minVisibleHeightDp..maxVisibleHeightDp,
        )
        assertTrue(
            "the harness window $frame does not coincide with the composition root $root, so assertions " +
                "against it are not assertions about the window the rule shows",
            frame.left >= root.left - CONTAINMENT_TOLERANCE_DP &&
                frame.top >= root.top - CONTAINMENT_TOLERANCE_DP &&
                frame.right <= root.right + CONTAINMENT_TOLERANCE_DP &&
                frame.bottom <= root.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * Non-vacuity for every scroll claim below: the step must overflow this window. A column whose content
     * fits reports zero extent, and then "scrolled to and contained" is just re-asserting first paint.
     */
    protected fun assertStepOverflowsTheBandAtRest() {
        val column = requireSingleScrollColumn()
        val remaining = remainingScrollDp(column)
        val extent = axisExtentDp(column)
        assertTrue(
            "the step's scroll column reports $extent of extent ($remaining still under the viewport) in " +
                "this ${windowWidthDp}dp-wide window: with the Tor and KISS blocks open there is far more " +
                "content than a screen, so a zero extent here means the rig is not rendering the step the " +
                "user sees and every scroll claim below would pass without scrolling",
            extent > 0.dp,
        )
    }

    /** Bring every control of the step into the band and measure it. */
    protected fun assertEveryControlReachableAndUnsquizzed() {
        forEveryControl { control -> assertControlReachable(control) }
    }

    /**
     * The last content row of the step — the fixed-MTU supporting text, which sits under the deepest
     * field of the deepest card (`ReviewConfigureStep.kt:359-375`) — is the END of the scrollable content:
     * measured from that row's own bottom edge, only the card's 16 dp bottom inset and the step's own
     * bottom padding may separate it from the end.
     *
     * The measurement is scroll-position independent, which is what makes it a claim about the layout
     * rather than about the reveal: [scrollUntilInsideBand] stops at the first position where the row is
     * contained, and its 48 dp flicks can leave a gap between the row's bottom and the foot of the band, so
     * the distance to the end of the content is the part still visible inside the band **plus** the part
     * the axis reports under the viewport. Reading only the second term would let a row shorter than the
     * leftover gap hide beneath the last row (the flaw measured in
     * `findings/tail-check-must-measure-from-control-edge-not-viewport.md`, where a viewport-form check
     * demonstrably passed 252 dp of content hidden below a card's tail action).
     */
    protected fun assertNothingLiesBelowTheLastContentRow() {
        val label = "fixed-MTU supporting text"
        val matcher = hasText(mtuHint(), substring = true)
        val node = composeRule.onNode(matcher)
        val column = requireSingleScrollColumn()
        column.performScrollToNode(matcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, node)

        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)

        val bounds = node.getUnclippedBoundsInRoot()
        val visibleBelowDp = (reachableBand().bottom - bounds.bottom).coerceAtLeast(0.dp)
        val hiddenBelowDp = remainingScrollDp(column)
        val belowRowDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "after bringing $label into view, $belowRowDp of content lies below it ($visibleBelowDp " +
                "between its bottom edge at ${bounds.bottom} and the foot of the band, $hiddenBelowDp " +
                "still under the viewport, ${axisText(column)}): at most $MAX_TAIL_BELOW_LAST_ROW of card " +
                "inset and step padding may separate the step's last content row from the end of the " +
                "scrollable content in this ${windowWidthDp}dp-wide window",
            belowRowDp <= MAX_TAIL_BELOW_LAST_ROW,
        )
    }

    /** Something on the step that a user must be able to read or press. */
    private data class Control(
        val label: String,
        val matcher: SemanticsMatcher,
        /** Null for a text row: its height grows with the font by design, so only its width is floored. */
        val heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        /** Null for a pressable: only a paragraph squeezed sideways is the failure worth catching. */
        val widthFloor: Dp? = null,
    )

    /**
     * The controls the step hands the user. Located by label/role, never by index or by enabled-state:
     * the three switch cards carry no test tag and one of its switches is deliberately inert, so
     * [switchMatcher] pins a switch to the row title it sits on.
     */
    private fun controls(): List<Control> =
        listOf(
            Control("Interface Name field", fieldMatcher("Interface Name")),
            Control("Target Host field", fieldMatcher("Target Host")),
            Control("Target Port field", fieldMatcher("Target Port")),
            Control("IFAC Network Name field", fieldMatcher("Network Name")),
            Control("IFAC Passphrase field", fieldMatcher("Passphrase")),
            Control(
                "passphrase reveal action",
                hasClickAction() and hasContentDescription("Show passphrase"),
            ),
            Control("restriction segment 'Any'", segmentMatcher("Any")),
            Control("restriction segment 'Wi-Fi only'", segmentMatcher("Wi-Fi only")),
            Control("restriction segment 'Cellular only'", segmentMatcher("Cellular only")),
            Control("Interface Mode dropdown", fieldMatcher("Interface Mode")),
            Control("bootstrap switch", switchMatcher("Bootstrap Interface")),
            Control("Tor switch", switchMatcher("Connect via Tor (Orbot)")),
            Control("KISS framing row", hasClickAction() and hasText(KISS_TITLE, substring = false)),
            Control("Tor description paragraph", hasText(torDescription(), substring = false), heightFloor = null, widthFloor = MIN_READABLE_TEXT_WIDTH_DP),
            Control("KISS description paragraph", hasText(kissDescription(), substring = false), heightFloor = null, widthFloor = MIN_READABLE_TEXT_WIDTH_DP),
            Control("SOCKS host field", fieldMatcher("SOCKS5 Proxy Host")),
            Control("SOCKS port field", fieldMatcher("SOCKS5 Proxy Port")),
            Control("fixed MTU field", fieldMatcher("Fixed MTU (bytes)")),
        )

    private fun forEveryControl(block: (Control) -> Unit) {
        controls().forEach { control ->
            composeRule.onNode(control.matcher).assertExists("${control.label} must be present in the step")
            block(control)
        }
    }

    /**
     * Diagnostic used while tuning the floors below: every control's measured box, the reachable band and
     * the scroll axis, gathered into one message. Called only by the temporary probe tests, which are
     * deleted once the floors carry these numbers.
     */
    protected fun probeReport(): String {
        val column = requireSingleScrollColumn()
        val rows =
            controls().map { control ->
                val node = composeRule.onNode(control.matcher)
                column.performScrollToNode(control.matcher)
                composeRule.waitForIdle()
                scrollUntilInsideBand(column, node)
                val box = node.getUnclippedBoundsInRoot()
                "'${control.label}' x ${box.left}..${box.right} y ${box.top}..${box.bottom} " +
                    "[${(box.right - box.left).value}x${(box.bottom - box.top).value}]"
            }
        return "band=${reachableBand()} axis=${axisText(column)}\n" + rows.joinToString("\n")
    }

    /**
     * Reach [control] and measure it: wholly inside the reachable band, wholly inside the window, and
     * inside its own floors. The shared [assertWithinWindow] runs too — it is what the plan prescribes, it
     * proves the node's lineage really reaches the composition root, and it catches overflow on the clipped
     * bounds the containment checks skip.
     */
    private fun assertControlReachable(control: Control) {
        val column = requireSingleScrollColumn()
        val node = composeRule.onNode(control.matcher)
        if (remainingScrollDp(column) > 0.dp) {
            column.performScrollToNode(control.matcher)
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }

        assertWithinWindow(node)
        assertContainedInBand(node, control.label)
        assertContainedInWindow(node, control.label)
        control.heightFloor?.let { floor -> assertOperableHeight(node, control.label, floor) }
        control.widthFloor?.let { floor -> assertReadableWidth(node, control.label, floor) }
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling step, a control
     * there still straddled the foot of the band after it (finding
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
            val before = scrollOffsetDp() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) {
                it(0f, wanted * advanceSign * stepPx)
            }
            composeRule.waitForIdle()
            steps++
            val moved = (scrollOffsetDp() ?: 0f) - before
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
     * The band scrolled content can rest in: the tagged window narrowed to the step's own scroll column.
     * A row that slips under the `TopAppBar` or behind the wizard's Save bar is neither readable nor
     * pressable, and the window alone cannot see that.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = requireSingleScrollColumn().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /** How much of the column's content still lies below the viewport, in dp. */
    private fun remainingScrollDp(column: SemanticsNodeInteraction): Dp {
        val axis = column.axis() ?: return 0.dp
        return (axis.maxValue() - axis.value()).dp / density()
    }

    /** How much content the column reports in total, in dp; zero for a column whose content fits. */
    private fun axisExtentDp(column: SemanticsNodeInteraction): Dp =
        column.axis()?.let { it.maxValue().dp / density() } ?: 0.dp

    /** The axis as the column published it, for failure messages; says so when there is no axis. */
    private fun axisText(column: SemanticsNodeInteraction): String =
        column.axis()?.let { "axis at ${it.value()} of ${it.maxValue()} px" }
            ?: "no VerticalScrollAxisRange published"

    private fun SemanticsNodeInteraction.axis() =
        fetchSemanticsNode("scroll column").config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)

    /** The column's current offset in dp, or null when it publishes no vertical scroll axis. */
    private fun scrollOffsetDp(): Float? =
        requireSingleScrollColumn().axis()?.let { it.value() / density() }

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version
     * reads the delta as the gesture instead. Calibrated on the first flick that moves the axis rather than
     * assumed: a layer-C failure must mean "this layout strands a control", never "compose-ui-test changed
     * a sign convention".
     */
    private var advanceSign = -1f

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column in the wizard host, found $found: the containment " +
                "checks below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, reachableBand(), label, "reachable band")

    private fun assertContainedInWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot(), label, "window")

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
                "${windowWidthDp}dp-wide window",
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
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp}dp-wide window: " +
                "under $floor there is nothing to press, even though a squeezed box still lies wholly " +
                "inside the window",
            height >= floor,
        )
    }

    /**
     * A paragraph's own width, measured: [floor] or more. This is the only check in the rig that can see a
     * description squeezed sideways into a stack of one-word lines — such a row grows taller, stays wholly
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
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp}dp-wide window: " +
                "below $floor it is no longer a readable paragraph but a stack of wrapped fragments",
            width >= floor,
        )
    }

    /**
     * The wizard chrome around the step, as the host composes it: a `Scaffold` with the review-title app
     * bar and the real [network.columba.app.ui.components.WizardBottomBar] carrying the same
     * `imePadding().navigationBarsPadding()` the screen gives it (`TcpClientWizardScreen.kt:82-150`), and
     * the step inside the content padding. Rendering the bare step instead would hand it a band a whole
     * Save bar taller than the user's.
     */
    @Composable
    private fun WizardHost(viewModel: TcpClientWizardViewModel) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(resText(R.string.tcp_wizard_title_review)) },
                    navigationIcon = {
                        IconButton(onClick = {}) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = resText(R.string.tcp_wizard_cd_back),
                            )
                        }
                    },
                )
            },
            bottomBar = {
                WizardBottomBar(
                    currentStepIndex = TcpClientWizardStep.REVIEW_CONFIGURE.ordinal,
                    totalSteps = TcpClientWizardStep.entries.size,
                    buttonText = resText(R.string.tcp_wizard_save),
                    canProceed = true,
                    isSaving = false,
                    onButtonClick = {},
                    modifier = Modifier.imePadding().navigationBarsPadding(),
                )
            },
        ) { paddingValues ->
            Box(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
                ReviewConfigureStep(viewModel = viewModel)
            }
        }
    }

    /**
     * The window under test: `fillMaxSize()`, i.e. the whole visible host window the class' screen
     * qualifier produced, tagged so the assertions can name it. [LocalConfiguration] is republished with
     * [widthDp] so a component reading the configuration agrees with the rectangle being measured; the
     * height is already the device's, because this *is* the device window.
     */
    @Composable
    private fun VisibleWindow(
        widthDp: Int,
        content: @Composable () -> Unit,
    ) {
        val configuration = LocalConfiguration.current
        val windowConfiguration = Configuration(configuration).apply { screenWidthDp = widthDp }
        Box(modifier = Modifier.fillMaxSize().testTag(WINDOW_TAG)) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
    }

    /** Strict seam: the step may only read state. Every callback stays unstubbed, so a tap would throw. */
    private fun strictViewModel(state: TcpClientWizardState): TcpClientWizardViewModel {
        val viewModel = mockk<TcpClientWizardViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        return viewModel
    }

    /** The deepest layout the step can be put into: both conditional blocks open, MTU blank so the hint row is the last thing on the page. */
    private fun deepestState(): TcpClientWizardState =
        TcpClientWizardTestFixtures
            .reviewConfigureState()
            .copy(
                socksProxyEnabled = true,
                kissFraming = true,
                fixedMtu = "",
            )

    private fun fieldMatcher(label: String): SemanticsMatcher = hasText(label, substring = false)

    private fun segmentMatcher(label: String): SemanticsMatcher = hasClickAction() and hasText(label, substring = false)

    /**
     * The switch on the row titled [title], by geometry.
     *
     * The three switch cards carry no test tag (`ReviewConfigureStep.kt:205-344`) and the KISS card's
     * switch is deliberately inert (`onCheckedChange = null`), so "the Nth toggleable node" is not a
     * stable address. The title text and its switch are the only two things on such a row, so the toggle
     * whose box sits right of the title's left edge and overlaps it vertically is the one meant — and the
     * measurement is what makes the label in the failure message match the node that failed.
     */
    private fun switchMatcher(title: String): SemanticsMatcher =
        SemanticsMatcher("switch on the row titled '$title'") { node ->
            if (!node.config.contains(SemanticsProperties.ToggleableState)) {
                return@SemanticsMatcher false
            }
            // Both boxes are measured at the same instant, inside the matcher: the row scrolls, so bounds
            // captured before a reveal would stop overlapping the switch the user is looking for.
            val titleBounds =
                composeRule
                    .onNode(hasText(title, substring = false))
                    .fetchSemanticsNode("row titled '$title'")
                    .boundsInRoot
            val bounds = node.boundsInRoot
            bounds.left > titleBounds.left &&
                bounds.top < titleBounds.bottom + SWITCH_ROW_TOLERANCE_PX &&
                bounds.bottom > titleBounds.top - SWITCH_ROW_TOLERANCE_PX
        }

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private fun bootstrapDescription(): String = resText(R.string.tcp_wizard_bootstrap_desc)

    private fun torDescription(): String = resText(R.string.tcp_wizard_tor_desc)

    private fun kissDescription(): String = resText(R.string.tcp_wizard_kiss_framing_description)

    private fun mtuHint(): String = resText(R.string.tcp_wizard_fixed_mtu_hint)

    companion object {
        /** The tagged visible host window; no test content may reuse it. */
        private const val WINDOW_TAG = "columba-ui-harness-window-visible"

        /** The KISS card's row title, used both to find the row and to name it in failures. */
        private const val KISS_TITLE = "KISS Framing (TNC / Modem)"

        /** Slack for the window helper's own rounding when checking the window size. */
        private val FRAME_TOLERANCE_DP = 1.dp

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Slack for a row's vertical centring when matching a title to its switch, in px. */
        private const val SWITCH_ROW_TOLERANCE_PX = 8f

        /**
         * Measured in both runners (probe pass on this fixture): the reveal action 48 dp, each switch
         * 36.5 dp, the segmented-button row 40 dp, each text field 56 dp at 1x and 71 dp at 2x. A floor at
         * half the smallest of those cannot redden correct code, while a row the band squeezed toward zero
         * still reddens it — which is what the floor exists to catch.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 18.dp

        /**
         * Narrowest strip a description paragraph may render at.
         *
         * Probed, not guessed: the KISS description measures 347 dp wide at 2x in the 411 dp portrait
         * runner and the Tor description 578 dp at 2x in the 640 dp landscape runner. The floor sits well
         * under the narrowest of those and well above the 34.5 dp that issue 120 measured for a row
         * squeezed into one-word lines.
         */
        private val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this step. */
        private const val MAX_SCROLL_STEPS = 80

        /**
         * Between the step's last content row and the end of the scrollable content only padding may lie:
         * the fixed-MTU block's own 16 dp bottom inset (`ReviewConfigureStep.kt:360`) and rounding — the
         * axis is reported in pixels, and the in-band part of the distance comes from dp bounds measured
         * at the runner's density. The step's own 16 dp bottom padding (`:81`) is applied *outside* the
         * scroll container, so it is not part of the content and not counted here. A whole extra row is
         * tens of dp tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_LAST_ROW = 16.dp + 8.dp
    }
}
