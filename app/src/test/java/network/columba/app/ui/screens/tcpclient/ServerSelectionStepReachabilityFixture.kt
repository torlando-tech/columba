package network.columba.app.ui.screens.tcpclient

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import network.columba.app.R
import network.columba.app.test.assertWithinWindow
import org.junit.Assert.assertTrue

/**
 * Layer-C claims for `ServerSelectionStep.kt` (issue 138), shared by the two runners
 * [ServerSelectionStepFontScaleTest] (411x835 dp portrait, `fontScale 2f`) and
 * [ServerSelectionStepLandscapeTest] (640x272 dp short landscape). Both inherit the frame, the wizard chrome
 * and the strict ViewModel seam from [ServerSelectionStepHarnessRig].
 *
 * What the step is: a fixed header block (title + description, `ServerSelectionStep.kt:50-66`) above one
 * `LazyColumn` (`:68-91`) whose rows are the custom-entry card, one card per community server, and a final
 * `Spacer(100.dp)` labelled "bottom spacing for navigation bar". Every pressable thing the step offers lives
 * in that list — the custom card (`onClick = { viewModel.enableCustomMode() }`, `:74-79`) and one card per
 * server (`onClick = { viewModel.selectServer(server) }`, `:81-89`) — so the reachability contract is that
 * each of them can be brought to the user, and that nothing is hiding below the last one.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertLastServerRowIsOffscreenAtRest] — non-vacuity, run first. The list must report positive content
 *    under its viewport and the last server card must not even be composed at rest. Without it, every check
 *    below could be satisfied by a list the window happens to already show, which is a different and weaker
 *    claim about a screen that does not scroll.
 *  - [assertEveryPrimaryActionFitsWholeInBand] — the strong form: each row is brought wholly inside the
 *    reachable band (the harness window narrowed to the list's own box) and the window, and measured tall and
 *    wide enough to press. The shared `assertWithinWindow` runs too — plan §2 prescribes it, and it fails on
 *    the clipped bounds the unclipped checks deliberately skip.
 *  - [assertEveryPrimaryActionKeepsAnOperableTapTarget] — the short-window form, for a band shorter than a
 *    row. Containment is then unsatisfiable for any list at all (the measured 76 dp card cannot lie wholly
 *    inside the measured 20 dp band), so what this variant pins is that each row still keeps a pressable slice
 *    of the band and stays whole against the window's left, right and top edges.
 *    `.scratch/ui-extraction-harness/findings/` records why this step's band is that short.
 *  - [assertLastServerRowIsTheEndOfTheScrollableContent] — the tail contract, measured **from the last row's
 *    own bottom edge**: the part of the distance still visible inside the band plus the part the axis reports
 *    under the viewport, after proving the list is pinned at its end so that the axis term is a measurement
 *    and not an extrapolation. It is two-sided because this step ends on a deliberate `Spacer(100.dp)`: a row
 *    inserted below the last card reddens the ceiling, a step that dropped the clearance reddens the floor.
 *  - [assertTailOfShortBandStaysPressable] — the same tail contract for the window that cannot measure it: a
 *    20 dp band cannot pin the list at its end, and there the published extent is not a distance, so this
 *    form pins that revealing the last row leaves that row alone in the strip, and leaves a strip deep enough
 *    to press.
 *  - [assertTextGrewUnder] — non-vacuity of the font-scale runner: the nodes measured above really are the
 *    enlarged ones (plan §2.1 item 1 — without `@GraphicsMode(NATIVE)` the legacy renderer measures 5 px per
 *    character at any size, and every claim above would characterize a 1x step).
 *
 * Geometry is four-edge containment on `getUnclippedBoundsInRoot()`: clipped bounds report a half-cut row as
 * exactly the part that happens to be visible, so an inoperable row would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared `assertWithinWindow` accepts any overlap, so the
 * strict form lives here and both run). Because `LazyColumn` recycles, no control is looked up before its
 * row has been revealed, and the reveal is `performScrollToIndex`, never injected swipes.
 */
abstract class ServerSelectionStepReachabilityFixture : ServerSelectionStepHarnessRig() {
    /** Render this variant's window with the wizard chrome, certify the frame, leave the list at rest. */
    protected fun renderForReachability(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        stubStepSeams(COMMUNITY_SERVERS)
        renderStep(wrapper)
        assertFrameIsWindow()
    }

    /** The two-copy render the font-scale runner needs, certified the same way. */
    protected fun renderGrowthPair(scale: Float) {
        stubStepSeams(COMMUNITY_SERVERS)
        renderStepTwice(scale)
        assertFrameIsWindow()
    }

