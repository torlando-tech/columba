package network.columba.app.ui.screens.offlinemaps

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.OfflineMapRegion
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.viewmodel.OfflineMapsState
import network.columba.app.viewmodel.OfflineMapsViewModel
import network.columba.app.viewmodel.UpdateCheckResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [OfflineMapsScreen] (issue 115).
 *
 * The screen is chrome plus one `LazyColumn`: a top bar (back action, import action), a download
 * FAB pinned by the `Scaffold`, and a scrolling body holding the storage-summary card, one card per
 * region and an 80dp tail spacer (`OfflineMapsScreen.kt:184-229`). Two contracts are worth pinning,
 * and they fail differently: the chrome must survive in the window whatever the list does, and each
 * region's own actions — make-default, `Update Now`, `Delete` — must be bringable wholly into the
 * window, because in a lazy list a card taller than the leftover band is not squeezed to nothing (as
 * in a bounded `Column`), it simply never shows the part below the fold.
 *
 * **The window is the visible host window, not a `requiredSize` frame.** The shared
 * [network.columba.app.test.withWindowHeightDp] builds a `requiredSize` box which a host viewport of
 * a different shape centres by overflowing it symmetrically (plan §2.1 note 3), so containment
 * against such a frame certifies content the user cannot see. [visibleWindow] tags `fillMaxSize()`
 * instead — exactly the host window the class' screen qualifier produced — and [assertFrameIs] checks
 * three things before any content assertion runs: the width is what the runner claims, the height
 * lies inside the range that makes the runner's shape claim true (tall phone vs short landscape), and
 * the tagged frame's rectangle really is the composition root's. Measured here under
 * `w411dp-h891dp-xhdpi` the visible window is 411x835dp (the difference from the qualifier is the
 * system-bar band) and under `w640dp-h320dp-xhdpi` it is 640x272dp.
 *
 * Scrolling is pinned rather than waved at. [assertExactlyOneScrollingList] fails if the body is not
 * a single scrolling list; [assertListOverflowsWindow] fails when the published
 * `VerticalScrollAxisRange` says the six cards fit the window — the state in which every scroll
 * assertion below would pass without ever scrolling; [assertScrolledToTheTail] requires the last card
 * to end the content rather than float a screenful above newly appended rows. Each action is then
 * required by [assertWholeInWindow] to lie wholly inside both the window and the composition root, at
 * its full measured size (unclipped bounds) and with a height floor: the shared `assertWithinWindow`
 * accepts any overlap, which a row clipped at the window edge satisfies (finding
 * `assert-within-window-only-requires-overlap.md`), and `ComposeUiHarness.kt` is Phase-0-owned (§0.1),
 * so the strict version lives here.
 *
 * The runners live in `OfflineMapsScreenFontScaleTest` / `OfflineMapsScreenLandscapeTest` — one class
 * per file so CI's filename-based test-shard discovery selects them.
 */
