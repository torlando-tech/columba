package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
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
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.BackendCapabilities
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.components.LocalCapabilities
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [AdvancedCard] (issue 117).
 *
 * The card is one long non-lazy `Column` of eight sections (`AdvancedCard.kt:95-413`) with no scroll
 * container of its own: in the app the Settings screen hosts it in its single
 * `Column(Modifier.verticalScroll(…))` (`SettingsScreen.kt:328-330`), and that is the shape rendered
 * here, so reachability means the band's: every control must be bringable whole into the window, and
 * the last content row must be the tail of the scrollable content rather than something still below it.
 *
 * The card's user-facing surface is six controls once the capability gates are open — the Transport
 * Node, Share Instance, Filter Announces, Threads and Start-on-boot switches plus `Filter Options` —
 * and a seventh, the inline `Restart` button, in a pending state. `LocalCapabilities` defaults to
 * `BackendCapabilities.UNKNOWN`, which hides the Share Instance and Filter Announces sections
 * entirely (finding `harness-wave3-hiltviewmodel-in-body-and-capability-gates.md`), so the rig
 * republishes both flags: without that, five of these checks would silently measure a card the app
 * never shows a capable backend to. Crash reporting is not among them — `BuildConfig.CRASH_REPORTING_AVAILABLE`
 * is false in the flavour these tests run in, so that switch is not composed at all here.
 *
 * Every geometric check is containment on `getUnclippedBoundsInRoot`: clipped bounds report a row that
 * straddles the band's foot as exactly the sliver visible, so an action that cannot be operated whole
 * would pass on them. Scrolling is `performScrollToNode` on the hosting column — injected swipes do not
 * move a `verticalScroll` column under Robolectric (finding
 * `robolectric-verticalscroll-scroll-execution.md`) — and its non-vacuity is measured first: the column
 * must publish a positive scroll range, which is also what reddens a card that cannot be scrolled.
 * Because a `Column` measures each child against the height left in the band, a control squeezed to a
 * sliver still lies wholly inside the window, so each control additionally carries a height floor.
 *
 * **Window:** each runner pins the device shape with its `@Config` qualifier, and the composition is
 * wrapped in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment
 * checks measure against is *the* window the rule shows — [assertFrameIsWindow] proves it measures the
 * width and height the runner claims and that it coincides with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is deliberately not used: it pins the width at 640 dp, and the
 * extra width over a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font
 * section taller than the band. The scroll container's band is asserted separately from the window
 * even though the two coincide in this rig (there is no top bar here), because that is the shape the
 * card is being extracted into — `SettingsScreen`'s list starts under its app bar.
 *
 * The runners are `AdvancedCardFontScaleTest` and `AdvancedCardLandscapeTest` — one class per file so
 * CI's filename-based shard discovery selects them.
 */
