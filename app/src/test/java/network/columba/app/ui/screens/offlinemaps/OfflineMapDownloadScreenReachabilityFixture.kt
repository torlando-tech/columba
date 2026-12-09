package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.DownloadProgress
import network.columba.app.viewmodel.DownloadWizardStep
import network.columba.app.viewmodel.OfflineMapDownloadState
import network.columba.app.viewmodel.OfflineMapDownloadViewModel
import network.columba.app.viewmodel.RadiusOption
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [OfflineMapDownloadScreen] (issue 114).
 *
 * The wizard renders exactly one step at a time, and the four steps have three different
 * reachability contracts, so each is asserted as itself:
 *
 *  - **Location** — the scrolling body is a `weight(1f)` column and `Next` sits *below* it, outside
 *    the scrolling band. `Next` must lie whole inside the window unscrolled and must not be
 *    overlapped by the column it follows; the deepest row of the body, the location-set card, must
 *    still be bringable whole into the column's viewport.
 *  - **Radius** and **Confirm** — `Back`/`Next` (and `Download`) are the last children *inside* the
 *    scrolling column, so they are reachable only by scrolling, and each must land whole inside the
 *    viewport, not merely touch it.
 *  - **Downloading** — a non-scrolling centered column: a progress bar, a percent in
 *    `displaySmall`, a resource counter, and `Cancel` below them. There is nothing to scroll here,
 *    so containment in the window is the only possible contract, and the only one that breaks when
 *    text grows. The absence of a scroll container is asserted, not assumed.
 *
 * Scrolling is measured, not assumed: the column's published extent is read and `scrollToNode` runs
 * only when it is positive, because in a window where the body already fits zero extent is the honest
 * measurement — and the same four-edge containment has to hold then without scrolling, so no variant
 * can pass by never scrolling. Every action check is containment on `getUnclippedBoundsInRoot`:
 * clipped bounds report an over-tall or half-cut row as exactly the band it happens to be visible in,
 * so an action that cannot be operated whole would still satisfy containment on them. Injected swipes
 * are not used at all (see the finding `robolectric-verticalscroll-scroll-execution.md`). Because
 * `Column` measures each child against the height left in the band, an action squeezed to nothing
 * still lies wholly inside the window, so every action also carries a measured height floor.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier, and the composition is
 * wrapped in a `fillMaxSize` box carrying the reserved harness window tag, so the box the
 * containment checks measure against is *the* window the rule shows — [assertFrameIsWindow] proves
 * that box really measures the width and height the runner claims and that its bounds coincide with
 * the composition root. `ComposeUiHarness.withWindowHeightDp` is not used here: it fixes the width
 * at 640 dp, and the extra width over a real phone (411 dp) removes exactly the wrapping pressure
 * that makes a 2x-font row too tall to fit.
 *
 * The runners are `OfflineMapDownloadScreenFontScaleTest` and `OfflineMapDownloadScreenLandscapeTest`
 * — one class per file so CI's filename-based shard discovery selects them.
 */