abstract class OfflineMapsScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * Renders the screen at [scale] inside the window the class' qualifier describes, then verifies
     * that window before asserting anything about content: [windowWidthDp] wide, its height inside
     * `[minVisibleHeightDp, maxVisibleHeightDp]`, and the same rectangle as the composition root — so
     * the containment assertions below cannot be measuring an off-screen frame.
     */
    protected fun renderInWindow(
        windowWidthDp: Int,
        minVisibleHeightDp: Float,
        maxVisibleHeightDp: Float,
        scale: Float,
    ) {
        val viewModel = mockk<OfflineMapsViewModel>()
        every { viewModel.state } returns MutableStateFlow(LIST_STATE)
        composeRule.setContent {
            MaterialTheme {
                visibleWindow(windowWidthDp) {
                    WithFontScale(scale) {
                        OfflineMapsScreen(
                            onNavigateBack = {},
                            onNavigateToDownload = {},
                            onNavigateToUpdate = {},
                            viewModel = viewModel,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIs(windowWidthDp, minVisibleHeightDp, maxVisibleHeightDp)
    }

    /**
     * The window under test: `fillMaxSize()`, i.e. the whole visible host window the class' screen
     * qualifier produced, tagged so the assertions can name it. [LocalConfiguration] is republished
     * with [widthDp] so a component that reads the configuration agrees with the rectangle being
     * measured; its height is already the device's, because this *is* the device window.
     */
    @Composable
    private fun visibleWindow(
        widthDp: Int,
        content: @Composable () -> Unit,
    ) {
        val windowConfiguration =
            Configuration(LocalConfiguration.current).apply { screenWidthDp = widthDp }
        Box(modifier = Modifier.fillMaxSize().testTag(VISIBLE_WINDOW_TAG)) {
            CompositionLocalProvider(LocalConfiguration provides windowConfiguration, content = content)
        }
    }

    /**
     * The window established really is this wide, tall enough to be the shape claimed, and equal to
     * the composition root — so the containment assertions below cannot be measuring an off-screen
     * frame, and the harness helper's 640dp width cannot silently stand in for a 411dp phone.
     */
    private fun assertFrameIs(
        windowWidthDp: Int,
        minVisibleHeightDp: Float,
        maxVisibleHeightDp: Float,
    ) {
        val frame = frameBounds()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val width = (frame.right - frame.left).value
        val height = (frame.bottom - frame.top).value
        assertTrue(
            "the window frame measures ${width}x${height}dp, not ${windowWidthDp}dp wide — the " +
                "containment assertions below would be measuring some other frame",
            width in (windowWidthDp - FRAME_TOLERANCE_DP.value)..(windowWidthDp + FRAME_TOLERANCE_DP.value),
        )
        assertTrue(
            "the window frame measures ${width}x${height}dp; this runner characterizes a window " +
                "between ${minVisibleHeightDp}dp and ${maxVisibleHeightDp}dp tall",
            height in minVisibleHeightDp..maxVisibleHeightDp,
        )
        assertTrue(
            "the tagged frame $frame is not the visible host window $root — content inside the frame " +
                "but outside the root is not on the display, so containment would certify a fiction",
            frame.left >= root.left - CONTAINMENT_TOLERANCE_DP &&
                frame.top >= root.top - CONTAINMENT_TOLERANCE_DP &&
                frame.right <= root.right + CONTAINMENT_TOLERANCE_DP &&
                frame.bottom <= root.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /** The screen chrome: top-bar back and import actions, and the download FAB. */
    protected fun assertChromeWholeInWindow() {
        assertWholeInWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.back)),
            "top-bar back action",
            ICON_BUTTON_MIN_HEIGHT_DP,
        )
        assertWholeInWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.offline_maps_import_content_description)),
            "top-bar import action",
            ICON_BUTTON_MIN_HEIGHT_DP,
        )
        assertFabWholeInWindow()
    }

    /** The FAB is this screen's primary action; pinned by the Scaffold, scrolling must not move it out. */
    protected fun assertFabWholeInWindow() {
        assertWholeInWindow(
            composeRule.onNodeWithContentDescription(resText(R.string.offline_maps_download_new_region_content_description)),
            "download FAB",
            FAB_MIN_HEIGHT_DP,
        )
    }

    /** The body really is one list, so the scroll assertions below act on it and not on some other node. */
    protected fun assertExactlyOneScrollingList() {
        assertEquals(
            "expected exactly one scrolling list in the offline-maps screen",
            1,
            composeRule.onAllNodes(hasScrollAction()).fetchSemanticsNodes().size,
        )
    }

    /**
     * The list really overflows this window: the published vertical axis has range, so the
     * reachability assertions below look past a fold rather than at content that happens to fit.
     * Removing the body's scrolling drops this node and fails here first.
     */
    protected fun assertListOverflowsWindow() {
        val range = scrollRange()
        assertTrue(
            "the region list reports maxValue=${range?.maxValue()} in the ${frameLabel()} — six region " +
                "cards plus the storage summary must overflow it, so the reachability assertions that " +
                "follow would not detect a stranded tail",
            range != null && range.maxValue() > 0f,
        )
    }

    /** Scrolls the last region card into view inside the list. */
    protected fun scrollToListTail() {
        composeRule
            .onNode(hasScrollAction())
            .performScrollToNode(hasText(TAIL_REGION.name, substring = false))
        composeRule.waitForIdle()
    }

    /**
     * Each action of the last card — its name, make-default, `Update Now`, delete — is brought wholly
     * into the window and asserted there with its height floor. Each gets its own scroll: in a window
     * as short as the landscape one a completed card is taller than the leftover band, so the star and
     * the update row are never on the display at once even though each is individually operable. That
     * is the contract a lazy list has to keep, and the one an extraction that squeezed or clipped rows
     * would break.
     */
    protected fun assertTailActionsReachableByScrolling() {
        scrollToNodeAndAssertWholeInWindow(
            hasText(TAIL_REGION.name, substring = false),
            "name of the last region",
            TAIL_LABEL_MIN_HEIGHT_DP,
        )
        scrollToNodeAndAssertWholeInWindow(
            hasContentDescription(resText(R.string.offline_map_set_default)),
            "'make default' action of the last region",
            ICON_BUTTON_MIN_HEIGHT_DP,
        )
        scrollToNodeAndAssertWholeInWindow(
            hasText(resText(R.string.offline_maps_update_now), substring = false),
            "'update now' action of the last region",
            UPDATE_BUTTON_MIN_HEIGHT_DP,
        )
        // this card's own delete: it shares the last card's semantics parent with that region name, and
        // no other card's delete does
        scrollToNodeAndAssertWholeInWindow(
            hasAnySibling(hasText(TAIL_REGION.name, substring = false)) and
                hasContentDescription(resText(R.string.delete)),
            "delete action of the last region",
            ICON_BUTTON_MIN_HEIGHT_DP,
        )
    }

    /**
     * Scrolls until [matcher]'s node lies wholly inside the window, then asserts it.
     *
     * One [performScrollToNode] call is not "scrolled to the node". Measured against unmodified
     * production it stopped with the tail card's `Update Now` 12dp below the padded foot of the
     * 411x835 window at 2x type, and with its `Set as default` action 8dp below the foot of the
     * 640x272 window: the lazy list reveals the item and stops. [scrollUntilInsideWindow] then does
     * what the user's next flick does, and the assertion afterwards is the same containment plus height
     * floor as everywhere else — so a control that no scroll position can bring wholly into the window
     * still fails, and reports where it ended up.
     */
    private fun scrollToNodeAndAssertWholeInWindow(
        matcher: SemanticsMatcher,
        label: String,
        minHeightDp: Float,
    ) {
        val list = composeRule.onNode(hasScrollAction())
        val node = composeRule.onNode(matcher)
        list.performScrollToNode(matcher)
        composeRule.waitForIdle()
        scrollUntilInsideWindow(list, node)
        assertWholeInWindow(node, label, minHeightDp)
        assertInsideListViewport(node, label)
    }

    /**
     * A scrolled control must lie inside [reachableBand], not merely inside the window: the part of a
     * card row that slips behind the list's top edge is neither readable nor pressable, and the window
     * alone cannot see that.
     */
    private fun assertInsideListViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val band = reachableBand()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "'$label' at $bounds is not wholly inside the region list's own box $band — the window is " +
                "bigger than the band the list can show, and what passes behind its top edge is not on " +
                "the display",
            contains(band, bounds),
        )
    }

    /**
     * The last action ends the scrollable content: after scrolling to it the offset sits within one
     * viewport of the maximum. Without this, appending a screenful of rows below the last card — or
     * leaving it a screenful above them — would still pass the containment assertions above while the
     * user's "last thing on the screen" is something else entirely.
     */
    protected fun assertScrolledToTheTail() {
        val viewport = composeRule.onNode(hasScrollAction()).fetchSemanticsNode("region list viewport")
        val range = viewport.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
        val offset = range?.value()
        val max = range?.maxValue()
        val viewportHeight = viewport.boundsInRoot.height
        assertTrue(
            "after scrolling to the last region the list reports offset=$offset of max=$max with a " +
                "${viewportHeight}px viewport; the card must sit within one screenful of the end of " +
                "the list, otherwise the in-window assertion above is not looking at the tail",
            max != null && max > 0f && offset != null && max - offset <= viewportHeight,
        )
    }

    /** The node's full box wholly inside the window and the composition root, and tall enough to press. */
    protected fun assertWholeInWindow(
        node: SemanticsNodeInteraction,
        label: String,
        minHeightDp: Float,
    ) {
        assertWithinWindow(node)
        val bounds = node.getUnclippedBoundsInRoot()
        val frame = frameBounds()
        val root = composeRule.onRoot().getUnclippedBoundsInRoot()
        val height = (bounds.bottom - bounds.top).value
        assertTrue(
            "'$label' measures ${height}dp tall at $bounds; it needs at least ${minHeightDp}dp to be " +
                "readable and pressable at all",
            height >= minHeightDp,
        )
        assertTrue(
            "'$label' at $bounds is not wholly inside the ${frameLabel()} $frame — it is either still " +
                "scrolled out of reach or clipped by the window edge",
            contains(frame, bounds),
        )
        assertTrue(
            "'$label' at $bounds is not wholly inside the visible host window $root — inside the frame " +
                "is not enough, the part off the display is unreachable either way",
            contains(root, bounds),
        )
    }

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /** True when [outer] wholly encloses [inner], allowing [CONTAINMENT_TOLERANCE_DP] per edge. */
    private fun contains(
        outer: DpRect,
        inner: DpRect,
    ): Boolean =
        inner.left >= outer.left - CONTAINMENT_TOLERANCE_DP &&
            inner.top >= outer.top - CONTAINMENT_TOLERANCE_DP &&
            inner.right <= outer.right + CONTAINMENT_TOLERANCE_DP &&
            inner.bottom <= outer.bottom + CONTAINMENT_TOLERANCE_DP

    private fun scrollRange() =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("region list scroller")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)

    private fun frameLabel(): String {
        val frame = frameBounds()
        return "${(frame.right - frame.left).value}x${(frame.bottom - frame.top).value}dp window"
    }

    private fun frameBounds() = composeRule.onNodeWithTag(VISIBLE_WINDOW_TAG).getUnclippedBoundsInRoot()

    /**
     * The band list content can actually rest in: the tagged window narrowed to the list's own box.
     * The window is taller than what the user can read of a scrolled row — the list begins under the
     * top bar and content slides out behind it — so checking against the window alone would let a
     * control sit half-hidden under that bar and still pass.
     */
    private fun reachableBand(): DpRect {
        val window = frameBounds()
        val list = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, list.left),
            top = maxOf(window.top, list.top),
            right = minOf(window.right, list.right),
            bottom = minOf(window.bottom, list.bottom),
        )
    }

    /** The list's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? = scrollRange()?.value()

    /**
     * `+1` when a positive `ScrollBy` delta advances the list toward its end, `-1` when this version
     * reads the delta as the gesture instead (whose positive direction moves content back). Calibrated
     * on the first flick that moves the axis rather than assumed: a layer-C failure must mean "this
     * layout strands a control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    /**
     * Flicks [list] until [node]'s box lies wholly inside [reachableBand] — the list's own box within
     * the tagged window, not the window itself: at most [MAX_SCROLL_STEPS] steps of [SCROLL_STEP_PX],
     * each in the direction the measurement says is short, and early once the axis stops moving, which
     * means that end of the list is reached.
     */
    private fun scrollUntilInsideWindow(
        list: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS) {
            val frame = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            if (contains(frame, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > frame.bottom) 1f else -1f
            val before = scrollOffset() ?: 0f
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * SCROLL_STEP_PX) }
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

    companion object {
        /** The tagged visible host window; no test content may reuse it. */
        private const val VISIBLE_WINDOW_TAG = "columba-ui-harness-window-visible"

        /** Slack for the px→dp rounding of two independently computed edges. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Slack for the frame's own rounding when checking the window size. */
        private val FRAME_TOLERANCE_DP = 1.dp

        /** One flick's distance, in px: 48dp at the xhdpi density both layer-C runners pin. */
        private const val SCROLL_STEP_PX = 96f

        /** Ceiling on flicks per control; the loop also stops when the axis stops moving. */
        private const val MAX_SCROLL_STEPS = 40

        /** An `IconButton`'s touch target is 48dp; a clipped one measures a fraction of it. */
        private const val ICON_BUTTON_MIN_HEIGHT_DP = 40f

        /** The Material FAB is 56dp; it must never be squeezed by a taller list. */
        private const val FAB_MIN_HEIGHT_DP = 48f

        /** `Update Now` is `Modifier.height(28.dp)`, honoured here because the card sits in a scrolling list. */
        private const val UPDATE_BUTTON_MIN_HEIGHT_DP = 24f

        /** The region name is one line of `titleMedium`; a squeezed row measures near nothing. */
        private const val TAIL_LABEL_MIN_HEIGHT_DP = 16f

        private val BASE_REGION: OfflineMapRegion =
            OfflineMapRegion(
                id = 1L,
                name = "Cascade Range",
                centerLatitude = 44.0547,
                centerLongitude = -121.4589,
                radiusKm = 25,
                minZoom = 5,
                maxZoom = 13,
                status = OfflineMapRegion.Status.COMPLETE,
                mbtilesPath = null,
                tileCount = 4210,
                // 150 MB
                sizeBytes = 150L * 1024 * 1024L,
                downloadProgress = 1f,
                errorMessage = null,
                createdAt = 1730000000000L,
                completedAt = null,
                source = OfflineMapRegion.Source.HTTP,
                tileVersion = "20251103_000000_pt",
                maplibreRegionId = 11L,
                localStylePath = null,
                isDefault = true,
            )

        private val DOWNLOADING_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 2L,
                name = "Deschutes Basin",
                status = OfflineMapRegion.Status.DOWNLOADING,
                // 80 MB
                sizeBytes = 80L * 1024 * 1024L,
                downloadProgress = 0.4f,
                tileCount = 812,
                tileVersion = null,
                maplibreRegionId = 22L,
                isDefault = false,
            )

        private val ERROR_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 3L,
                name = "Goose Lake Plain",
                status = OfflineMapRegion.Status.ERROR,
                // 120 MB
                sizeBytes = 120L * 1024 * 1024L,
                errorMessage = "Tile server timeout",
                tileVersion = null,
                maplibreRegionId = 33L,
                isDefault = false,
            )

        private val PENDING_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 4L,
                name = "Klamath Basin",
                status = OfflineMapRegion.Status.PENDING,
                sizeBytes = 0L,
                downloadProgress = 0f,
                tileCount = 0,
                tileVersion = null,
                maplibreRegionId = 44L,
                isDefault = false,
            )

        /** The deepest card: completed, not default, an update waiting — three actions in its row. */
        val TAIL_REGION: OfflineMapRegion =
            BASE_REGION.copy(
                id = 6L,
                name = "Malheur National Forest",
                // 64 MB
                sizeBytes = 64L * 1024 * 1024L,
                tileVersion = "20260107_001001_pt",
                maplibreRegionId = 66L,
                isDefault = false,
            )

        val LIST_STATE: OfflineMapsState =
            OfflineMapsState(
                regions =
                    listOf(
                        BASE_REGION,
                        DOWNLOADING_REGION,
                        ERROR_REGION,
                        PENDING_REGION,
                        DOWNLOADING_REGION.copy(
                            id = 5L,
                            name = "Lower Klamath Marsh",
                            downloadProgress = 0.05f,
                            tileCount = 60,
                        ),
                        TAIL_REGION,
                    ),
                // 350 MB
                totalStorageBytes = 350L * 1024 * 1024L,
                isLoading = false,
                updateCheckResults =
                    mapOf(
                        TAIL_REGION.id to
                            UpdateCheckResult(
                                regionId = TAIL_REGION.id,
                                currentVersion = TAIL_REGION.tileVersion,
                                latestVersion = "20260210_000000_pt",
                                isChecking = false,
                            ),
                    ),
            )
    }
}
