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
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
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
 * assertion below would pass without ever scrolling; [assertLastRegionRestsAtTheScrollEnd] drives the
 * list to the end of its own scroll and bounds, from the deepest control of the last card, how much
 * content lies under it there — [scrollListToEnd] is why a lazy list's axis remainder cannot carry
 * that claim. Each action is then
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
     * How far this variant's window may separate the deepest control of the last region card from the
     * foot of the list's band at the end of the scroll: what [assertLastRegionRestsAtTheScrollEnd]
     * measures there on unmutated code — 126.0dp at 2x type in the phone window, 124.0dp in the short
     * landscape one — plus 8dp of slack. That measurement is not zero on this host and cannot be: the
     * list's own tail furniture sits under the last card and scrolls with it — the 80dp `Spacer` that
     * keeps the card clear of the download FAB (`OfflineMapsScreen.kt:225-228`), the 12dp `spacedBy`
     * gap above it, 16dp of `contentPadding`, and the 16-18dp from the deepest control's bottom edge to
     * the card's own edge, which together are the measured numbers — so the bound is that furniture plus
     * slack rather than the one-step distance the two hosts of this batch without tail furniture reach.
     * Each variant declares its own number, the way the merged settings-card fixtures do, so a change
     * in one window stays that variant's measurement.
     */
    protected abstract val maxTailBelowLastCardDp: Dp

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
        for (control in tailControls()) {
            scrollToNodeAndAssertWholeInWindow(control.matcher, control.label, control.minHeightDp)
        }
    }

    /** One control of the last region card, with the height floor it must clear. */
    private data class TailControl(
        val matcher: SemanticsMatcher,
        val label: String,
        val minHeightDp: Float,
    )

    /**
     * The last card's controls, in one list, because both of this fixture's scroll contracts address
     * them: [assertTailActionsReachableByScrolling] brings each wholly into the window, and
     * [assertLastRegionRestsAtTheScrollEnd] bounds the content under the DEEPEST of them. A control
     * added to one contract but not the other would silently move that deepest edge and widen the tail
     * bound without anyone choosing to, so they read the same list.
     */
    private fun tailControls(): List<TailControl> =
        listOf(
            TailControl(
                matcher = hasText(TAIL_REGION.name, substring = false),
                label = "name of the last region",
                minHeightDp = TAIL_LABEL_MIN_HEIGHT_DP,
            ),
            TailControl(
                matcher = hasContentDescription(resText(R.string.offline_map_set_default)),
                label = "'make default' action of the last region",
                minHeightDp = ICON_BUTTON_MIN_HEIGHT_DP,
            ),
            TailControl(
                matcher = hasText(resText(R.string.offline_maps_update_now), substring = false),
                label = "'update now' action of the last region",
                minHeightDp = UPDATE_BUTTON_MIN_HEIGHT_DP,
            ),
            // this card's own delete: it shares the last card's semantics parent with that region name, and
            // no other card's delete does
            TailControl(
                matcher =
                    hasAnySibling(hasText(TAIL_REGION.name, substring = false)) and
                        hasContentDescription(resText(R.string.delete)),
                label = "delete action of the last region",
                minHeightDp = ICON_BUTTON_MIN_HEIGHT_DP,
            ),
        )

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
     * The last card really ends the list, measured at the END of the scroll: [scrollListToEnd] flicks
     * until the axis stops moving, the axis must then report that end, and the distance from the deepest
     * of the last card's controls to the foot of [reachableBand] is bounded by [maxTailBelowLastCardDp].
     *
     * Why this host cannot use the two-term sum the merged settings-card fixtures use, `band.bottom −
     * control.bottom` plus the axis remainder `maxValue − value`: this host is a `LazyColumn`, and a
     * lazy list's `maxValue` is EXTRAPOLATED from the item heights it has measured so far, so
     * `maxValue − value` is a prediction about content nobody has laid out rather than a distance a
     * layout produced — the 115 lesson, recorded for this very screen in
     * `findings/offline-map-region-card-taller-than-short-landscape-band.md`. Adding it to a measured dp
     * term makes the sum's meaning depend on which items the reveal happened to compose, and it goes to
     * zero exactly when the reveal clamps at the end of the range, which the 130 datum shows is blind to
     * content of any size. At the end of a scroll every item under the control has been measured and the
     * axis has clamped, so the sum degenerates to its measured term alone — which is the contract here,
     * plus the axis assertion that proves the measurement was taken at that end.
     *
     * What this replaces is `maxValue − value <= viewportHeight` (issue 148, sweep Group B): one
     * screenful — most of a 272dp landscape window, and more than six region cards' worth of slack in
     * the phone one — on the distance between the last card and whatever was appended below it.
     */
    protected fun assertLastRegionRestsAtTheScrollEnd() {
        val (value, max) = scrollListToEnd()
        val band = reachableBand()
        val deepest = deepestTailControlBottom()
        val belowCardDp = band.bottom - deepest
        assertTrue(
            "at the end of the scroll (axis $value of $max px) the last region's deepest control ends at " +
                "y=${deepest.value} while the region list's band ends at y=${band.bottom.value}: " +
                "${belowCardDp.value}dp of list content lies below it, where at most " +
                "$maxTailBelowLastCardDp — this list's 80dp FAB-clearance spacer, its row gap and its " +
                "16dp content padding, plus slack — may sit under the last card. Another region or a " +
                "footer row is what the old one-screenful bound hid there.",
            belowCardDp <= maxTailBelowLastCardDp,
        )
    }

    /** The bottom edge of whichever of the last card's controls lies deepest, in dp from the root's top. */
    private fun deepestTailControlBottom(): Dp = tailControls().maxOf { composeRule.onNode(it.matcher).getUnclippedBoundsInRoot().bottom }

    /**
     * Flick the list to the end of its content and return its published axis as `(value, maxValue)` in
     * px. The end is recognised the only way compose-ui-test 1.11.2 allows — the axis refusing to move —
     * because `performScrollToNode` stops as soon as the target item is revealed and the remainder it
     * leaves is exactly what the old viewport-form bound measured (finding
     * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). The axis is returned
     * rather than ignored, because a tail claim measured before the scroll finished is no tail claim.
     *
     * The loop checks for the end before it flicks and learns the delta's sign as it goes rather than
     * probing both ways first: it can start at the end of the reveal, where a forward flick answers `0`
     * — indistinguishable from a wrong sign at that position — so only a flick that moves the axis the
     * wrong way is taken as evidence to flip [advanceSign]. A loop that ends short of `maxValue` fails on
     * the gate below instead of reporting a mid-content position as the end of the list.
     */
    private fun scrollListToEnd(): Pair<Float, Float> {
        val list = composeRule.onNode(hasScrollAction())
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < STALLS_AT_SCROLL_END) {
            val axis = requireScrollAxis()
            if (axis.maxValue() - axis.value() <= AT_SCROLL_END_TOLERANCE_PX) {
                break
            }
            val before = axis.value()
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * SCROLL_STEP_PX) }
            composeRule.waitForIdle()
            steps++
            val after = scrollOffset() ?: before
            when {
                after > before -> stalled = 0
                after < before -> {
                    advanceSign = -advanceSign
                    stalled = 0
                }
                else -> stalled++
            }
        }
        val axis = requireScrollAxis()
        val max = axis.maxValue()
        assertTrue(
            "the region list's axis reads maxValue=$max at the end of the flick loop: with zero extent " +
                "the band foot is empty band and a control-edge measurement against it reddens correct " +
                "code (130 datum), so this claim needs the positive scroll range " +
                "assertListOverflowsWindow requires before scrolling",
            max > 0f,
        )
        val value = axis.value()
        assertTrue(
            "the flick loop stopped at $value of $max px instead of the end of the region list, so the " +
                "last card was measured somewhere in the middle of six regions rather than at the tail",
            max - value <= AT_SCROLL_END_TOLERANCE_PX,
        )
        return value to max
    }

    /** [scrollRange] or a failure naming the missing property: the flick loop cannot run without it. */
    private fun requireScrollAxis() =
        requireNotNull(scrollRange()) {
            "the region list publishes no vertical scroll axis, so there is no scroll end to measure " +
                "this tail claim at"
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

        /** [scrollListToEnd] stops once the axis has failed to move across this many flicks in a row. */
        private const val STALLS_AT_SCROLL_END = 2

        /**
         * A scroll counts as finished once the axis `value` is within this many px of its maximum: the
         * axis is pixel-quantised, so a fraction of a pixel is rounding rather than content nobody can
         * reach.
         */
        private const val AT_SCROLL_END_TOLERANCE_PX = 2f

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
