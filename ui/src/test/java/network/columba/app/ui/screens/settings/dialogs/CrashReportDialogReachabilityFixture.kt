package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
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
 * The dialog is an M3 `AlertDialog` (`CrashReportDialog.kt:49-128`) rendered through the shared
 * `ScrollableAlertDialog` helper, whose text slot scrolls (a height-capped column over a plain
 * `verticalScroll` container): an icon, a title, a body of up to five rows (apology, exception, optional
 * crash message, crash time, redaction notice), and one row of two decisions — `Report Bug` (the confirm
 * button) and `Dismiss` (the dismiss button). That is the whole seam: a [CrashReport] parameter plus
 * `onDismiss` / `onReportBug`, with `SettingsScreen` holding the state (`SettingsScreen.kt:778-782`). Plan
 * §8 triage finds nothing to seed: no `hiletViewModel()` in the body, no `LocalCapabilities` read, no
 * navigation host, so the real production composable renders as itself.
 *
 * **The window model, measured on this rig.** An `AlertDialog` composes in a window of its own, sized to its
 * content and capped at the display: in the 411x891 dp portrait runner the dialog's window measures **411x432**
 * dp at font scale 1 and **411x750** dp at 2, while the app window's own compose root measures **0x0** because
 * the host composition holds nothing but the dialog call. So the screen is anchored on the resources' display
 * metrics (822x1782 px at density 2.0 = 411x891 dp), not on a host box, and the dialog's own root is the box
 * its content is laid out in. Two consequences, both pinned below:
 *
 *  - a dialog that wants more height than the display does not grow its window — the window stays capped,
 *    and the helper's capped, scrollable text slot keeps every body row reachable by scrolling. That is what
 *    [assertBodyRowsAreLaidOut] asserts: each row is scrolled into view (bounded flick loop, judged by the
 *    row's own bounds, never by movement), then re-measured, so a row scrolled below the fold or collapsed
 *    to **zero height** cannot pass here.
 *  - the shared [assertWithinWindow] resolves a dialog node's window to that node's own dialog root, so it
 *    measures the dialog's box rather than the display. It still runs (it is the plan's verb, and it catches
 *    overflow of the clipped bounds), but the claims that carry the weight are the ones in this file.
 *
 * The claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertDialogWindowFitsTheDisplay] — non-vacuity, run first: exactly two windows exist, exactly one of them
 *    carries the dialog's title, the display really measures the shape this variant's device qualifier asks for,
 *    and the dialog's window fits inside it.
 *  - [assertBodyRowsAreLaidOut] — every row is really laid out: present once, scrolled into view, wholly inside
 *    the dialog's box on four edges, tall enough to be a line of text, and — for the wrapping paragraphs —
 *    wide enough to read. `expectedCollapsedRows` is 0 in both runners: the body scrolls, so no row may be
 *    squeezed to zero height.
 *  - [assertDecisionsAreOperable] — both decisions are present exactly once as click targets, wholly inside the
 *    window, and tall enough to press: the dialog's purpose is the choice, so a collapsed or squeezed decision
 *    is the failure this harness exists to catch.
 *  - [assertNothingLiesBelowTheDecisions] — the tail contract, measured from the actions' own bottom edge to the
 *    deepest content edge of the dialog's subtree; only rounding may separate them. The subtree, not the known
 *    label list, is what a row added *under* the actions would show up in.
 *  - [exceptionRowHeight] — the measurement the font-scale runner uses to prove the text really enlarged: that
 *    row's height is scale-dependent and, being one line long, independent of the window width.
 *
 * Every geometric check is four-edge containment on unclipped bounds; the floors are measured, never guessed
 * (see each constant's doc). The helper's text slot publishes a `VerticalScrollAxisRange` under the harness,
 * so the plan's "the last content row can be scrolled to" is characterized here as scroll-to-row in
 * [assertBodyRowsAreLaidOut]: each row is brought fully inside the window, and — for the tail — nothing may
 * lie below the decisions.
 *
 * The crash-time row is rendered by `SimpleDateFormat` against the JVM's default zone
 * (`CrashReportDialog.kt:43-44`), and it is one of the measured rows, so the zone belongs to the fixture.
 *
 * The runners are `CrashReportDialogFontScaleTest` and `CrashReportDialogLandscapeTest` — one class per file so
 * CI's filename-based shard discovery selects them.
 */
abstract class CrashReportDialogReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the display this variant renders on, as its device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the display this variant renders on, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Body rows this variant's window may squeeze to zero height. Both runners expect `0`: the body is
     * scrollable, so no row may collapse — a non-zero expectation is only plausible for a window too small
     * to fit the body at all, which is exactly the failure this check exists to catch.
     */
    protected abstract val expectedCollapsedRows: Int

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
     * Raise the font scale the dialog renders at, on the resources of the running context.
     *
     * Plan §2 hands out `WithFontScale` (a `LocalDensity` override), and this dialog provably ignores it: an
     * `AlertDialog` is hosted in its own window, whose compose context republishes density from its own
     * `Resources`, so an override made at the call site is discarded before the dialog composes — measured: with
     * `WithFontScale(2f)` around the dialog its title stays exactly 32.0 dp tall, the value it has at font scale
     * 1 (finding `withfontscale-does-not-reach-dialog-windows.md`). The platform's own route — `fontScale` on the
     * context resources the dialog window inherits — does reach it, which the enlarging check in the font-scale
     * runner asserts rather than assumes: if this mechanism ever stops propagating, that check reddens instead of
     * the suite quietly characterizing a normal-size dialog.
     *
     * Robolectric builds a fresh application and activity per test, so the change cannot leak into another class.
     */
    protected fun raiseFontScale(factor: Float) {
        val res = resources()
        @Suppress("DEPRECATION")
        res.updateConfiguration(
            android.content.res.Configuration(res.configuration).apply { fontScale = factor },
            android.util.DisplayMetrics().apply {
                setTo(res.displayMetrics)
                scaledDensity = res.displayMetrics.density * factor
            },
        )
    }

    /**
     * Render the dialog once, then certify the display and the dialog's window against it.
     *
     * [wrapper] lets a runner re-wrap the dialog; the font-scale variant does not need it, because enlarging that
     * one goes through [raiseFontScale] instead of a `CompositionLocal` override (see its KDoc).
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
        assertDialogWindowFitsTheDisplay()
    }

    /**
     * Non-vacuity of the rig: two windows, one of them the dialog, the display the size the runner states, and
     * the dialog's window inside that display. Without this the numbers below could be measured in a box that is
     * nobody's screen — including the empty 0x0 root of the host window, which is the trap this rig would
     * otherwise walk straight into.
     */
    protected fun assertDialogWindowFitsTheDisplay() {
        val rootCount = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes().size
        assertTrue(
            "expected the host activity's window plus the dialog's own — 2 compose roots — found $rootCount: the " +
                "screen below is anchored on the display and the content on the dialog's root, so it has to know " +
                "which window is which",
            rootCount == 2,
        )
        val window = dialogWindowBox()
        val dialogWidth = window.right - window.left
        val dialogHeight = window.bottom - window.top
        val displayWidth = displayWidthDp()
        val displayHeight = displayHeightDp()
        assertTrue(
            "the display measures ${displayWidth.value}x${displayHeight.value}dp at density ${density()}, not the " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp this variant's device qualifier asks for: " +
                "every reachability number below would describe a different screen than the one the runner states",
            dpNear(displayWidth, windowWidthDp) && dpNear(displayHeight, windowHeightDp),
        )
        assertTrue(
            "the dialog's window measures ${dialogWidth.value}x${dialogHeight.value}dp at $window, more than the " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp display it is shown on: part of the prompt — " +
                "including, if it grows further, its decisions — cannot be on screen at all",
            dialogWidth <= windowWidthDp + CONTAINMENT_TOLERANCE_DP &&
                dialogHeight <= windowHeightDp + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The rows the dialog composes, measured: exactly one node per label, each scrolled into view and then
     * wholly inside the dialog's own window box, each tall enough to be a line of text, and the two wrapping
     * paragraphs wide enough to read.
     *
     * `expectedCollapsedRows` is stated by the runner: a row tall enough to read must never be reported at
     * zero height — that is the stranding the short-landscape window used to produce, where the body's rows
     * collapsed to `0x0` while keeping their semantics nodes. A mutation that grows the body past the
     * window reddens this on the runner with the least slack long before the dialog's window can exceed the
     * display.
     */
    protected fun assertBodyRowsAreLaidOut() {
        val window = dialogWindowBox()
        val viewport = scrollableTextSlotBox()
        val collapsed = mutableListOf<String>()
        bodyLabels().forEach { label ->
            scrollBodyRowIntoView(label)
            val box = requireSingle(hasText(label, substring = false), "'$label' row").getUnclippedBoundsInRoot()
            val height = box.bottom - box.top
            if (height < MIN_LAID_OUT_ROW_HEIGHT_DP) {
                collapsed += label.take(28)
                return@forEach
            }
            // The title row lives in the dialog's title slot, outside the scroll
            // container, and is judged against the window; every other row lives
            // inside the helper's capped text slot, so the viewport is the box it
            // must fit — the window also holds the title and the decisions, which
            // clip the slot's own edges.
            val container = if (label == titleText()) window else viewport
            assertInside(box, container, "'$label' row")
            if (paragraphLabels().contains(label)) assertReadableWidth(box, "'$label' paragraph")
        }
        assertTrue(
            "this ${windowWidthDp.value}x${windowHeightDp.value}dp window left $collapsed at zero height after " +
                "scrolling them into view; the runner expects $expectedCollapsedRows (see its KDoc — the body " +
                "is scrollable, so no row should ever be collapsed)",
            collapsed.size == expectedCollapsedRows,
        )
    }

    /**
     * Scroll [label]'s row fully inside the box it belongs to — the window for the title row (which
     * lives in the dialog's title slot, never inside the scroll container), the text slot's viewport for
     * every other row — by flicking the helper's scroll container.
     *
     * `performScrollToNode` can stop 8–12 dp short of the foot (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so the loop judges
     * progress by the row's own bounds against that box, never by movement or axis delta, and judges
     * each iteration with a bounded flick loop. Judged per row because the scroll container's offset is
     * shared: a row above the fold only becomes reachable once a later flick moves it back within the
     * viewport. No-op when the row already fits.
     */
    private fun scrollBodyRowIntoView(label: String) {
        val targetBox = if (label == titleText()) dialogWindowBox() else scrollableTextSlotBox()
        val node = requireSingle(hasText(label, substring = false), "'$label' row")

        fun box() = node.getUnclippedBoundsInRoot()

        fun fits() =
            box().top >= targetBox.top - CONTAINMENT_TOLERANCE_DP &&
                box().bottom <= targetBox.bottom + CONTAINMENT_TOLERANCE_DP

        if (fits()) return

        val container = composeRule.onNode(hasScrollAction())
        val step = SCROLL_STEP_DP * density()
        var steps = 0
        var stalled = 0
        var advanceSign = -1f
        while (steps < MAX_BODY_SCROLL_STEPS && stalled < 2 && !fits()) {
            val before = axisValue(container)
            container.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * step) }
            composeRule.waitForIdle()
            steps++
            if (axisValue(container) != before || fits()) {
                stalled = 0
            } else {
                stalled++
                // A flick pointed the wrong way moves nothing; try the other sign.
                if (!fits()) advanceSign = -advanceSign
            }
        }
    }

    /** The container's published vertical scroll axis value, or `0f` when it publishes none (title rows). */
    private fun axisValue(container: SemanticsNodeInteraction): Float =
        (container.fetchSemanticsNode("scrollable body").config[SemanticsProperties.VerticalScrollAxisRange]
            as? ScrollAxisRange)?.value()
            ?: 0f

    /**
     * Both decisions: exactly one click target each, wholly inside the dialog's window, and tall enough to press.
     * The plan's shared [assertWithinWindow] runs alongside the four-edge check, which is the strict one (it
     * accepts any overlap, so a decision half-cut by the window edge would pass it — finding
     * `assert-within-window-only-requires-overlap.md`).
     */
    protected fun assertDecisionsAreOperable() {
        decisionLabels().forEach { label ->
            val matcher = hasClickAction() and hasText(label, substring = false)
            val node = requireSingle(matcher, "$label decision")
            assertWithinWindow(node)
            val box = node.getUnclippedBoundsInRoot()
            assertInside(box, dialogWindowBox(), "$label decision")
            val height = box.bottom - box.top
            assertTrue(
                "$label measures ${height.value}dp tall at $box in this ${windowWidthDp.value}x" +
                    "${windowHeightDp.value}dp window: under ${MIN_OPERABLE_HEIGHT_DP.value}dp there is nothing " +
                    "to press, even though a decision the window squeezed still lies wholly inside it",
                height >= MIN_OPERABLE_HEIGHT_DP,
            )
        }
    }

    /**
     * The dialog's tail contract, decided semantically rather than geometrically: the two decisions are the
     * last interactive row of the dialog. Any node that publishes text or a role and extends below the
     * deepest decision edge by more than rounding is a row the dialog has grown beneath its own controls —
     * the failure this check exists to catch. The geometry version of this check is not achievable with a
     * scrollable body: the text slot is a capped scroll container whose content is hidden under its
     * viewport (`axis.maxValue() - axis.value()` of it), so the window foot cannot be a content edge. The
     * scroll container's own foot is its capped bottom, which always sits at or above the actions row, so
     * nothing may lie below the decisions at any scroll position.
     */
    protected fun assertNothingLiesBelowTheDecisions() {
        val nodes = composeRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val dialog = nodes[dialogRootIndex(nodes)]
        val deepestActionBottom =
            decisionLabels()
                .maxOf { label ->
                    requireSingle(hasClickAction() and hasText(label, substring = false), "$label decision")
                        .semanticsBottomDp()
                }
        val contentBelow =
            subtreeOf(dialog)
                .drop(1)
                .filter { it.isContent() }
                .filter { it.boundsInRoot.bottom.dp / density() > deepestActionBottom + CONTAINMENT_TOLERANCE_DP }
        assertTrue(
            "${contentBelow.size} node(s) lie below the decisions in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window — the deepest action edge is at $deepestActionBottom and the " +
                "tail contract requires no content below it (the decisions are the dialog's last row)",
            contentBelow.isEmpty(),
        )
    }

    /**
     * Measured height of the dialog's single-line exception row, for a runner to compare across font scales:
     * `Exception: NullPointerException` wraps to two lines only once the type is enlarged, so its height is
     * scale-dependent, and being one line long it is independent of the window width.
     */
    protected fun exceptionRowHeight(): Dp {
        val box = requireSingle(hasText(exceptionText(), substring = false), "exception row").getUnclippedBoundsInRoot()
        return box.bottom - box.top
    }

    /** The dialog window's own box: what its content is laid out in, and what may be clipped. */
    protected fun dialogWindowBox(): DpRect {
        val roots = composeRule.onAllNodes(isRoot())
        return roots[dialogRootIndex(roots.fetchSemanticsNodes())].getUnclippedBoundsInRoot()
    }

    /**
     * The helper's text slot: the capped, scrollable container its body rows are clipped to. This is the
     * box a body row must fit — not the whole window, which also holds the title and the decisions and
     * therefore nothing that clips at the slot's own edges.
     */
    private fun scrollableTextSlotBox(): DpRect =
        composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()

    /** The display as the running context reports it, in dp: the frame a dialog window may be capped by. */
    protected fun displayWidthDp(): Dp = resources().displayMetrics.widthPixels.dp / density()

    protected fun displayHeightDp(): Dp = resources().displayMetrics.heightPixels.dp / density()

    protected fun resText(id: Int): String = resources().getString(id)

    /** The exception row for [referenceReport]: package stripped by `CrashReportDialog.kt:47`. */
    protected fun exceptionText(): String =
        resources().getString(R.string.settings_crash_exception, referenceReport().exceptionClass.substringAfterLast('.'))

    /** The crash-time row for [referenceReport], with the zone this fixture pins to UTC. */
    protected fun timeText(): String = resources().getString(R.string.settings_crash_time, CRASHED_AT)

    /** The report every runner renders: the same one layer A's golden is recorded from. */
    protected open fun referenceReport(): CrashReport = REFERENCE_REPORT

    private fun titleText(): String = resText(R.string.settings_crash_title)

    private fun reportLabel(): String = resText(R.string.settings_crash_report_bug)

    private fun dismissLabel(): String = resText(R.string.settings_crash_dismiss)

    private fun decisionLabels(): List<String> = listOf(reportLabel(), dismissLabel())

    /** Every row the dialog can compose, top to bottom. */
    private fun bodyLabels(): List<String> =
        listOf(
            titleText(),
            resText(R.string.settings_crash_message),
            exceptionText(),
            requireNotNull(referenceReport().message),
            timeText(),
            resText(R.string.settings_crash_report_note),
        )

    /** The rows that wrap to several lines, so their width is the squeeze worth measuring. */
    private fun paragraphLabels(): Set<String> =
        setOf(resText(R.string.settings_crash_message), resText(R.string.settings_crash_report_note))

    private fun requireSingle(
        matcher: SemanticsMatcher,
        label: String,
    ): SemanticsNodeInteraction {
        val found = composeRule.onAllNodes(matcher).fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one $label in the crash dialog, found $found: the measurements below would not know " +
                "which node to hold to the window",
            found == 1,
        )
        return composeRule.onNode(matcher)
    }

    private fun assertInside(
        bounds: DpRect,
        container: DpRect,
        label: String,
    ) {
        assertTrue(
            "'$label' measures ${(bounds.bottom - bounds.top).value}dp tall and " +
                "${(bounds.right - bounds.left).value}dp wide at $bounds, which is not wholly inside the " +
                "${(container.bottom - container.top).value}x${(container.right - container.left).value}dp dialog " +
                "window in this ${windowWidthDp.value}x${windowHeightDp.value}dp runner: it cannot be read or " +
                "operated whole",
            bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The narrowest strip a wrapping paragraph may render at. Measured: the redaction notice and the apology line
     * are 363.0 dp wide in the 411 dp portrait runner (at both font scales) and 424.0 dp in the 640 dp landscape
     * one, so the floor sits at ~26% of the narrowest honest measurement — far above the one-word-per-line stack a
     * sideways squeeze produces (issue 120 measured that), far below any real layout.
     */
    private fun assertReadableWidth(
        bounds: DpRect,
        label: String,
    ) {
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below ${MIN_READABLE_TEXT_WIDTH_DP.value}dp it is no longer a " +
                "readable paragraph but a stack of wrapped fragments",
            width >= MIN_READABLE_TEXT_WIDTH_DP,
        )
    }

    /** Index of the root whose subtree carries the crash dialog's title. */
    private fun dialogRootIndex(nodes: List<SemanticsNode>): Int {
        val indexes =
            nodes.withIndex().filter { (_, node) -> subtreeOf(node).any { it.carriesText(titleText()) } }.toList()
        assertTrue(
            "expected exactly one window of ${nodes.size} to carry the crash dialog's title, found " +
                "${indexes.size}: the measurements below would not know which window is the dialog",
            indexes.size == 1,
        )
        return indexes.first().index
    }

    /** Bottom edge of a matched node in the walked subtree's coordinate space: semantics px over density. */
    private fun SemanticsNodeInteraction.semanticsBottomDp(): Dp = fetchSemanticsNode().boundsInRoot.bottom.dp / density()

    /** A node worth measuring for the tail: it publishes text (a row or a button's label) or a role. */
    private fun SemanticsNode.isContent(): Boolean =
        config.contains(SemanticsProperties.Text) || config.contains(SemanticsProperties.Role)

    private fun subtreeOf(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap { subtreeOf(it) }

    private fun SemanticsNode.carriesText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) && config[SemanticsProperties.Text].any { it.toString() == text }

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    private fun resources() = ApplicationProvider.getApplicationContext<Application>().resources

    private fun density(): Float = resources().displayMetrics.density

    companion object {
        /** Wall-clock time of [REFERENCE_REPORT] in the dialog's own `yyyy-MM-dd HH:mm:ss` format, UTC. */
        const val CRASHED_AT = "2024-01-18 15:32:15"

        val REFERENCE_REPORT =
            CrashReport(
                timestamp = 1705591935000L,
                exceptionClass = "java.lang.NullPointerException",
                message = "Attempt to invoke method on null object",
                stackTrace = "java.lang.NullPointerException\n\tat Test.method(Test.kt:42)",
                logsAtCrash = null,
            )

        /** One flick's distance, in dp of the runner's density — large enough to reveal a row per step. */
        const val SCROLL_STEP_DP = 48f

        /**
         * Cap on the per-row scroll loop: several times more than this body needs (a full window of body at
         * this size is ~10 flicks), so the loop exits on the row's own bounds and never on the cap.
         */
        const val MAX_BODY_SCROLL_STEPS = 120

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Below this a "row" is not a laid-out line of text. Measured on the unmodified dialog: single-line rows
         * are 16.0 dp tall at font scale 1 and 32.0 dp at 2, and the rows the short-landscape window cannot fit
         * measure exactly 0.0 dp — so a floor between them separates the two states with room on both sides.
         */
        val MIN_LAID_OUT_ROW_HEIGHT_DP = 8.dp

        /**
         * Measured: the `Report Bug` / `Dismiss` decisions are 40.0 dp tall at font scale 1 (`DpRect(left=283.5,
         * top=252.0, right=382.0, bottom=292.0)`, landscape runner) and 53.5 dp at 2 (`DpRect(left=29.5,
         * top=672.5, right=172.5, bottom=726.0)`, portrait runner). The floor is under half the smaller of those,
         * so it cannot redden correct code, while a decision the window squeezed toward zero reddens it.
         */
        val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** See [assertReadableWidth] for the two measured widths the floor is derived from. */
        val MIN_READABLE_TEXT_WIDTH_DP = 96.dp

    }
}
