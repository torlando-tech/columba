package network.columba.app.ui.screens.tcpclient

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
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
 * so a short window or a big font does not squeeze its tail to zero height — it puts the tail behind a fold
 * the user has to discover. The contract here is therefore about *reaching*: the controls the step hands the
 * user (three connection fields, the two IFAC fields and their reveal action, three network-restriction
 * segments, the mode dropdown, two switches, the KISS row, and the two fields of the expanded proxy and
 * fixed-MTU blocks) must each arrive inside the reachable band at their real measured size, and the last
 * content row — the fixed-MTU block with its supporting text, at the bottom of the deepest card — must be
 * the end of the scrollable content.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertWindowIsTheVisibleFrame] — the frame the containment checks measure against really is the window
 *    this runner's device qualifier produced (width as claimed, height inside the range that makes the
 *    claimed shape true, coincident with the composition root). Without it, containment could certify an
 *    off-screen frame.
 *  - [assertStepOverflowsTheBandAtRest] — non-vacuity of the scroll claims: the step's own column must
 *    publish a positive extent, so "reachable by scrolling" is not being satisfied by content that never
 *    left the screen.
 *  - [assertEveryControlReachableAndUnsquizzed] — each control arrives inside the reachable band and inside
 *    the window, the pressables measured tall enough to press and the paragraph rows wide enough to read.
 *  - [assertNothingLiesBelowTheLastContentRow] — the last content row ends the scrollable content: the
 *    distance from *its own* bottom edge to the end of the content may be padding only, measured as the part
 *    still visible inside the band plus the part the axis reports under the viewport, so it does not depend
 *    on where the reveal happened to stop (`findings/tail-check-must-measure-from-control-edge-not-viewport.md`;
 *    both terms are printed separately, because a large in-band term means the rig failed to reveal and a
 *    large below-viewport term means the layout grew beneath the tail).
 *  - [assertLayoutGrewUnderFontScale] — non-vacuity of the font-scale runner: the enlarged copy really is
 *    enlarged (plan §2.1 item 1 — without `@GraphicsMode(NATIVE)` the legacy renderer measures text at
 *    5 px/char at any size, and every claim above would characterize a 1x step).
 *
 * **Window.** The device shape comes from each runner's `@Config` qualifier, and the composition wraps the
 * content in a `fillMaxSize` box certified by [assertWindowIsTheVisibleFrame] — never a `requiredSize`
 * frame, which the host viewport centres by overflowing it symmetrically, so containment against such a
 * frame certifies content above and below the display (plan §2.1 note 3). `ComposeUiHarness.withWindowHeightDp`
 * is not used: it pins the width at 640 dp (finding `withwindowheightdp-pins-width-to-640dp.md`), and the
 * extra width over a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font
 * description tall — which is the pressure this step's KISS and Tor paragraphs are all about.
 *
 * **Band.** Containment is measured against the *reachable band*: the tagged window narrowed to the step's
 * own scroll column. That is why this rig renders the wizard's real chrome rather than the bare step: the
 * host hands the step the `Scaffold` content padding (`TcpClientWizardScreen.kt:82-152`), and handing it the
 * whole window instead would leave the tail certified while resting behind the Save bar. Measured with this
 * rig on unmodified production (`@GraphicsMode(NATIVE)`), unclipped dp — the landscape numbers are the ones
 * the assertion messages below carried:
 *
 * ```
 * w640dp-h320dp-xhdpi   window 640x272   band left=16 top=80 right=624 bottom=176  -> 96.0dp (scale 1)
 *                                                        bottom=170.5               -> 90.5dp (scale 2)
 *   fixed-MTU block (field + supporting text): 100.0dp tall at scale 1, 188.0dp at scale 2
 * w411dp-h891dp-xhdpi   window 411x835 (measured on the sibling step: the `h891dp` frame less the 56 dp
 *                                        status band this theme does not draw under)
 * ```
 *
 * The fixed-MTU block is taller than the landscape band, and no scroll position can make a taller-than-band
 * row wholly inside it: for rows like that the band claim degrades to "its middle lies inside the band"
 * (measured, not assumed — [assertContainedInBand] compares the row's height against the band's), while the
 * tail bound above keeps biting, and the window containment keeps the row on the display.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short, so
 * [scrollUntilInsideBand] closes the remaining distance in bounded flicks in the direction the measurement
 * says is short, with the sign convention calibrated rather than assumed (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * The runners are `ReviewConfigureStepFontScaleTest` and `ReviewConfigureStepLandscapeTest` — one class per
 * file so CI's filename-based shard discovery selects them.
 */
@OptIn(ExperimentalMaterial3Api::class)
abstract class ReviewConfigureStepReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Int

    /** Bounds that make "this window has the shape this runner claims" true; measured in the runner KDocs. */
    protected abstract val minVisibleHeightDp: Float

    protected abstract val maxVisibleHeightDp: Float

    /**
     * Render the wizard's deepest state (the proxy block and the KISS block both open, and the MTU field
     * blank so its supporting-text row is the tallest thing at the tail) at [scale] inside the host chrome,
     * then certify the window before asserting anything about content.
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
     * Render the step twice — unscaled above, scaled below — and compare the same paragraph between the two
     * copies. One `setContent` per test is what the rule allows, so the copies are told apart by position.
     * The claim is ordering, never a multiple: `2f` renders at an effective ~1.7x on this Compose version
     * (plan §2.1 item 2).
     *
     * Each copy gets half the window in its own `Box`: the step's own `verticalScroll` must be handed a
     * bounded height (a nested scrolling column measures it with an infinite maxHeight and the framework
     * refuses that outright), and a plain `verticalScroll` composes every row it is given, so the compared
     * paragraph exists in both copies without either of them scrolling.
     *
     * The compared row is the bootstrap card's description (`tcp_wizard_bootstrap_desc`) — a fixed-width
     * paragraph whose height is a pure function of the text. A wrapper that silently dropped the density
     * override shows up here even though the step's chrome (cards, insets, switch tracks) measures the same
     * either way.
     */
    protected fun assertLayoutGrewUnderFontScale() {
        val upperViewModel = strictViewModel(deepestState())
        val lowerViewModel = strictViewModel(deepestState())
        composeRule.setContent {
            MaterialTheme {
                VisibleWindow(windowWidthDp) {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Box(modifier = Modifier.weight(1f)) {
                            ReviewConfigureStep(viewModel = upperViewModel)
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            WithFontScale(2f) {
                                ReviewConfigureStep(viewModel = lowerViewModel)
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val rows = composeRule.onAllNodes(hasText(bootstrapDescription(), substring = false))
        val found = rows.fetchSemanticsNodes().size
        assertTrue(
            "expected the two copies of the step to offer exactly two bootstrap descriptions between them, " +
                "found $found: the comparison below could otherwise measure one node twice and call it " +
                "font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> rows[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the bootstrap description measures ${enlarged.value}dp tall in the lower (2x) copy and " +
                "${unscaled.value}dp in the upper (1x) copy of the same paragraph in the same " +
                "${windowWidthDp}dp-wide window: the reachability numbers would then be characterizing a " +
                "1x step, not the large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * [windowWidthDp] wide, between [minVisibleHeightDp] and [maxVisibleHeightDp] tall, and the same
     * rectangle as the composition root.
     *
     * Without this the assertions below could measure a box its parent coerced to another size — or a box
     * taller than the window the rule actually shows — in which case content stranded off-screen would still
     * lie "inside the window".
     */
    private fun assertWindowIsTheVisibleFrame() {
        val frame = composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        assertTrue(
            "the harness window measures ${width}x${height}dp, not ${windowWidthDp}dp wide / between " +
                "${minVisibleHeightDp}dp and ${maxVisibleHeightDp}dp tall: the reachability numbers below " +
                "would describe a different screen than this runner's qualifier asks for",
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
     * fits reports zero extent, and then "scrolled to and contained" just re-asserts first paint.
     */
    protected fun assertStepOverflowsTheBandAtRest() {
        val column = requireSingleScrollColumn()
        val extent = axisExtentDp(column)
        assertTrue(
            "the step's scroll column reports $extent of extent (${remainingScrollDp(column)} still under " +
                "the viewport, ${axisText(column)}) in this ${windowWidthDp}dp-wide window: with the proxy " +
                "and KISS blocks open there is far more content than a screen, so a zero extent here means " +
                "the rig is not rendering the step the user sees and every scroll claim below would pass " +
                "without scrolling",
            extent > 0.dp,
        )
    }

    /** Bring every control of the step into the band and measure it. */
    protected fun assertEveryControlReachableAndUnsquizzed() {
        forEveryControl { control -> assertControlReachable(control) }
    }

    /**
     * The last content row of the step — the fixed-MTU block, whose supporting text is the lowest thing the
     * step renders (`ReviewConfigureStep.kt:359-375`) — is the END of the scrollable content: measured from
     * that block's own bottom edge, only the block's 16 dp bottom inset may separate it from the end.
     *
     * The measurement is scroll-position independent, which is what makes it a claim about the layout rather
     * than about the reveal. The distance from the row's bottom edge to the end of the content is taken in
     * two pieces: what still lies between that edge and the foot of the band, plus what the axis reports
     * under the viewport. The two are one telescoping sum — the first term goes negative when the row runs
     * past the foot of the band, which it must, because the row's own overhang is not content below it.
     * Clamping that term at zero (the shape this check had on `ShareColumbaCardReachabilityFixture.kt`,
     * harmless there because that step's tail control is shorter than the band) would double-count the
     * overhang: measured here, the landscape fixed-MTU block sits 32 dp below the band's foot and the clamp
     * turned a 16 dp inset into a 48 dp failure.
     *
     * What keeps the subtraction honest is [assertContainedInBand] below: it demands the row's middle inside
     * the band, so a row stranded a screen away cannot pay for its distance with a negative first term.
     * Reading only the second term — the viewport form — is the flaw this fixture was written to avoid
     * (`findings/tail-check-must-measure-from-control-edge-not-viewport.md`, where a viewport-form check
     * demonstrably passed 252 dp of content hidden below a card's tail action).
     */
    protected fun assertNothingLiesBelowTheLastContentRow() {
        val label = "fixed-MTU block"
        val node = composeRule.onNode(hasText(mtuHint(), substring = true))
        val column = requireSingleScrollColumn()
        column.performScrollToNode(hasText(mtuHint(), substring = true))
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, node)

        assertWithinWindow(node)
        assertContainedInBand(node, label)

        val bounds = node.getUnclippedBoundsInRoot()
        val bandBelowDp = reachableBand().bottom - bounds.bottom
        val hiddenBelowDp = remainingScrollDp(column)
        val belowRowDp = bandBelowDp + hiddenBelowDp
        assertTrue(
            "after bringing $label into view, ${belowRowDp.value}dp of content lies below it " +
                "($bandBelowDp from its bottom edge at ${bounds.bottom} to the foot of the band, plus " +
                "$hiddenBelowDp still under the viewport, ${axisText(column)}): at most " +
                "$MAX_TAIL_BELOW_LAST_ROW of card inset may separate the step's last content row from the " +
                "end of the scrollable content in this ${windowWidthDp}dp-wide window",
            belowRowDp <= MAX_TAIL_BELOW_LAST_ROW,
        )
    }

    /**
     * Something on the step that a user must be able to read or press.
     *
     * [reveal] brings it to the band — usually by scrolling the step's column to the control's own
     * semantics, but a switch is scrolled by its row title and located by geometry, because no matcher can
     * identify a switch without comparing it against its neighbours (see [toggleOnLabeledRow]).
     */
    private data class Control(
        val label: String,
        val reveal: () -> Unit,
        val node: () -> SemanticsNodeInteraction,
        /** Null for a text row: its height grows with the font by design, so only its width is floored. */
        val heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        /** Null for a pressable: only a paragraph squeezed sideways is the failure worth catching. */
        val widthFloor: Dp? = null,
    )

    /** A control found by its own semantics, revealed by scrolling the step's column to it. */
    private fun labelledControl(
        label: String,
        matcher: SemanticsMatcher,
        heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = null,
    ) = Control(
        label,
        reveal = { scrollColumnToNode(matcher) },
        node = { composeRule.onNode(matcher) },
        heightFloor = heightFloor,
        widthFloor = widthFloor,
    )

    /**
     * A switch control: revealed by scrolling to its row title, then found by geometry inside the text block
     * of its own card — [toggleOnLabeledRow] for why no matcher can identify a switch on its own.
     */
    private fun switchControl(
        label: String,
        title: String,
        description: String,
    ) = Control(
        label,
        reveal = { composeRule.onNode(hasText(title, substring = false)).performScrollTo() },
        node = { toggleOnLabeledRow(title, description) },
    )

    /**
     * The controls the step hands the user, in the order the step stacks them. Located by label and role,
     * never by index or by enabled state; the two switches are the exception the geometry helper explains.
     */
    private fun controls(): List<Control> =
        listOf(
            labelledControl("Interface Name field", hasText("Interface Name", substring = false)),
            labelledControl("Target Host field", hasText("Target Host", substring = false)),
            labelledControl("Target Port field", hasText("Target Port", substring = false)),
            labelledControl("IFAC Network Name field", hasText("Network Name", substring = false)),
            labelledControl("IFAC Passphrase field", hasText("Passphrase", substring = false)),
            labelledControl(
                "passphrase reveal action",
                hasClickAction() and hasContentDescription("Show passphrase"),
            ),
            labelledControl("restriction segment 'Any'", hasClickAction() and hasText("Any", substring = false)),
            labelledControl(
                "restriction segment 'Wi-Fi only'",
                hasClickAction() and hasText("Wi-Fi only", substring = false),
            ),
            labelledControl(
                "restriction segment 'Cellular only'",
                hasClickAction() and hasText("Cellular only", substring = false),
            ),
            labelledControl("Interface Mode dropdown", hasText("Interface Mode", substring = false)),
            switchControl("bootstrap switch", "Bootstrap Interface", bootstrapDescription()),
            switchControl("Tor switch", "Connect via Tor (Orbot)", torDescription()),
            labelledControl(
                "KISS framing row",
                hasClickAction() and hasText(KISS_TITLE, substring = false),
            ),
            labelledControl(
                "Tor description paragraph",
                hasText(torDescription(), substring = false),
                heightFloor = null,
                widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
            ),
            labelledControl(
                "KISS description paragraph",
                hasText(kissDescription(), substring = false),
                heightFloor = null,
                widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
            ),
            labelledControl("SOCKS host field", hasText("SOCKS5 Proxy Host", substring = false)),
            labelledControl("SOCKS port field", hasText("SOCKS5 Proxy Port", substring = false)),
            labelledControl("fixed MTU field", hasText("Fixed MTU (bytes)", substring = false)),
        )

    private fun forEveryControl(block: (Control) -> Unit) {
        controls().forEach { control ->
            // Reveal first: a node far off-screen reports an empty `Rect(0,0,0,0)` for its bounds (measured),
            // so anything that resolves or measures the node has to do it after the row has been scrolled in.
            control.reveal()
            composeRule.waitForIdle()
            control.node().assertExists("${control.label} must be present in the step")
            block(control)
        }
    }

    /**
     * Reach [control] and measure it: inside the reachable band, inside the window, and inside its own
     * floors. The shared [assertWithinWindow] runs too — it is what the plan prescribes, it proves the node's
     * lineage really reaches the composition root, and it catches overflow on the clipped bounds the
     * containment checks skip.
     */
    private fun assertControlReachable(control: Control) {
        val column = requireSingleScrollColumn()
        if (remainingScrollDp(column) > 0.dp) {
            control.reveal()
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, control.node())
        }

        val node = control.node()
        assertWithinWindow(node)
        assertContainedInBand(node, control.label)
        assertContainedInWindow(node, control.label)
        control.heightFloor?.let { floor -> assertOperableHeight(node, control.label, floor) }
        control.widthFloor?.let { floor -> assertReadableWidth(node, control.label, floor) }
    }

    /** Scroll the step's own column until [matcher]'s node is inside it, then let the composition settle. */
    private fun scrollColumnToNode(matcher: SemanticsMatcher) {
        requireSingleScrollColumn().performScrollToNode(matcher)
        composeRule.waitForIdle()
    }

    /**
     * The toggle of the card whose texts are [title] and [description], located by geometry measured in one
     * pass.
     *
     * The step's switch cards carry no test tag, so "the Nth toggleable node" is not a stable address. Nor
     * can a `SemanticsMatcher` decide this by itself: picking a switch means comparing two nodes, and a
     * matcher only ever sees one — and querying the tree from inside a matcher (the obvious way to get the
     * row title's box) is answered with "no node found", measured on the first run of this fixture. So the
     * card's texts and every toggleable node are measured together here, after the row has been scrolled
     * into view by [Control.reveal], and exactly one must match.
     *
     * The window is the card's whole text block, not the title line: the `Row` centres its switch
     * (`ReviewConfigureStep.kt:213-236`), so on a card whose description wraps the switch sits beside the
     * description, not beside the title.
     *
     * Every box here is read with `getUnclippedBoundsInRoot`, and that is load-bearing:
     * `SemanticsNode.boundsInRoot` intersects with each ancestor's clip, so a control outside the viewport
     * reports the empty rect — measured, at `fontScale 2f` all three toggles came back as
     * `Rect(0,0,0,0)` and the window swallowed the wrong card's switch. Unclipped bounds are dp, hence the
     * dp tolerance below.
     */
    private fun toggleOnLabeledRow(
        title: String,
        description: String,
    ): SemanticsNodeInteraction {
        val titleBounds =
            composeRule
                .onNode(hasText(title, substring = false))
                .getUnclippedBoundsInRoot()
        val descriptionBounds =
            composeRule
                .onNode(hasText(description, substring = false))
                .getUnclippedBoundsInRoot()
        val top = minOf(titleBounds.top, descriptionBounds.top) - SWITCH_ROW_TOLERANCE_DP
        val bottom = maxOf(titleBounds.bottom, descriptionBounds.bottom) + SWITCH_ROW_TOLERANCE_DP
        val textRight = maxOf(titleBounds.right, descriptionBounds.right)
        val toggles = composeRule.onAllNodes(isToggleable())
        val total = toggles.fetchSemanticsNodes().size
        val boxes = (0 until total).map { toggles[it].getUnclippedBoundsInRoot() }
        val hits =
            boxes.mapIndexedNotNull { index, bounds ->
                if (
                    bounds.bottom > top &&
                        bounds.top < bottom &&
                        bounds.right >= textRight - SWITCH_ROW_TOLERANCE_DP
                ) {
                    index
                } else {
                    null
                }
            }
        assertTrue(
            "expected exactly one toggle on the '$title' row among $total toggleable nodes " +
                "(title $titleBounds, description $descriptionBounds → y $top..$bottom, right >= " +
                "${(textRight - SWITCH_ROW_TOLERANCE_DP).value}dp), got indices $hits $boxes: the step " +
                "stacks its switch cards in a fixed order, so a second or missing match means the rig is " +
                "measuring a different row",
            hits.size == 1,
        )
        return toggles[hits.single()]
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling step, a control there
     * still straddled the foot of the band after it (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action until the control lies
     * wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving, so
     * a control that no scroll position can bring inside still fails on the assertions that follow, with the
     * position it reached in the message.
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
            if (atRestIn(band, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > band.bottom) 1f else -1f
            val before = scrollOffsetDp() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * stepPx) }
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
     * The position [scrollUntilInsideBand] settles in: the node wholly inside [band], or — when the node is
     * taller than the band, which the fixed-MTU block really is (100 dp at 1x, 188 dp at 2x, against a
     * 96 dp short-landscape band) — its middle inside. Asking a scroll position for what no scroll position
     * can give makes the loop oscillate between the two directions without ever settling, and the measured
     * result was a stop 48 dp short of the end of the content.
     */
    private fun atRestIn(
        band: DpRect,
        bounds: DpRect,
    ): Boolean =
        if (bounds.bottom - bounds.top > band.bottom - band.top) {
            val middle = (bounds.top + bounds.bottom) / 2f
            middle > band.top && middle < band.bottom
        } else {
            containedBy(band, bounds)
        }

    /**
     * The band scrolled content can rest in: the tagged window narrowed to the step's own scroll column. A
     * row that slips under the `TopAppBar` or behind the wizard's Save bar is neither readable nor pressable,
     * and the window alone cannot see that.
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
    private fun scrollOffsetDp(): Float? = requireSingleScrollColumn().axis()?.let { it.value() / density() }

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version reads
     * the delta as the gesture instead. Calibrated on the first flick that moves the axis rather than
     * assumed: a layer-C failure must mean "this layout strands a control", never "compose-ui-test changed a
     * sign convention".
     */
    private var advanceSign = -1f

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column in the wizard host, found $found: the containment checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /**
     * The node's full measured box, wholly inside the reachable band — operable whole — *provided the band
     * can contain it at all*. Measured rather than assumed: the fixed-MTU block is 100 dp / 188 dp tall and
     * the landscape band is 96 dp, and no correct layout can fit a 100 dp row into a 96 dp window, so for
     * such a row the claim degrades to its middle lying inside the band. A stranded row fails that too: its
     * middle is a screen away from the band.
     */
    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val band = reachableBand()
        val bounds = node.getUnclippedBoundsInRoot()
        if (bounds.bottom - bounds.top > band.bottom - band.top) {
            val middle = (bounds.top + bounds.bottom) / 2f
            assertTrue(
                "'$label' is ${(bounds.bottom - bounds.top).value}dp tall — taller than the " +
                    "${(band.bottom - band.top).value}dp reachable band — so the most this rig can ask is " +
                    "that the middle of the row be visible, and at $bounds its middle ($middle) is not " +
                    "inside the band $band in this ${windowWidthDp}dp-wide window",
                middle > band.top && middle < band.bottom,
            )
            return
        }
        assertContained(node, band, label, "reachable band")
    }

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
     * inside the band, and keeps reporting a plausible box (issue 120 measured a squeezed chip row at
     * 34.5 dp).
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
     * Diagnostic used while tuning the floors below: every control's measured box, the reachable band and the
     * scroll axis, gathered into one message. Called only by the temporary probe tests, which are deleted
     * once the floors carry these numbers.
     */
    protected fun probeReport(): String {
        val column = requireSingleScrollColumn()
        val rows =
            controls().map { control ->
                control.reveal()
                composeRule.waitForIdle()
                val node = control.node()
                scrollUntilInsideBand(column, node)
                val box = node.getUnclippedBoundsInRoot()
                "'${control.label}' x ${box.left}..${box.right} y ${box.top}..${box.bottom} " +
                    "[${(box.right - box.left).value}x${(box.bottom - box.top).value}]"
            }
        return "window=${composeRule.onNodeWithTag(WINDOW_TAG).getUnclippedBoundsInRoot()} " +
            "band=${reachableBand()} axis=${axisText(column)}\n" + rows.joinToString("\n")
    }

    /** The wizard chrome around the step, as the host composes it.
     *
     * A `Scaffold` with the review-title app bar and the real [WizardBottomBar], carrying the same
     * `imePadding().navigationBarsPadding()` the screen gives it (`TcpClientWizardScreen.kt:82-152`), and the
     * step inside the content padding. Rendering the bare step instead would hand it a band a whole Save bar
     * taller than the user's.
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
     * The window under test: `fillMaxSize()`, i.e. the whole visible host window the class' screen qualifier
     * produced, tagged so the assertions can name it. [LocalConfiguration] is republished with [widthDp] so a
     * component reading the configuration agrees with the rectangle being measured; the height is already the
     * device's, because this *is* the device window.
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

    /** The deepest layout the step can take: proxy and KISS blocks open, MTU blank so the hint row tails it. */
    private fun deepestState(): TcpClientWizardState =
        TcpClientWizardTestFixtures
            .reviewConfigureState()
            .copy(
                socksProxyEnabled = true,
                kissFraming = true,
                fixedMtu = "",
            )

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

        /** Slack for a card's vertical centring when matching its texts to its toggle. */
        private val SWITCH_ROW_TOLERANCE_DP = 8.dp

        /**
         * Half the smallest pressable this rig measures, so the floor cannot redden correct code while a row
         * the band squeezed toward zero still reddens it — which is what the floor exists to catch.
         *
         * Not 48 dp, and that is deliberate: the material 48 dp is a *touch target*, and the nodes this step
         * publishes carry their visual size, not that target (measured: 40x40 for the passphrase reveal
         * `IconButton`, 52x32 for a `Switch`). The floor therefore catches a control collapsed by a squeezed
         * column, which is the failure this layer can produce; the touch-target claim belongs to Espresso.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest strip a description paragraph may render at: well under the narrowest measurement this
         * rig records (see the probe numbers quoted in the runner KDocs) and well above the 34.5 dp that
         * issue 120 measured for a row squeezed into one-word lines.
         */
        private val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this step. */
        private const val MAX_SCROLL_STEPS = 80

        /**
         * Between the step's last content row and the end of the scrollable content only padding may lie: the
         * fixed-MTU block's own 16 dp bottom inset (`ReviewConfigureStep.kt:360`) and rounding — the axis is
         * reported in pixels, and the in-band part of the distance comes from dp bounds measured at the
         * runner's density. The step's own 16 dp bottom padding (`:81`) sits *outside* the scroll container,
         * so it is not part of the content and not counted here. A whole extra row is tens of dp tall, so a
         * bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_LAST_ROW = 16.dp + 8.dp
    }
}