abstract class OfflineMapDownloadScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    protected fun renderStep(
        step: DownloadWizardStep,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        val viewModel = mockk<OfflineMapDownloadViewModel>()
        every { viewModel.state } returns MutableStateFlow(stateFor(step))
        composeRule.setContent {
            MaterialTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    wrapper {
                        OfflineMapDownloadScreen(
                            onNavigateBack = {},
                            onDownloadComplete = {},
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly
     * once, must measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box that its parent coerced to a
     * different size, or a box taller than the window the rule actually shows — in which case an
     * action stranded off-screen still lies "inside the window".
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

    protected fun assertLocationStepReachable() {
        val next = primaryAction(R.string.offline_map_download_next)
        assertWithinWindow(next)
        assertContainedInWindow(next, "location step Next button (unscrolled)")
        assertOperableHeight(next, "location step Next button")

        val column = requireSingleScrollColumn("location step")
        val viewport = column.getUnclippedBoundsInRoot()
        assertTrue(
            "the location step's Next button at ${next.getUnclippedBoundsInRoot()} overlaps the " +
                "scrolling body whose viewport spans $viewport: the pinned action must sit clear of " +
                "the band it follows, or scrolled rows slide underneath it",
            next.getUnclippedBoundsInRoot().top >= viewport.bottom - CONTAINMENT_TOLERANCE_DP,
        )
        val card = resText(R.string.offline_map_download_location_set, FORMAT_LAT, FORMAT_LON)
        assertReachable(
            column,
            hasText(card, substring = false),
            composeRule.onNodeWithText(card, substring = false),
            "location-set card",
        )
    }

    protected fun assertRadiusStepReachable() {
        val column = requireSingleScrollColumn("radius step")
        val back = primaryAction(R.string.offline_map_download_back)
        assertReachable(
            column,
            hasText(resText(R.string.offline_map_download_back), substring = false),
            back,
            "radius step Back button",
        )
        assertOperableHeight(back, "radius step Back button")

        val next = primaryAction(R.string.offline_map_download_next)
        assertContainedInViewport(next, "radius step Next button")
        assertWithinWindow(next)
        assertContainedInWindow(next, "radius step Next button")
        assertOperableHeight(next, "radius step Next button")
    }

    protected fun assertConfirmStepReachable() {
        val column = requireSingleScrollColumn("confirm step")
        val download = primaryAction(R.string.offline_map_download_download_button)
        assertReachable(
            column,
            hasText(resText(R.string.offline_map_download_download_button), substring = false),
            download,
            "confirm step Download button",
        )
        assertOperableHeight(download, "confirm step Download button")
        download.assertIsEnabled()
    }

    /**
     * The readout a user has to see mid-download, whole inside this window, and the absence of a
     * scroll container — which is what makes the `Cancel` claim below all-or-nothing.
     */
    protected fun assertDownloadingStepContentWholeInWindow() {
        composeRule.onAllNodes(hasScrollAction()).assertCountEquals(0)
        listOf(
            resText(R.string.offline_map_download_status_downloading) to "downloading step status line",
            "${(PROGRESS * 100).toInt()}%" to "downloading step percent readout",
            resText(
                R.string.offline_map_download_resources_progress,
                COMPLETED_RESOURCES,
                REQUIRED_RESOURCES,
            ) to "downloading step resource counter",
        ).forEach { (text, label) ->
            val node = composeRule.onNodeWithText(text, substring = false)
            assertWithinWindow(node)
            assertContainedInWindow(node, label)
            assertNothingClipped(node, label)
        }
    }

    /**
     * The node's own height is intact: no ancestor clipped it away, and what is left is at least one
     * line of this step's smaller body style. Containment cannot catch this on its own — a box the rows
     * above have squeezed still lies wholly inside the window while showing a sliver of its text, or
     * none of it.
     */
    private fun assertNothingClipped(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = (bounds.bottom - bounds.top).value
        assertTrue(
            "'$label' measures $height dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: below ${MIN_TEXT_HEIGHT_DP.value} dp there is less than " +
                "one line of it left to read, even though the box lies wholly inside the window",
            height >= MIN_TEXT_HEIGHT_DP.value,
        )
    }

    /**
     * `Cancel` whole inside the window: with no scroll container it is either operable here or not
     * operable at all, so this is the whole contract. The 2x portrait variant asserts it; the short
     * landscape variant measures it and stops, because asserting an unreachable exit would bless the
     * bug recorded in
     * `.scratch/ui-extraction-harness/findings/offline-map-downloading-step-cancel-stranded-in-short-landscape.md`.
     */
    protected fun assertDownloadingCancelWholeInWindow() {
        val cancel = primaryAction(R.string.offline_map_download_cancel)
        assertWithinWindow(cancel)
        assertContainedInWindow(cancel, "downloading step Cancel button")
        assertOperableHeight(cancel, "downloading step Cancel button")
    }

    /**
     * At least [MIN_ACTION_HEIGHT_DP] of the action's own height, measured. Containment alone is not
     * enough: once the rows above have consumed the band, `Column` measures the next child against
     * zero remaining height, and a button squeezed that way still sits wholly inside the window — with
     * nothing of it to press. Recorded in
     * `.scratch/ui-extraction-harness/findings/offline-map-downloading-step-cancel-stranded-in-short-landscape.md`.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp}x" +
                "$windowHeightDp window: under ${MIN_ACTION_HEIGHT_DP} there is nothing to press, even " +
                "though a squeezed box still lies wholly inside the window",
            height >= MIN_ACTION_HEIGHT_DP,
        )
    }

    /**
     * The actionable node whose own `Text` is exactly this label. `hasText` also reads a node's
     * content description, so the button labelled `Cancel` and the top bar's Cancel icon would
     * otherwise be one ambiguous match; the `Text` property is defined on the button alone.
     */
    private fun primaryAction(labelId: Int): SemanticsNodeInteraction =
        composeRule.onNode(
            hasClickAction() and
                SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(AnnotatedString(resText(labelId)))),
        )

    private fun requireSingleScrollColumn(step: String): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        assertTrue(
            "expected exactly one scrolling column in the $step, found " +
                "${columns.fetchSemanticsNodes().size}: the containment checks below would not know " +
                "which viewport to measure against",
            columns.fetchSemanticsNodes().size == 1,
        )
        return columns[0]
    }

    /**
     * How far [column] reports it can scroll. Zero is a real measurement — the body fits this window —
     * not a vacuous pass, because [assertReachable] still measures the action against both boxes.
     */
    private fun scrollExtent(
        column: SemanticsNodeInteraction,
        label: String,
    ): Dp {
        val range =
            column
                .fetchSemanticsNode("$label scroll range")
                .config
                .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val published = requireNotNull(range) { "the $label has a scroll action but no scroll range" }
        return published.maxValue().dp
    }

    /**
     * Brings [target] into view — scrolling [column] only where it has extent to scroll — and then
     * requires it whole inside both the viewport and the window, so a variant cannot pass by never
     * scrolling and a stranded row cannot hide behind clipped bounds.
     */
    private fun assertReachable(
        column: SemanticsNodeInteraction,
        matcher: SemanticsMatcher,
        target: SemanticsNodeInteraction,
        label: String,
    ) {
        if (scrollExtent(column, "$label column") > 0.dp) {
            column.performScrollToNode(matcher)
        }
        assertContainedInViewport(target, label)
        assertContainedInWindow(target, label)
    }

    /**
     * The node's full measured box, wholly inside the scrolling viewport — operable whole.
     * [assertContainedInWindow] applies the same geometry to the window itself.
     */
    private fun assertContainedInViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        assertContained(node, composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot(), label, "viewport")
    }

    /**
     * The node's full measured box, wholly inside the harness window on all four edges. The shared
     * [assertWithinWindow] accepts any overlap, which is weaker (finding
     * `assert-within-window-only-requires-overlap.md`), so the strict version lives here and both run.
     */
    private fun assertContainedInWindow(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        assertContained(node, harnessWindowBounds(), label, "window")
    }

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
                "$windowWidthDp x $windowHeightDp window",
            bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * Bounds of the window [assertFrameIsWindow] just certified. The tag's constant is private in
     * `ComposeUiHarness.kt` — Phase-0-owned (§0.1) and off-limits to this task — so the reserved
     * value is restated here; if the two ever drift the lookup fails with "Expected exactly 1 node
     * with tag …" instead of silently measuring something else.
     */
    private fun harnessWindowBounds(): DpRect = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= EDGE_TOLERANCE_DP

    private fun stateFor(step: DownloadWizardStep): OfflineMapDownloadState =
        when (step) {
            DownloadWizardStep.LOCATION ->
                OfflineMapDownloadState(
                    centerLatitude = CENTER_LAT,
                    centerLongitude = CENTER_LON,
                )

            DownloadWizardStep.RADIUS -> wizardSetup(step)

            DownloadWizardStep.CONFIRM -> wizardSetup(step).copy(name = REGION_NAME)

            DownloadWizardStep.DOWNLOADING ->
                OfflineMapDownloadState(
                    step = DownloadWizardStep.DOWNLOADING,
                    downloadProgress =
                        DownloadProgress(
                            progress = PROGRESS,
                            completedResources = COMPLETED_RESOURCES,
                            requiredResources = REQUIRED_RESOURCES,
                        ),
                )
        }

    private fun wizardSetup(step: DownloadWizardStep) =
        OfflineMapDownloadState(
            step = step,
            centerLatitude = CENTER_LAT,
            centerLongitude = CENTER_LON,
            radiusOption = RadiusOption.MEDIUM,
            minZoom = 0,
            maxZoom = 14,
            estimatedTileCount = TILE_COUNT,
            estimatedSizeBytes = ESTIMATED_SIZE_BYTES,
        )

    protected fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    companion object {
        /** A location chosen in advance, so step 1's Next is enabled and its card is present. */
        private const val CENTER_LAT = 45.5122
        private const val CENTER_LON = -122.6587
        private const val FORMAT_LAT = "45.5122"
        private const val FORMAT_LON = "-122.6587"
        private const val REGION_NAME = "Portland Metro"
        private const val TILE_COUNT = 4321L
        private const val ESTIMATED_SIZE_BYTES = 25_000_000L
        private const val PROGRESS = 0.42f
        private const val COMPLETED_RESOURCES = 84L
        private const val REQUIRED_RESOURCES = 200L

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** A text button's own minimum touch target, rounded down: less than this is not pressable. */
        private val MIN_ACTION_HEIGHT_DP = 40.dp

        /** One line of this step's smaller body style at 1x font: below this the text is not showing. */
        private val MIN_TEXT_HEIGHT_DP = 16.dp

        /** Same slack for the frame check, in raw dp value form. */
        private const val EDGE_TOLERANCE_DP = 0.5f

        /** `ComposeUiHarness`'s reserved window-frame tag; see [harnessWindowBounds]. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
