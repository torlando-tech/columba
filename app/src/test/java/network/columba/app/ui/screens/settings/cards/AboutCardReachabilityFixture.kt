package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.service.AppUpdateResult
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.SystemInfo
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [AboutCard] (issue 116).
 *
 * The card is one long non-lazy `Column` (AboutCard.kt:62-285) with no scroll container of its own:
 * in the app it is the last item of the Settings screen's scrolling column, which is exactly the shape
 * rendered here. So the reachability contract is the scroll band's: every control the card exposes
 * must be bringable whole into the window, and the deepest one (`Report Bug`) must be the tail of the
 * scrollable content rather than something still hidden below it.
 *
 * The controls are the card's whole user-facing surface: the collapse chevron, the pre-release switch
 * (`onSetIncludePrereleaseUpdates`), `Check for Updates` (`onCheckForUpdates`), the `View Release` action
 * it grows only on `UpdateAvailable`, the three resource links and `View License`, and the tail pair
 * `Copy System Info` (`onCopySystemInfo`) / `Report Bug` (`onReportBug`). The layer-A goldens preserve
 * every one of those as text but nothing else about them, so their geometry is pinned here and only here.
 *
 * Every check is containment on `getUnclippedBoundsInRoot`: clipped bounds report an over-tall or
 * half-cut row as exactly the band it happens to be visible in, so an action that cannot be operated
 * whole would still pass on them. Injected swipes are not used (finding
 * `robolectric-verticalscroll-scroll-execution.md`); scrolling is driven by `performScrollToNode`,
 * and its non-vacuity is measured first — the column must publish a positive scroll range, which is
 * also what reddens a card that can no longer be scrolled at all. Because a `Column` measures each
 * child against the height left in the band, a control squeezed to a sliver still lies wholly inside
 * the window, so each action additionally carries a measured height floor.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier, and the composition is
 * wrapped in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment
 * checks measure against is *the* window the rule shows — [assertFrameIsWindow] proves that box
 * measures the width and height the runner claims and that its bounds coincide with the composition
 * root. `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra
 * width over a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font row too
 * tall for the band.
 *
 * The runners are `AboutCardFontScaleTest` and `AboutCardLandscapeTest` — one class per file so CI's
 * filename-based shard discovery selects them.
 */
abstract class AboutCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * How far this variant's window may separate the card's deepest action (`Report Bug`) from the
     * end of the scrollable content. Each runner states its own, measured by
     * [assertRestsAtTheEndOfTheContent] on unmutated code in that variant plus 8 dp of slack: what
     * legitimately lies under `Report Bug` is the card's bottom inset and the host column's bottom
     * padding plus the px→dp rounding of that window's scroll axis, and one shared number would
     * have to cover the larger window and would be loose enough in the smaller to hide a row the
     * smaller window can see.
     */
    protected abstract val maxTailBelowDeepestActionDp: Dp

    /**
     * Render the expanded card inside the band the app actually gives it, then certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does). [updateCheckResult] selects
     * the updater state, so the `View Release` action the card grows only on `UpdateAvailable` is exposed
     * to the same containment checks as the controls it renders for `Idle`.
     */
    protected fun renderExpandedCard(
        updateCheckResult: AppUpdateResult = AppUpdateResult.Idle,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:302-303`). Left out, this rig would hand the card
                    // 411 dp instead of the 379 dp a phone gives it and a band 64 dp taller than the
                    // user's, so a control could pass here and be stranded on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        wrapper {
                            AboutCard(
                                isExpanded = true,
                                onExpandedChange = {},
                                systemInfo = SYSTEM_INFO,
                                onCopySystemInfo = {},
                                onReportBug = {},
                                updateCheckResult = updateCheckResult,
                                includePrereleaseUpdates = false,
                                onCheckForUpdates = {},
                                onSetIncludePrereleaseUpdates = {},
                            )
                        }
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
     * Without this the containment assertions below could measure a box its parent coerced to another
     * size — or a box taller than the window the rule actually shows — in which case an action stranded
     * off-screen would still lie "inside the window".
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

    /** The collapse chevron: the control outside the scrolling content, visible once the header is. */
    protected fun assertCollapseChevronStaysInsideWindow() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
        chevron.assertExists("the expanded card must offer a collapse action")
        assertWithinWindow(chevron)
        assertContainedInWindow(chevron, "collapse chevron")
        assertOperableHeight(chevron, "collapse chevron")
    }

    /** The pre-release switch and the update button: the two controls of the card's Updates section. */
    protected fun assertUpdatesSectionReachable() {
        assertActionReachable(isToggleable(), composeRule.onNode(isToggleable()), "pre-release switch")
        assertButtonReachable(resText(R.string.about_check_for_updates))
    }

    /** The card's two tail buttons, each whole inside the band after scrolling. */
    protected fun assertTailButtonsReachable() {
        assertButtonReachable(resText(R.string.about_copy_system_info))
        assertButtonReachable(resText(R.string.about_report_bug))
    }

    /**
     * The card's three resource links and its `View License` action, each scrolled to and measured. These
     * are buttons the accessibility goldens keep only as text, so nothing else in the harness would notice
     * one squeezed to nothing or cut off by the band.
     */
    protected fun assertResourceLinksReachable() {
        listOf(
            R.string.about_github_repository,
            R.string.about_report_issue,
            R.string.about_reticulum_link,
            R.string.about_view_license,
        ).forEach { id -> assertButtonReachable(resText(id)) }
    }

    /** `View Release`, which exists only while a newer release is on offer — hence its own render. */
    protected fun assertReleaseActionReachable() {
        assertButtonReachable(resText(R.string.about_view_release))
    }

    /**
     * The deepest control is the tail of the scrollable content: with it brought into view, the
     * distance from its own bottom edge to the end of the content is the card's bottom inset and
     * the host column's bottom padding and nothing else. A card that grew a hidden row below its
     * last action — or whose scroll could not be finished — fails here even though every single
     * containment check above passed, because those only ask that the row fit once it is where the
     * viewport is.
     *
     * The bound lives on the runner ([maxTailBelowDeepestActionDp]) because each window measures a
     * different legitimate slack. [assertRestsAtTheEndOfTheContent] is the two-term form and why
     * it is scroll-position-independent; the published `ScrollAxisRange` is in pixels, so the axis
     * is divided by the display density before it is compared with a dp bound.
     */
    protected fun assertReportBugRestsAtTheScrollEnd() {
        val column = requireSingleScrollColumn()
        val label = resText(R.string.about_report_bug)
        column.performScrollToNode(hasText(label, substring = false))

        val button = composeRule.onNodeWithText(label, substring = false)
        assertContainedInViewport(button, "Report Bug button")
        assertContainedInWindow(button, "Report Bug button")

        assertRestsAtTheEndOfTheContent(
            column,
            button,
            "'$label' button",
            maxTailBelowDeepestActionDp,
        )
    }

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content, which the
     * viewport form cannot see: the part of the reachable band still under it, plus the part the
     * published axis reports as under the viewport. The sum is the same wherever the reveal stopped
     * (finding `tail-check-must-measure-from-control-edge-not-viewport.md`) — the leftover axis
     * alone answers "what is below the fold", not "what is below this control", so anything shorter
     * than the gap between the two reads `0` and hides in the difference, and once the last flick
     * clamps at the end of the range the axis term is identically `0` whatever still lies under the
     * control.
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term
     * means the reveal never reached the end of the range, so the control was measured mid-content;
     * an in-band term over the bound with the axis clamped at `value == maxValue` — which is where
     * this check measures — means content really does lie between the control's bottom edge and the
     * end of the scrollable content.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c), `review-configure-step`):
     * a control taller than the band overhangs the foot on its own account, and collapsing that
     * overhang to `0` would push the whole complaint onto the axis term and redden correct code
     * instead of degrading the measurement the way the layout does.
     *
     * Extent is required by the caller (`assertActionReachable`'s `extent != null && extent > 0f`
     * check runs earlier in this same test, on both tail buttons before [assertReportBugRestsAtTheScrollEnd]),
     * which is the branch this makes — on the extent, never on the axis's mere presence, because a
     * column that fits its band publishes an axis with zero extent and then measures a foot that is
     * all empty band (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum).
     */
    private fun assertRestsAtTheEndOfTheContent(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
        label: String,
        maxBelowDp: Dp,
    ) {
        val bandBottom = reachableBand().bottom
        val controlBottom = node.getUnclippedBoundsInRoot().bottom
        val inBandBelow = bandBottom - controlBottom
        val axis =
            requireNotNull(SCROLL_AXIS.find(column.snapshotTree())) {
                "$label: the column hosting the card published no VerticalScrollAxisRange, so there " +
                    "is no scroll end to measure this tail claim at"
            }
        val value = axis.groupValues[1].toFloat()
        val maxValue = axis.groupValues[2].toFloat()
        val hiddenBelow = ((maxValue - value) / density()).dp
        assertTrue(
            "$label ends at $controlBottom inside a band that stops at $bandBottom at the end of " +
                "the scroll: ${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of " +
                "still-unscrolled content lie below it (axis $value of $maxValue px), where at most " +
                "$maxBelowDp may separate it from the end of the scrollable content in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll
     * column's own box. A row that slips behind the column's top edge — under the settings app bar
     * in this rig — is neither readable nor pressable, and the window alone cannot see that. The
     * two boxes share a foot here (this rig has no chrome above the column and the tagged window is
     * the rule's window), so the bottom is the same either way; the intersection is still taken
     * because the host the card is being extracted into (`SettingsScreen`) starts its column under
     * an app bar, where they do not.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    private fun assertButtonReachable(label: String) {
        assertActionReachable(
            hasClickAction() and hasText(label, substring = false),
            composeRule.onNodeWithText(label, substring = false),
            "'$label' button",
        )
    }

    /**
     * Scroll the card band to [matcher], then require the found node whole inside the viewport, whole
     * inside the window, and tall enough to press. The shared [assertWithinWindow] runs too: it is what
     * the plan prescribes, and it catches overflow on the clipped bounds the containment checks skip.
     */
    private fun assertActionReachable(
        matcher: SemanticsMatcher,
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val column = requireSingleScrollColumn()
        val extent =
            SCROLL_AXIS
                .find(column.snapshotTree())
                ?.groupValues
                ?.get(2)
                ?.toFloatOrNull()
        assertTrue(
            "the column holding the card publishes no positive scroll range (got $extent) in this " +
                "${windowWidthDp}x$windowHeightDp window, so the '$label' checks below would prove " +
                "nothing about reachability",
            extent != null && extent > 0f,
        )

        column.performScrollToNode(matcher)
        assertWithinWindow(node)
        assertContainedInViewport(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column around the card, found $found: the containment " +
                "checks below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /** The node's full measured box, wholly inside the scrolling viewport — operable whole. */
    private fun assertContainedInViewport(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot(), label, "viewport")

    /**
     * The node's full measured box, wholly inside the harness window on all four edges. The shared
     * [assertWithinWindow] accepts any overlap (finding `assert-within-window-only-requires-overlap.md`),
     * so the strict version lives here and both run.
     */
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
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not " +
                "wholly inside $container, so this action cannot be operated whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The action's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against
     * zero remaining height, and a button squeezed that way still sits wholly inside the window with
     * nothing of it left to press.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to " +
                "press, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /** A device with every protocol probed, so the card renders its complete body. */
        private val SYSTEM_INFO =
            SystemInfo(
                appVersion = "3.0.7",
                appBuildCode = 30007,
                buildType = "debug",
                gitCommitHash = "abc1234",
                buildDate = "2025-01-16 10:30",
                androidVersion = "14",
                apiLevel = 34,
                deviceModel = "Pixel 7",
                manufacturer = "Google",
                identityHash = "a1b2c3d4e5f6",
                reticulumVersion = "1.0.4",
                lxmfVersion = "0.9.2",
                bleReticulumVersion = "0.2.2",
                lxstVersion = "0.1.3",
            )

        /** A newer release on offer: the state in which the card grows its `View Release` action. */
        val RELEASE_FOUND =
            AppUpdateResult.UpdateAvailable(
                currentVersion = "3.0.7",
                tagName = "v3.0.8",
                htmlUrl = "https://example.invalid/release",
                isPrerelease = false,
            )

        /** `ScrollAxisRange(value=…, maxValue=…)` as the column publishes it in the semantics tree. */
        private val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's natural 32-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