    /**
     * Non-vacuity of the whole rig: the list must have content under its viewport, and the last server card
     * must not be composed yet. A `LazyColumn` composes only what its viewport shows, so "not even composed"
     * is the strongest statement available that this row is genuinely off screen in this window.
     */
    protected fun assertLastServerRowIsOffscreenAtRest() {
        val list = requireSingleLazyList()
        val remaining = remainingScrollDp(list)
        assertTrue(
            "the step's list reports $remaining of content under its viewport (${axisText(list)}) in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: with ${COMMUNITY_SERVERS.size} " +
                "community cards there should be rows to scroll to, so the checks below would be re-asserting " +
                "first paint rather than reaching a row",
            remaining > 0.dp,
        )
        composeRule.onAllNodes(cardMatcher(lastServerName())).assertCountEquals(0)
    }

    /**
     * Each primary action: revealed, then wholly inside the reachable band and the window on all four edges,
     * and inside its own floors. The shared `assertWithinWindow` runs too — it is what the plan prescribes,
     * and it fails on the clipped bounds the unclipped checks skip.
     */
    protected fun assertEveryPrimaryActionFitsWholeInBand() {
        forEveryControl { control ->
            assertWithinWindow(control.node)
            assertContainedInWindow(control)
            if (control.rowIndex != null) {
                assertContainedInBand(control)
            }
            control.heightFloor?.let { assertPressable(control, it) }
            control.widthFloor?.let { assertNotSqueezed(control, it) }
        }
    }

    /**
     * The short-window form. In a band shorter than a row no row can lie wholly inside it, so the claim is
     * the one that still binds: the row keeps [MIN_VISIBLE_TAP_HEIGHT_DP] of its height inside the band — a
     * real tap target rather than an invisible row — and stays whole against the window's left, right and top
     * edges. The band and row heights are printed, so the reason it cannot fit whole is on the record.
     */
    protected fun assertEveryPrimaryActionKeepsAnOperableTapTarget() {
        val band = reachableBand()
        forEveryControl { control ->
            assertWithinWindow(control.node)
            assertEdgesWholeInWindow(control)
            if (control.rowIndex != null) {
                assertPressableSliverInsideBand(control, band)
            }
            control.heightFloor?.let { assertPressable(control, it) }
            control.widthFloor?.let { assertNotSqueezed(control, it) }
        }
    }

    /**
     * The step's last server row is the end of the scrollable content: measured from that row's own bottom
     * edge, only the deliberate `Spacer(100.dp)` (`ServerSelectionStep.kt:94`) plus the list's own 8 dp row
     * spacing may separate it from the end. Reading only what the axis reports would let a short row hide in
     * the part still visible below the reveal, and reading only the visible part would let one hide under the
     * viewport, so the assertion is the sum — with both terms printed for attribution. The band term is
     * deliberately **not** clamped at zero: it goes negative exactly when the row's lower edge hangs below the
     * band's foot, which is the part the axis term counts instead; clamping it would make the sum depend on
     * where the reveal happened to stop.
     *
     * For that sum to be a distance in dp, the axis term has to be a measurement rather than an extrapolation,
     * and `LazyColumn` only guarantees that once the list cannot scroll further — so the reveal must have
     * pinned the list at its end, which the first assertion below demands. It does here structurally: the band
     * measures 474.5 dp in this window, taller than the tail it reveals (a 110 dp row plus 8 dp spacing plus
     * the 100 dp clearance), so the list clamps and the number comes out of the row's own box — measured
     * 108.0 dp, exactly the clearance and the spacing. The other precondition is that the reveal have
     * something to clamp against, which fails in the window whose band is shorter than a row;
     * [assertTailOfShortBandStaysPressable] makes the claim that window can support and records why.
     */
    protected fun assertLastServerRowIsTheEndOfTheScrollableContent() {
        val label = "'${lastServerName()}' card"
        val node = composeRule.onNode(cardMatcher(lastServerName()))
        val list = requireSingleLazyList()
        revealRow(list, LAST_SERVER_ROW_INDEX)

        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val band = reachableBand()
        val hiddenBelowDp = remainingScrollDp(list)
        assertTrue(
            "after bringing $label into view the list still reports $hiddenBelowDp of scroll left " +
                "(${axisText(list)}, band $band): the tail bound below is a distance in dp, and while the " +
                "tail is uncomposed `LazyColumn` publishes its extent as an extrapolation, so the number can " +
                "only be read once the list is pinned at its end. This window's band is " +
                "${(band.bottom - band.top).value}dp, taller than the tail (a " +
                "${(bounds.bottom - bounds.top).value}dp row plus ${ROW_SPACING.value}dp of spacing plus the " +
                "${SPACER_BELOW_ROWS.value}dp clearance), so a correct step pins it here and the reveal did not",
            hiddenBelowDp == 0.dp,
        )
        val visibleBelowDp = band.bottom - bounds.bottom
        val belowRowDp = visibleBelowDp + hiddenBelowDp
        val measurement =
            "$visibleBelowDp between the row's bottom edge at ${bounds.bottom} and the foot of the band at " +
                "${band.bottom} (negative: the row hangs below it) + $hiddenBelowDp still under the viewport " +
                "(${axisText(list)}), band $band, row $bounds"
        assertTrue(
            "after bringing $label into view, $belowRowDp of content lies below it ($measurement): between this " +
                "step's last server row and the end of the scrollable content only the " +
                "${SPACER_BELOW_ROWS.value}dp navigation clearance of `ServerSelectionStep.kt:94` and the " +
                "${ROW_SPACING.value}dp row spacing may lie, in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window",
            belowRowDp <= MAX_TAIL_BELOW_LAST_ROW,
        )
        assertTrue(
            "after bringing $label into view only $belowRowDp of content lies below it ($measurement): the step " +
                "reserves ${SPACER_BELOW_ROWS.value}dp below its rows, so a smaller distance means that " +
                "clearance is gone and the last row sits under the wizard's own bottom bar",
            belowRowDp >= MIN_TAIL_BELOW_LAST_ROW,
        )
    }

