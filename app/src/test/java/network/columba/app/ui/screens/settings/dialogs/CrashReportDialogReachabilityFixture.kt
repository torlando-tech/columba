package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.CrashReport
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [CrashReportDialog] (issue 135).
 *
 * The dialog is an M3 `AlertDialog` (`CrashReportDialog.kt:49-127`) with no scroll container of its own: an
 * icon, a title, a five-row body (apology, exception, optional crash message, crash time, redaction notice),
 * and one row of two decisions — `Report Bug` (the confirm button) and `Dismiss` (the dismiss button). That
 * is the whole seam: a [CrashReport] parameter plus `onDismiss` / `onReportBug`, with `SettingsScreen`
 * holding the state (`SettingsScreen.kt:778-782`). Nothing here needs a `ViewModel`, a capability flag or a
 * navigation host (plan §8 triage), so the dialog renders as itself.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertDialogWindowIsTheVisibleScreen] — non-vacuity, run first: the dialog composes in a window of its
 *    own, so the box the measurements below use is the *dialog's* root, not the app's. This proves the
 *    runner's device qualifier really produced the frame it claims, that the app window and the dialog
 *    window agree about its size, and therefore that "inside the window" means inside what the user sees.
 *  - [assertEveryRowAndDecisionWholeInWindow] — every row and both decisions arrive whole inside that
 *    window, and the two pressables measure tall enough to press while the redaction notice measures wide
 *    enough to read as a paragraph.
 *  - [assertNothingLiesBelowTheDecisions] — the tail contract: measured from the actions' own bottom edge,
 *    only the dialog's bottom inset may separate them from the end of the content. Containment alone would
 *    keep passing if a row appeared *under* the actions, because it only asks that a control fit where the
 *    layout happened to place it.
 *  - [assertLayoutGrewUnder] — non-vacuity of the font-scale runner: the nodes just measured really are the
 *    enlarged ones (plan §2.1 item 1: without `@GraphicsMode(NATIVE)` Robolectric measures text as 5 px/char
 *    at any size, and every claim above would characterize a 1x dialog).
 *
 * Every geometric check is four-edge containment on `getUnclippedBoundsInRoot`. The shared
 * [assertWithinWindow] runs too — it is what the plan prescribes — but it accepts any overlap, so a control
 * half-cut by the window edge would pass it (finding `assert-within-window-only-requires-overlap.md`); the
 * strict version lives here and both run. Because `Column` measures each child against the height left in
 * the window, a row squeezed to a sliver still lies wholly inside it, which is what the floors refuse.
 *
 * Scrolling is deliberately absent: an `AlertDialog` body publishes no scroll semantics action under the
 * harness (`findings/crash-reporting-optin-alertdialog-body-not-scrollable-in-harness.md`, recorded for the
 * sibling consent dialog), so "the last content row can be scrolled to" is characterized here as the
 * stronger claim the platform actually offers — the last row and both decisions are *already* inside the
 * window, whole, with nothing grown beneath them.
 *
 * The runners are `CrashReportDialogFontScaleTest` and `CrashReportDialogLandscapeTest` — one class per file
 * so CI's filename-based shard discovery selects them.
 */