abstract class AdvancedCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Renders the expanded card inside the scrolling column the Settings screen hosts it in, with both
     * capability gates open, then certifies the window before any reachability claim runs.
     *
     * [wrapper] lets a runner add the variant's condition (`WithFontScale`) around the card only, so
     * the window box stays the rule's own.
     */
    protected fun renderExpandedCard(
        shareInstanceHostingPending: Boolean = false,
        announceFilterPending: Boolean = false,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                CompositionLocalProvider(LocalCapabilities provides CAPABLE_BACKEND) {
                    Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                        Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                            wrapper {
                                AdvancedCard(
                                    isExpanded = true,
                                    onExpandedChange = {},
                                    transportNodeEnabled = true,
                                    onTransportNodeToggle = {},
                                    shareInstanceHostingEnabled = true,
                                    onShareInstanceHostingToggle = {},
                                    shareInstanceHostingPending = shareInstanceHostingPending,
                                    onRestartReticulum = {},
                                    announceFilterEnabled = true,
                                    announceFilterPending = announceFilterPending,
                                    onAnnounceFilterToggle = {},
                                    onOpenAnnounceFilter = {},
                                    threadsEnabled = true,
                                    onThreadsToggle = {},
                                    autoStartOnBoot = true,
                                    onAutoStartOnBootChange = {},
                                )
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must measure the size this
     * variant states and coincide with the composition root. Without this, the containment assertions
     * below could measure a box its parent coerced to another size — or a box taller than the window
     * the rule actually shows — and an action stranded off-screen would still lie "inside the window".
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

    /** The collapse chevron: the one control the card offers without scrolling to its section. */
    protected fun assertCollapseChevronStaysInsideWindow() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
        chevron.assertExists("the expanded card must offer a collapse action")
        assertWithinWindow(chevron)
        assertContainedInWindow(chevron, "collapse chevron")
        assertOperableHeight(chevron, "collapse chevron")
    }

    /**
     * The four tagged switches, each whole inside the band after scrolling. Their `testTag` is the card's
     * own locator (and the golden's), so it is also what proves the node scrolled to is the node asserted.
     */
    protected fun assertTaggedSwitchesReachable() {
        listOf(
            "transport_node_toggle" to resText(R.string.settings_advanced_transport_title),
            "announce_filter_toggle" to resText(R.string.settings_advanced_filter_title),
            "threads_enabled_toggle" to resText(R.string.settings_threads_title),
            "auto_start_on_boot_toggle" to resText(R.string.settings_advanced_autostart_title),
        ).forEach { (tag, title) ->
            assertControlReachable(
                rowLabel = title,
                node = composeRule.onNodeWithTag(tag),
                label = "'$title' switch",
            )
        }
    }

    /**
     * The Share Instance switch, which the card gives no `testTag`. It is found as the only toggle whose
     * semantics carry no tag — asserted to be exactly one, so the locator cannot quietly become "whichever
     * switch happens to be first".
     */
    protected fun assertShareInstanceSwitchReachable() {
        val untagged = untaggedToggle()
        assertControlReachable(
            rowLabel = resText(R.string.settings_advanced_share_title),
            node = untagged,
            label = "Share Instance switch",
        )
    }

    /** `Filter Options`, the card's navigation affordance, whole inside the band. */
    protected fun assertFilterOptionsButtonReachable() {
        assertButtonReachable(resText(R.string.settings_advanced_filter_options))
    }

    /** The inline `Restart` button of a pending change, whole inside the band. */
    protected fun assertInlineRestartButtonReachable() {
        assertButtonReachable(resText(R.string.settings_advanced_restart))
    }

    /**
     * The last content row is the end of the scrollable content: with the autostart description brought
     * into view, only the card's own bottom padding may still lie under the viewport. A card that grew a
     * row below it — or whose scroll could not be finished — fails here even though every single
     * containment check above passed, because those only ask that a control fit once it is where the
     * viewport is.
     *
     * The published `ScrollAxisRange` is in pixels, so the axis is divided by the display density before
     * it is compared with a dp bound.
     */
    protected fun assertLastContentRowRestsAtTheScrollEnd() {
        val column = requireSingleScrollColumn()
        val label = resText(R.string.settings_advanced_autostart_description)
        column.performScrollToNode(hasText(label, substring = false))

        val row = composeRule.onNodeWithText(label, substring = false)
        assertContainedInViewport(row, "autostart description")
        assertContainedInWindow(row, "autostart description")

        val axis =
            requireNotNull(SCROLL_AXIS.find(column.snapshotTree())) {
                "the column hosting the card published no VerticalScrollAxisRange"
            }
        val value = axis.groupValues[1].toFloat()
        val maxValue = axis.groupValues[2].toFloat()
        val leftoverDp = (maxValue - value) / density()
        assertTrue(
            "after scrolling to the card's last content row the column still reports ${leftoverDp}dp of " +
                "content under the viewport (axis at $value of $maxValue px): at most " +
                "$MAX_TAIL_BELOW_LAST_ROW_DP of card padding may remain below it in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            leftoverDp <= MAX_TAIL_BELOW_LAST_ROW_DP.value,
        )
    }

    private fun assertButtonReachable(label: String) {
        assertControlReachable(
            rowLabel = label,
            node = composeRule.onNodeWithText(label, substring = false),
            label = "'$label' button",
            matcher = hasClickAction() and hasText(label, substring = false),
        )
    }

    /**
     * Scroll the card band to the row named [rowLabel], then require the control whole inside the
     * viewport, whole inside the window, and tall enough to press. The shared [assertWithinWindow] runs
     * too: it is what the plan prescribes, and it catches overflow on the clipped bounds that the
     * containment checks skip.
     */
    private fun assertControlReachable(
        rowLabel: String,
        node: SemanticsNodeInteraction,
        label: String,
        matcher: SemanticsMatcher = hasText(rowLabel, substring = false),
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
                "${windowWidthDp.value}x${windowHeightDp.value}dp window, so the '$label' checks below " +
                "would prove nothing about reachability",
            extent != null && extent > 0f,
        )

        column.performScrollToNode(matcher)
        assertWithinWindow(node)
        assertContainedInViewport(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    /** The single toggle the card renders without a `testTag`; exactly one must exist. */
    private fun untaggedToggle(): SemanticsNodeInteraction {
        val toggles = composeRule.onAllNodes(isToggleable())
        val total = toggles.fetchSemanticsNodes().size
        val untaggedIndices =
            (0 until total).filter { index ->
                val config = toggles[index].fetchSemanticsNode("toggle $index").config
                config[SemanticsProperties.Role] == Role.Switch && !config.contains(SemanticsProperties.TestTag)
            }
        assertEquals(
            "expected the card's $total switches to leave exactly one untagged (the Share Instance " +
                "switch), found $untaggedIndices of $total",
            1,
            untaggedIndices.size,
        )
        return toggles[untaggedIndices.first()]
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
                "wholly inside $containerName, so this control cannot be operated whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
                bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
                bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
                bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP,
        )
    }

    /**
     * The control's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not
     * enough — once the rows above have consumed the band, `Column` measures the next child against zero
     * remaining height, and a switch squeezed that way still lies wholly inside the window with nothing
     * of it left to hit.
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
                "hit, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /**
         * A backend that supports both gated sections, so the card renders its complete body.
         * The default `LocalCapabilities` is `UNKNOWN`, which hides Share Instance and Filter Announces.
         */
        private val CAPABLE_BACKEND: BackendCapabilities =
            BackendCapabilities.UNKNOWN.copy(
                performance =
                    BackendCapabilities.UNKNOWN.performance.copy(
                        shareInstanceHosting = true,
                        announceIngressFilter = true,
                    ),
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

        /** Only the card's inner bottom padding (`CollapsibleSettingsCard` 16 dp) may trail the last row. */
        private val MAX_TAIL_BELOW_LAST_ROW_DP = 32.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