    /**
     * The tail claim for a band shorter than a row.
     *
     * [assertLastServerRowIsTheEndOfTheScrollableContent] is unavailable here, for a reason worth its own
     * measurement: a 20 dp band over ~690 dp of content means the reveal cannot pin the list at its end, and
     * while the tail is uncomposed the published extent is not a distance — revealing the item just past the
     * last server row moves `VerticalScrollAxisRange` by 500 units while the layout moved 84 dp, and reading
     * that through this runner's density of 2.0 reports 250 dp of scroll for 84 dp. Turning the estimate into
     * a dp bound would pin nothing but the estimate. So this variant keeps the half of the contract the band
     * can see, measured in dp: revealing the step's last row leaves exactly **one** pressable control in the
     * band (that row: nothing else is competing for, or hiding in, the strip), and the band is still deep
     * enough that pressing it means something.
     *
     * The second claim is a floor on a measured 20 dp, and it is deliberately close: the step puts its title
     * and description above the list rather than inside it, and in a 640x272 dp window the `TopAppBar`, the
     * `WizardBottomBar` and that header leave the list 20 dp. A further 5 dp of chrome anywhere in the wizard
     * makes this step impossible to finish in landscape, which is what reddens here — the measurement, not a
     * style choice, and `.scratch/ui-extraction-harness/findings/` carries the note.
     */
    protected fun assertTailOfShortBandStaysPressable() {
        val list = requireSingleLazyList()
        revealRow(list, LAST_SERVER_ROW_INDEX)
        val rowBounds = composeRule.onNode(cardMatcher(lastServerName())).getUnclippedBoundsInRoot()
        val band = reachableBand()
        val bandHeight = band.bottom - band.top
        assertTrue(
            "revealing the step's last server row leaves a band ${bandHeight.value}dp tall in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window ($band, row $rowBounds): under " +
                "${MIN_VISIBLE_TAP_HEIGHT_DP.value}dp nothing in the strip can be pressed, and the step's own " +
                "header — which it keeps outside the scrolling list — is what spends the room",
            bandHeight >= MIN_VISIBLE_TAP_HEIGHT_DP,
        )
        val inBand = pressablesInside(band)
        assertTrue(
            "${inBand.size} pressable controls overlap the band $band with '${lastServerName()}' revealed: " +
                "[$inBand] — the revealed row should be the only one, so anything else here is either content " +
                "the step does not account for or the row itself slipping out of reach",
            inBand.size == 1,
        )
    }

    /** The pressable nodes whose box overlaps [band], described for the message that needs them. */
    private fun pressablesInside(band: DpRect): List<String> {
        val all = composeRule.onAllNodes(hasClickAction())
        val found = all.fetchSemanticsNodes().size
        val inBand =
            (0 until found)
                .filter { index ->
                    val bounds = all[index].getUnclippedBoundsInRoot()
                    bounds.top < band.bottom && bounds.bottom > band.top
                }
        return inBand
            .map { index ->
                val node = all[index].fetchSemanticsNode("a pressable control in the band")
                val config = node.config
                val label =
                    config.getOrNull(SemanticsProperties.Text)?.joinToString(" ")
                        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ")
                        ?: "<no label>"
                "'$label'"
            }
    }