abstract class CrashReportDialogReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the dialog once, then certify that its window is the screen the runner claims.
     *
     * [wrapper] lets a runner re-wrap the dialog (the font-scale variant does).
     */
    protected fun renderDialog(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme {
                wrapper {
                    CrashReportDialog(
                        crashReport = REFERENCE_REPORT,
                        onDismiss = {},
                        onReportBug = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertDialogWindowIsTheVisibleScreen()
    }

    /**
     * Non-vacuity of the whole rig: the dialog must really be hosted in a second window, and that window must
     * measure the shape this variant's qualifier asks for. Every number asserted below comes out of this
     * window's own coordinate space; if the window were something else — a box its parent coerced, or a
     * taller one that lets stranded content claim it is "inside" — the reachability claims would describe a
     * screen nobody has.
     */
    protected fun assertDialogWindowIsTheVisibleScreen() {
        val roots = composeRule.onAllNodes(isRoot())
        val found = roots.fetchSemanticsNodes().size
        assertTrue(
            "expected the dialog to add exactly one window to the host activity's, found $found roots: the " +
                "measurements below would not know which coordinate space to read",
            found == 2,
        )
        val dialogIndex = dialogRootIndex(roots)
        val dialog = roots[dialogIndex].getUnclippedBoundsInRoot()
        val host = roots[1 - dialogIndex].getUnclippedBoundsInRoot()
        assertWindowSize("dialog window", dialog)
        assertWindowSize("host window", host)
        assertTrue(
            "the dialog window $dialog and the app window $host disagree about the visible screen in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp runner, so containment measured against one " +
                "would not say anything about the other",
            dpNear(dialog.bottom - dialog.top, host.bottom - host.top) &&
                dpNear(dialog.right - dialog.left, host.right - host.left),
        )
    }

    /**
     * Every row and both decisions: present, inside the window on all four edges, and inside their own
     * floors. Ordered top-to-bottom as the dialog composes them, so a failure names the first thing that
     * went wrong rather than whichever matcher ran first.
     */
    protected fun assertEveryRowAndDecisionWholeInWindow() {
        row("title", hasText(resText(R.string.settings_crash_title), substring = false), widthFloor = null)
        row(
            "apology",
            hasText(resText(R.string.settings_crash_message), substring = false),
            widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
        )
        row("exception row", hasText(EXCEPTION_ROW), widthFloor = null)
        row("crash-time row", hasText(TIME_ROW), widthFloor = null)
        row(
            "redaction notice",
            hasText(resText(R.string.settings_crash_report_note), substring = false),
            widthFloor = MIN_READABLE_TEXT_WIDTH_DP,
        )
        decision("'Report Bug' action", REPORT_MATCHER)
        decision("'Dismiss' action", DISMISS_MATCHER)
    }

    /**
     * The dialog's tail contract, measured from the controls' own edges: after the two decisions, only the
     * surface's bottom inset may lie between them and the end of the dialog's content.
     *
     * The end of the content is read from the axis when the dialog body publishes one with a non-zero extent
     * (the visible part inside the band plus the part under the viewport, exactly as the settings-card
     * fixtures do — finding `tail-check-must-measure-from-control-edge-not-viewport.md`), and from the
     * deepest content edge of the dialog's own subtree otherwise. The second case is the one that matters
     * here, and it is why the branch is on `maxValue > 0` and not on the axis's presence: a scrolling column
     * whose content fits still publishes an axis that reports zero extent, and reading the band's foot rather
     * than the content's own end in that state counts empty window and reddens correct code (issue 130's
     * audit recorded 367.5 dp of nothing that way).
     */
    protected fun assertNothingLiesBelowTheDecisions() {
        val band = visibleBand()
        val actions = listOf(composeRule.onNode(REPORT_MATCHER), composeRule.onNode(DISMISS_MATCHER))
        val boxes = actions.map { it.getUnclippedBoundsInRoot() }
        boxes.forEachIndexed { index, box ->
            assertTrue(
                "the ${listOf("'Report Bug'", "'Dismiss'")[index]} action sits at $box, outside the " +
                    "${band.bottom} foot of this ${windowWidthDp.value}x${windowHeightDp.value}dp window: " +
                    "the user cannot reach the decision at all",
                box.bottom <= band.bottom + CONTAINMENT_TOLERANCE_DP,
            )
        }
        val deepestActionBottom = boxes.maxOf { it.bottom }

        val axis = dialogScrollAxis()
        val hiddenBelowDp =
            if (axis != null && axis.maxValue > 0f) {
                (axis.maxValue - axis.value).dp / density()
            } else {
                0.dp
            }
        val visibleBelowDp =
            if (hiddenBelowDp > 0.dp) {
                (band.bottom - deepestActionBottom).coerceAtLeast(0.dp)
            } else {
                (deepestDialogContentBottom() - deepestActionBottom).coerceAtLeast(0.dp)
            }
        val belowActionsDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "$belowActionsDp of dialog content lies below its decisions " +
                "($visibleBelowDp between the action edge at $deepestActionBottom and " +
                if (hiddenBelowDp > 0.dp) "the foot of the window, $hiddenBelowDp under the viewport)"
                else "the deepest content edge of the dialog itself) " +
                "in this ${windowWidthDp.value}x${windowHeightDp.value}dp window: at most " +
                "${MAX_TAIL_BELOW_DECISIONS.value}dp of surface inset may separate them",
            belowActionsDp <= MAX_TAIL_BELOW_DECISIONS,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the nodes the checks above measured really are the enlarged
     * ones. One `setContent` per test is all the rule gives, so both copies of the dialog are shown — one
     * through `WithFontScale(1f)`, one through [scaled] — and the two titles are told apart by position.
     * The claim is ordering, never a multiple: Android's font-scale table is non-linear and `2f` renders at
     * an effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                network.columba.app.test.WithFontScale(1f) {
                    CrashReportDialog(crashReport = REFERENCE_REPORT, onDismiss = {}, onReportBug = {})
                }
                scaled {
                    CrashReportDialog(
                        crashReport = REFERENCE_REPORT.copy(exceptionClass = "pkg.Oops"),
                        onDismiss = {},
                        onReportBug = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val titles = composeRule.onAllNodes(hasText(resText(R.string.settings_crash_title), substring = false))
        val found = titles.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly two dialogs — the unscaled one and the scaled one — to offer their title, " +
                "found $found: the comparison below could otherwise measure one node twice and call it " +
                "font scale",
            found == 2,
        )
        val boxes = (0 until found).map { titles[it].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the title measured $enlarged tall in the lower (scaled) dialog and $unscaled tall in the " +
                "unscaled one above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp window: " +
                "the reachability claims would then be characterizing a 1x dialog, not the large-font one " +
                "this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /** The window the dialog's own nodes are measured in, as its root reports it. */
    protected fun visibleBand(): DpRect = composeRule.onNodeWithTagOrRoot().getUnclippedBoundsInRoot()

    private fun row(
        label: String,
        matcher: SemanticsMatcher,
        widthFloor: Dp?,
    ) {
        val node = requireSingle(matcher, label)
        assertWholeInWindow(node, label)
        widthFloor?.let { assertReadableWidth(node, label, it) }
    }

    private fun decision(
        label: String,
        matcher: SemanticsMatcher,
    ) {
        val node = requireSingle(matcher, label)
        assertWholeInWindow(node, label)
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to press, " +
                "even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    private fun requireSingle(
        matcher: SemanticsMatcher,
        label: String,
    ): SemanticsNodeInteraction {
        val nodes = composeRule.onAllNodes(matcher)
        val found = nodes.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one $label in the dialog, found $found: the measurements below would not know " +
                "which node to hold to the window",
            found == 1,
        )
        return composeRule.onNode(matcher)
    }

    /** The node's full measured box, wholly inside the window on all four edges, plus the shared overlap check. */
    private fun assertWholeInWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        assertWithinWindow(node)
        val container = visibleBand()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' measures ${(bounds.bottom - bounds.top).value}dp tall and " +
                "${(bounds.right - bounds.left).value}dp wide at $bounds, which is not wholly inside the " +
                "${(container.bottom - container.top).value}x${(container.right - container.left).value}dp " +
                "dialog window in this ${windowWidthDp.value}x${windowHeightDp.value}dp runner: it cannot be " +
                "read or operated whole",
            bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The narrowest strip a wrapping paragraph may render at. Probed, not guessed: the redaction notice is
     * [MEASURED_NOTICE_WIDTH_DP] wide at 2x font in the 411 dp portrait runner, and a row squeezed to one
     * word per line measures in the tens (issue 120 recorded 34.5 dp), so a floor this far below the real
     * measurement still catches the collapse it exists for.
     */
    private fun assertReadableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below $floor it is no longer a readable paragraph but a " +
                "stack of wrapped fragments",
            width >= floor,
        )
    }

    /** Index of the root whose subtree carries the dialog's title. */
    private fun dialogRootIndex(roots: androidx.compose.ui.test.SemanticsNodeInteractionCollection): Int {
        val title = resText(R.string.settings_crash_title)
        val indexes =
            roots.fetchSemanticsNodes().withIndex().filter { (_, node) ->
                subtree(node).any { config -> config.contains(SemanticsProperties.Text) && config[SemanticsProperties.Text].any { it == title } }
            }.map { it.index }
        assertTrue(
            "expected exactly one window to carry the crash dialog's title, found ${indexes.size}",
            indexes.size == 1,
        )
        return indexes.first()
    }

    /** The dialog subtree's scroll axis, or null when nothing in it publishes one. */
    private fun dialogScrollAxis(): ScrollAxisRange? {
        val roots = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val dialogNodes = roots.first { node -> isDialogSubtree(node) }
        return subtreeNodes(dialogNodes)
            .mapNotNull { config -> if (config.contains(SemanticsProperties.VerticalScrollAxisRange)) config[SemanticsProperties.VerticalScrollAxisRange] else null }
            .firstOrNull()
    }

    /** Deepest bottom edge over the dialog's content, excluding the window's own root box. */
    private fun deepestDialogContentBottom(): Dp {
        val dialog = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes().first { isDialogSubtree(it) }
        return subtree(dialog).drop(1).maxOf { it.boundsInRoot.bottom }.dp / density() * density()
    }

    private fun isDialogSubtree(node: SemanticsNode): Boolean {
        val title = resText(R.string.settings_crash_title)
        return subtreeNodes(node).any { config ->
            config.contains(SemanticsProperties.Text) && config[SemanticsProperties.Text].any { it == title }
        }
    }

    private fun subtree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { subtree(it) }

    private fun subtreeNodes(node: SemanticsNode): List<androidx.compose.ui.semantics.SemanticsConfiguration> =
        subtree(node).map { it.config }

    private fun assertWindowSize(
        which: String,
        box: DpRect,
    ) {
        val width = box.right - box.left
        val height = box.bottom - box.top
        assertTrue(
            "the $which measured ${width.value}x${height.value}dp at $box, not the " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp this variant's qualifier asks for: every " +
                "reachability number below would describe a different screen",
            dpNear(width, windowWidthDp) && dpNear(height, windowHeightDp),
        )
    }

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        val REFERENCE_REPORT =
            CrashReport(
                timestamp = 1705591935000L,
                exceptionClass = "java.lang.NullPointerException",
                message = "Attempt to invoke method on null object",
                stackTrace = "java.lang.NullPointerException\n\tat Test.method(Test.kt:42)",
                logsAtCrash = null,
            )

        val EXCEPTION_ROW = Regex("^Exception: .*$")

        val TIME_ROW = Regex("^Time: .*$")

        val REPORT_MATCHER = hasClickAction() and hasText("Report Bug", substring = false)

        val DISMISS_MATCHER = hasClickAction() and hasText("Dismiss", substring = false)

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Measured in both runners: the `Report Bug` action is [MEASURED_ACTION_HEIGHT_DP] tall at 2x font
         * and the `Dismiss` action the same at 1x; a floor at half the smaller of the two cannot redden
         * correct code, while a decision the window squeezed toward zero still reddens it.
         */
        val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest strip the dialog's wrapping paragraphs may render at: ~28% of the narrowest measured
         * width ([MEASURED_NOTICE_WIDTH_DP] dp for the redaction notice at 2x in the 411 dp runner).
         */
        val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /**
         * Between the dialog's decisions and the end of its content only the `AlertDialog` surface's bottom
         * inset may lie, plus rounding: [MEASURED_TAIL_DP] dp was measured on the unmodified dialog in both
         * runners, and the bound sits just above it, far below the ~24 dp a single added row would add.
         */
        val MAX_TAIL_BELOW_DECISIONS = 32.dp
    }
}
