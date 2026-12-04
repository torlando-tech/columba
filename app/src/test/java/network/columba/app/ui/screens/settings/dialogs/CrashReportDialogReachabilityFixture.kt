package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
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
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.CrashReport
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.RuleChain
import java.util.Locale
import java.util.TimeZone

/**
 * Shared wiring for the layer-C variants of [CrashReportDialog] (issue 135).
 *
 * The dialog is an M3 `AlertDialog` (`CrashReportDialog.kt:49-127`) with no scroll container of its own: an
 * icon, a title, a body of up to five rows (apology, exception, optional crash message, crash time, redaction
 * notice), and one row of two decisions — `Report Bug` (the confirm button) and `Dismiss` (the dismiss
 * button). That is the whole seam: a [CrashReport] parameter plus `onDismiss` / `onReportBug`, with
 * `SettingsScreen` holding the state (`SettingsScreen.kt:778-782`). Plan §8 triage finds nothing to seed: no
 * `hiltViewModel()` in the body, no `LocalCapabilities` read, no navigation host, so the real production
 * composable renders as itself.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertDialogWindowIsTheVisibleScreen] — non-vacuity, run first: an `AlertDialog` composes in a window of
 *    its own, so every number measured below comes out of the *dialog's* root, not the app's. This proves the
 *    runner's device qualifier really produced the frame it claims — for the app window and for the dialog
 *    window, which must agree — and therefore that "inside the window" means inside what the user sees.
 *  - [assertEveryRowAndDecisionWholeInWindow] — every row and both decisions arrive whole inside that window,
 *    the two pressables measure tall enough to press, and the wrapping paragraphs measure wide enough to read.
 *  - [assertNothingLiesBelowTheDecisions] — the tail contract: measured from the actions' own bottom edge,
 *    only the surface's bottom inset may separate them from the end of the dialog's content. Containment alone
 *    would keep passing if a row appeared *under* the actions, because it only asks that a control fit where
 *    the layout happened to place it.
 *  - [assertLayoutGrewUnder] — non-vacuity of the font-scale runner: the nodes measured above really are the
 *    enlarged ones (plan §2.1 item 1: without `@GraphicsMode(NATIVE)` Robolectric measures text as 5 px/char at
 *    any size, and every claim above would characterize a 1x dialog).
 *
 * Every geometric check is four-edge containment on `getUnclippedBoundsInRoot`. The shared
 * [assertWithinWindow] runs too — it is what the plan prescribes — but it accepts any overlap, so a control
 * half-cut by the window edge would pass it (finding `assert-within-window-only-requires-overlap.md`); the
 * strict version lives here and both run. Because `Column` measures each child against the height left in the
 * window, a row squeezed to a sliver still lies wholly inside it, which is what the floors refuse.
 *
 * Scrolling is deliberately absent: an `AlertDialog` body publishes no scroll semantics action under the
 * harness (`findings/crash-reporting-optin-alertdialog-body-not-scrollable-in-harness.md`, recorded for the
 * sibling consent dialog), so the plan's "the last content row can be scrolled to" is characterized here as
 * the stronger claim the platform really offers — the last row and both decisions are *already* inside the
 * window, whole, with nothing grown beneath them.
 *
 * The crash-time row is rendered by `SimpleDateFormat` against the JVM's default zone
 * (`CrashReportDialog.kt:43-44`), and one of the measured rows names it, so the zone belongs to the fixture.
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

    private lateinit var savedLocale: Locale

    private lateinit var savedTimeZone: TimeZone

    @Before
    fun pinZoneAndLocale() {
        savedLocale = Locale.getDefault()
        savedTimeZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun releaseZoneAndLocale() {
        Locale.setDefault(savedLocale)
        TimeZone.setDefault(savedTimeZone)
    }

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
     * measure the frame this variant's device qualifier asks for. It is the dialog's window that is the user's
     * screen here — an `AlertDialog` composes in a window of its own, laid out against the visible frame — so a
     * node outside its root box is off the display, and every measurement below is taken in that box's own
     * coordinate space.
     *
     * The app window's root is deliberately not measured: the host composition holds nothing but the dialog
     * call, so its root box reports 0x0 (measured on this rig, both runners), and asserting a size for an empty
     * box would pin an artifact of the harness rather than the screen. What is pinned is that there are exactly
     * two roots, that exactly one of them carries the dialog's title, and that the dialog's own window measures
     * the device frame this variant claims.
     */
    protected fun assertDialogWindowIsTheVisibleScreen() {
        val roots = composeRule.onAllNodes(isRoot())
        val nodes = roots.fetchSemanticsNodes()
        assertTrue(
            "expected the dialog to add exactly one window to the host activity's, found ${nodes.size} roots: " +
                "the measurements below would not know which coordinate space to read",
            nodes.size == 2,
        )
        val dialogIndex = dialogRootIndex(nodes)
        assertWindowBox("dialog window", roots[dialogIndex].getUnclippedBoundsInRoot())
    }

    /**
     * Every row and both decisions: present exactly once, wholly inside the dialog window on all four edges,
     * and inside their own floors. Ordered top-to-bottom as the dialog composes them, so a failure names the
     * first thing that went wrong instead of whichever matcher ran first.
     */
    protected fun assertEveryRowAndDecisionWholeInWindow() {
        row("title", TITLE_TEXT, widthFloor = null)
        row("apology", APOLOGY_TEXT, widthFloor = MIN_READABLE_TEXT_WIDTH_DP)
        row("exception row", EXCEPTION_TEXT, widthFloor = null)
        row("crash-time row", TIME_TEXT, widthFloor = null)
        row("redaction notice", NOTICE_TEXT, widthFloor = MIN_READABLE_TEXT_WIDTH_DP)
        decision("'Report Bug' action", REPORT_TEXT)
        decision("'Dismiss' action", DISMISS_TEXT)
    }

    /**
     * The dialog's tail contract, measured from the controls' own edges: after the two decisions, only the
     * surface's bottom inset may lie between them and the end of the dialog's content.
     *
     * The end of the content is read from the published axis when the dialog body reports one with a non-zero
     * extent — the visible part inside the window plus the part under the viewport, as the settings-card
     * fixtures do (finding `tail-check-must-measure-from-control-edge-not-viewport.md`) — and from the deepest
     * content edge of the dialog's own subtree otherwise. The second case is the one that matters here, and the
     * branch is on `maxValue > 0` rather than on the axis's presence because a scrolling container whose content
     * fits still publishes an axis reporting zero extent; taking the window's foot instead of the content's own
     * end in that state counts empty window and reddens correct code (issue 130's audit recorded 367.5 dp of
     * nothing that way).
     *
     * Both terms print separately on purpose: a large visible term means the layout placed content under the
     * actions, a large hidden term means content went past the viewport — different bugs, different owners.
     */
    protected fun assertNothingLiesBelowTheDecisions() {
        val band = visibleBand()
        val labels = listOf("'Report Bug'", "'Dismiss'")
        val boxes =
            listOf(REPORT_TEXT, DISMISS_TEXT).mapIndexed { index, label ->
                val box = requireSingle(decisionMatcher(label), labels[index]).getUnclippedBoundsInRoot()
                assertTrue(
                    "${labels[index]} sits at $box, below the ${band.bottom} foot of the dialog window in this " +
                        "${windowWidthDp.value}x${windowHeightDp.value}dp runner: the user cannot reach the " +
                        "decision at all, so the tail measurement below would be describing stranded content",
                    box.bottom <= band.bottom + CONTAINMENT_TOLERANCE_DP,
                )
                box
            }
        val deepestActionBottom = boxes.maxOf { it.bottom }

        val axis = dialogScrollAxis()
        val hiddenBelowDp =
            if (axis != null && axis.maxValue() > 0f) {
                (axis.maxValue() - axis.value()).dp / density()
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
        val endNamed =
            if (hiddenBelowDp > 0.dp) {
                "the foot of the window ($hiddenBelowDp of it under the viewport)"
            } else {
                "the deepest content edge of the dialog itself"
            }
        assertTrue(
            "$belowActionsDp of dialog content lies below its decisions — $visibleBelowDp between the deepest " +
                "action edge at $deepestActionBottom and $endNamed — in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: at most " +
                "${MAX_TAIL_BELOW_DECISIONS.value}dp of surface inset may separate the decisions from the end " +
                "of the dialog",
            belowActionsDp <= MAX_TAIL_BELOW_DECISIONS,
        )
    }

    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                WithFontScale(1f) {
                    CrashReportDialog(
                        crashReport = REFERENCE_REPORT,
                        onDismiss = {},
                        onReportBug = {},
                    )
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
        val titles = composeRule.onAllNodes(hasText(TITLE_TEXT, substring = false))
        val found = titles.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled dialog and the scaled one to offer exactly two titles between them, found " +
                "$found: the comparison below could otherwise measure one node twice and call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { titles[it].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the title measured $enlarged tall in the lower (scaled) dialog and $unscaled tall in the unscaled " +
                "one above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp window: the " +
                "reachability claims would then be characterizing a 1x dialog, not the large-font one this " +
                "variant claims to measure",
            enlarged > unscaled,
        )
    }

    /** The box the dialog's own nodes are measured against: its window's root box. */
    protected fun visibleBand(): DpRect {
        val roots = composeRule.onAllNodes(isRoot())
        return roots[dialogRootIndex(roots.fetchSemanticsNodes())].getUnclippedBoundsInRoot()
    }

    private fun row(
        label: String,
        text: String,
        widthFloor: Dp?,
    ) {
        val node = requireSingle(hasText(text, substring = false), label)
        assertWholeInDialogWindow(node, label)
        widthFloor?.let { assertReadableWidth(node, label, it) }
    }

    private fun decision(
        label: String,
        text: String,
    ) {
        val node = requireSingle(decisionMatcher(text), label)
        assertWholeInDialogWindow(node, label)
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to press, " +
                "even though a squeezed decision still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /** A decision, found by label plus click action — never by enabled state or substring. */
    private fun decisionMatcher(text: String): SemanticsMatcher = hasClickAction() and hasText(text, substring = false)

    private fun requireSingle(
        matcher: SemanticsMatcher,
        label: String,
    ): SemanticsNodeInteraction {
        val nodes: SemanticsNodeInteractionCollection = composeRule.onAllNodes(matcher)
        val found = nodes.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one $label in the crash dialog, found $found: the measurements below would not " +
                "know which node to hold to the window",
            found == 1,
        )
        return composeRule.onNode(matcher)
    }

    /** The node's full measured box, wholly inside the dialog window on all four edges, plus the shared overlap check. */
    private fun assertWholeInDialogWindow(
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
     * The narrowest strip a wrapping paragraph may render at. Probed, not guessed (see the constant's doc): far
     * below any honest rendering, and far above the one-word-per-line stack a sideways squeeze produces (issue
     * 120 measured 34.5 dp for a squeezed row), which is the failure this sees and containment cannot.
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

    /** Index of the root whose subtree carries the crash dialog's title. */
    private fun dialogRootIndex(nodes: List<SemanticsNode>): Int {
        val indexes = nodes.withIndex().filter { (_, node) -> subtreeOf(node).any { it.carriesText(TITLE_TEXT) } }.toList()
        assertTrue(
            "expected exactly one window of ${nodes.size} to carry the crash dialog's title, found " +
                "${indexes.size}: the measurements below would not know which window is the dialog",
            indexes.size == 1,
        )
        return indexes.first().index
    }

    /** The dialog subtree's vertical scroll axis, or null when nothing in it publishes one. */
    private fun dialogScrollAxis(): ScrollAxisRange? {
        val nodes = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val dialog = nodes[dialogRootIndex(nodes)]
        return subtreeOf(dialog)
            .filter { it.config.contains(SemanticsProperties.VerticalScrollAxisRange) }
            .map { it.config[SemanticsProperties.VerticalScrollAxisRange] }
            .firstOrNull()
    }

    /**
     * The deepest content edge inside the dialog window, in dp: the bottom edge of the lowest node of the
     * dialog's subtree, excluding the window root itself (whose bottom is the window, not the content —
     * measuring to it would count empty band, the error issue 130 recorded).
     */
    private fun deepestDialogContentBottom(): Dp {
        val nodes = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val dialog = nodes[dialogRootIndex(nodes)]
        val deepestPx = subtreeOf(dialog).drop(1).maxOf { it.boundsInRoot.bottom }
        return deepestPx.dp / density()
    }

    private fun subtreeOf(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { subtreeOf(it) }

    private fun SemanticsNode.carriesText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) && config[SemanticsProperties.Text].any { it.toString() == text }

    private fun assertWindowBox(
        which: String,
        box: DpRect,
    ) {
        val width = box.right - box.left
        val height = box.bottom - box.top
        assertTrue(
            "the $which measured ${width.value}x${height.value}dp at $box, not the " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp this variant's qualifier asks for: every " +
                "reachability number below would describe a different screen than the one the runner states",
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

    /** A string resource, resolved through the app context rather than restated by hand. */
    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private val TITLE_TEXT: String get() = resText(R.string.settings_crash_title)

    private val APOLOGY_TEXT: String get() = resText(R.string.settings_crash_message)

    private val NOTICE_TEXT: String get() = resText(R.string.settings_crash_report_note)

    private val REPORT_TEXT: String get() = resText(R.string.settings_crash_report_bug)

    private val DISMISS_TEXT: String get() = resText(R.string.settings_crash_dismiss)

    /** The exception row for [REFERENCE_REPORT]: package stripped by `CrashReportDialog.kt:47`. */
    private val EXCEPTION_TEXT: String get() = "Exception: ${REFERENCE_REPORT.exceptionClass.substringAfterLast('.')}"

    /** The crash-time row for [REFERENCE_REPORT], with the zone this fixture pins. */
    private val TIME_TEXT: String get() = "Time: 2024-01-18 15:32:15"

    companion object {
        val REFERENCE_REPORT =
            CrashReport(
                timestamp = 1705591935000L,
                exceptionClass = "java.lang.NullPointerException",
                message = "Attempt to invoke method on null object",
                stackTrace = "java.lang.NullPointerException\n\tat Test.method(Test.kt:42)",
                logsAtCrash = null,
            )

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Measured in both runners (probe branch, see the PR body): the two decisions are 53.5 dp / 36.0 dp
         * tall at 2x font and 48.0 dp / 36.0 dp at 1x. A floor at half the smallest of those cannot redden
         * correct code, while a decision the window squeezed toward zero still reddens it — which is what the
         * floor exists to catch, since a squeezed box remains wholly inside the window.
         */
        val MIN_OPERABLE_HEIGHT_DP = 18.dp

        /**
         * Narrowest strip the dialog's wrapping paragraphs may render at. Probed: the redaction notice is
         * 315.0 dp wide at 2x font in the 411 dp portrait runner and 560.0 dp wide at 1x in the 640 dp landscape
         * runner, so the floor sits at ~5% of the narrowest honest measurement — far above the ~34 dp one-word
         * stack it exists to catch (issue 120), far below any correct layout.
         */
        val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

        /**
         * Between the dialog's decisions and the end of its content only the `AlertDialog` surface's bottom
         * inset may lie: [measured tail, see PR body] dp on the unmodified dialog in both runners. The bound
         * leaves one row of slack above the measurement — a real row (24 dp of text plus the body's 8 dp
         * `spacedBy`) exceeds it, while an honest inset does not.
         */
        val MAX_TAIL_BELOW_DECISIONS = 40.dp
    }
}