    /**
     * Non-vacuity of the font-scale variant. The step is rendered twice in one frame, unscaled above and
     * scaled below, and the same description paragraph is compared between them — ordering only, never a
     * multiple: Android's font-scale table is non-linear and `2f` renders at an effective ~1.7x
     * (plan §2.1 item 2). The description is the right node: it is the step's only text whose box is a
     * function of the font at a fixed width, so a wrapper that silently dropped the density override shows up
     * here even though the cards' fixed chrome would measure the same either way.
     */
    protected fun assertTextGrewUnder(scale: Float) {
        val paragraph = resText(R.string.tcp_wizard_choose_server_desc)
        val found = composeRule.onAllNodes(hasText(paragraph, substring = false))
        val copies = found.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly two copies of the step's description paragraph (unscaled and ${scale}x) in the " +
                "paired render, found $copies: the comparison below could otherwise measure one node twice " +
                "and call it font scale",
            copies == 2,
        )
        val boxes = (0 until copies).map { index -> found[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the description paragraph measured $enlarged tall in the lower (${scale}x) copy and $unscaled " +
                "tall in the unscaled copy above it, in one ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "frame: the reachability numbers would then be characterizing a 1x step, not the large-font " +
                "one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /**
     * Something in the step a user must be able to read or press. [rowIndex] is the position in the
     * `LazyColumn` (0 = the custom card, then one per server, then a spacing row last), or null for the
     * header block, which the step keeps outside the list and which therefore needs no scrolling.
     */
    private data class Control(
        val label: String,
        val rowIndex: Int?,
        val matcher: SemanticsMatcher,
        val node: SemanticsNodeInteraction,
        val heightFloor: Dp?,
        val widthFloor: Dp?,
    )

    private fun forEveryControl(block: (Control) -> Unit) {
        val descriptionMatcher = hasText(resText(R.string.tcp_wizard_choose_server_desc), substring = false)
        val customMatcher = cardMatcher(resText(R.string.tcp_wizard_custom))
        val controls =
            buildList {
                add(
                    Control(
                        "description paragraph",
                        rowIndex = null,
                        matcher = descriptionMatcher,
                        node = composeRule.onNode(descriptionMatcher),
                        heightFloor = null,
                        widthFloor = MIN_READABLE_WIDTH_DP,
                    ),
                )
                add(
                    Control(
                        "'${resText(R.string.tcp_wizard_custom)}' card",
                        rowIndex = CUSTOM_ROW_INDEX,
                        matcher = customMatcher,
                        node = composeRule.onNode(customMatcher),
                        heightFloor = MIN_OPERABLE_HEIGHT_DP,
                        widthFloor = MIN_ROW_WIDTH_DP,
                    ),
                )
                COMMUNITY_SERVERS.forEachIndexed { position, server ->
                    add(
                        Control(
                            "'${server.name}' card",
                            rowIndex = FIRST_SERVER_ROW_INDEX + position,
                            matcher = cardMatcher(server.name),
                            node = composeRule.onNode(cardMatcher(server.name)),
                            heightFloor = MIN_OPERABLE_HEIGHT_DP,
                            widthFloor = MIN_ROW_WIDTH_DP,
                        ),
                    )
                }
            }
        controls.forEach { control ->
            reveal(control)
            block(control)
        }
    }

    /**
     * Bring [control] into view — the list rows by index, the header block needs nothing — and then prove it
     * is composed exactly once. The order matters: a `LazyColumn` row is absent rather than hidden until its
     * row has been scrolled in, so counting before the reveal would fail on a correct layout.
     */
    private fun reveal(control: Control) {
        if (control.rowIndex != null) {
            revealRow(requireSingleLazyList(), control.rowIndex)
        }
        composeRule.onAllNodes(control.matcher).assertCountEquals(1)
    }

    /** A row's tap target: found by its own label plus the click action, never by position or substring. */
    private fun cardMatcher(label: String): SemanticsMatcher = hasClickAction() and hasText(label, substring = false)

    private fun firstServerName(): String = COMMUNITY_SERVERS.first().name

    private fun lastServerName(): String = COMMUNITY_SERVERS.last().name

    private fun assertContainedInWindow(control: Control) =
        assertContained(control, composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot(), "window")

    private fun assertContainedInBand(control: Control) = assertContained(control, reachableBand(), "reachable band")

    private fun assertContained(
        control: Control,
        container: DpRect,
        containerName: String,
    ) {
        val bounds = control.node.getUnclippedBoundsInRoot()
        assertTrue(
            "'${control.label}' is ${(bounds.bottom - bounds.top).value}dp tall and " +
                "${(bounds.right - bounds.left).value}dp wide inside a " +
                "${(container.bottom - container.top).value}dp x ${(container.right - container.left).value}dp " +
                "$containerName: at $bounds it is not wholly inside $containerName, so it cannot be operated " +
                "or read whole in this ${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(container, bounds),
        )
    }

    /** Left/right/top edges whole in the window; the bottom edge is what the short variant gives up. */
    private fun assertEdgesWholeInWindow(control: Control) {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val bounds = control.node.getUnclippedBoundsInRoot()
        assertTrue(
            "'${control.label}' at $bounds is not inside the ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window $window on its left, right or top edge",
            bounds.left >= window.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= window.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= window.right + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The part of the row the band actually shows: [floor] or more. This is the only assertion that can see a
     * row the wizard chrome has pushed out of the band entirely — such a row keeps reporting a plausible box,
     * and whole-containment on it would be unsatisfiable rather than informative.
     */
    private fun assertPressableSliverInsideBand(
        control: Control,
        band: DpRect,
    ) {
        val bounds = control.node.getUnclippedBoundsInRoot()
        val visible = (minOf(bounds.bottom, band.bottom) - maxOf(bounds.top, band.top)).coerceAtLeast(0.dp)
        assertTrue(
            "'${control.label}' keeps only ${visible.value}dp of its height inside the band: the band measures " +
                "${(band.bottom - band.top).value}dp ($band) while the row measures " +
                "${(bounds.bottom - bounds.top).value}dp at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window, so below $MIN_VISIBLE_TAP_HEIGHT_DP there is nothing left " +
                "to press",
            visible >= MIN_VISIBLE_TAP_HEIGHT_DP,
        )
    }

    private fun assertPressable(
        control: Control,
        floor: Dp,
    ) {
        val bounds = control.node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'${control.label}' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor there is nothing to press, even though a " +
                "squeezed box still lies wholly inside the window",
            height >= floor,
        )
    }

    private fun assertNotSqueezed(
        control: Control,
        floor: Dp,
    ) {
        val bounds = control.node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'${control.label}' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $floor it is no longer a row a finger hits or a " +
                "paragraph a eye reads, but a stack of wrapped fragments",
            width >= floor,
        )
    }

    companion object {
        /**
         * Smallest pressable row height. Correct rows measure ~76 dp at 1x (`Row` with 16 dp of inset twice
         * over a 24 dp icon and a two-line text column) and ~100 dp at 2x; half the smallest of those cannot
         * redden a correct row, while a row the window squeezed toward zero still reddens it.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest strip a row may render at. Rows are `fillMaxWidth` inside the step's 16 dp padding, so
         * this sits far below any correct rendering and far above the one-word-per-line collapse the harness
         * measured at 34.5 dp elsewhere (issue 120).
         */
        private val MIN_ROW_WIDTH_DP = 96.dp

        /** Readable-width floor for the header's description paragraph. */
        private val MIN_READABLE_WIDTH_DP = 96.dp

        /**
         * How deep the band must be, and how much of a row it must show, in the short-landscape variant.
         * Measured in that window: a 20 dp band, a 76 dp row, and a pressable slice equal to the whole band.
         * 16 dp sits under both yet still reddens the collapse the finding describes — five
         * more dp of chrome anywhere in the wizard and the strip holds nothing a finger can hit.
         */
        private val MIN_VISIBLE_TAP_HEIGHT_DP = 16.dp

        /** `Arrangement.spacedBy(8.dp)` between the list's rows (`ServerSelectionStep.kt:69`). */
        private val ROW_SPACING = 8.dp

        /** The `Spacer(modifier = Modifier.height(100.dp))` that ends the list (`ServerSelectionStep.kt:94`). */
        private val SPACER_BELOW_ROWS = 100.dp

        /**
         * The tail may not be smaller than the clearance the step reserves, less the row spacing and the
         * rounding of a pixel-reported axis read back through the runner's density.
         */
        private val MIN_TAIL_BELOW_LAST_ROW = SPACER_BELOW_ROWS - ROW_SPACING - 8.dp

        /** …nor larger: whatever lies below past the reserved clearance is content nobody put there. */
        private val MAX_TAIL_BELOW_LAST_ROW = SPACER_BELOW_ROWS + ROW_SPACING + 8.dp
    }
}
