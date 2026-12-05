package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.BuildConfig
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
 * never shows a capable backend to. Crash reporting is a seventh switch in the `sentry` flavour only
 * (`BuildConfig.CRASH_REPORTING_AVAILABLE`), so nothing here counts switches: each control is named by
 * the `testTag` the card gives it, which is the same node in either flavour.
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
     * How far this variant's window may separate the card's last content row (the autostart
     * description) from the end of the scrollable content. Each runner states its own, measured by
     * [assertRestsAtTheEndOfTheContent] on unmutated code in that variant plus 8 dp of slack: what
     * legitimately lies under that row is the card's bottom inset and the host column's bottom
     * padding plus the px→dp rounding of that window's scroll axis, and one shared number would
     * have to cover the larger window and would then be loose enough in the smaller to hide a row
     * the smaller window can see.
     */
    protected abstract val maxTailBelowLastRowDp: Dp

    /**
     * Renders the expanded card inside the scrolling column the Settings screen hosts it in, with both
     * capability gates open, then certifies the window before any reachability claim runs.
     *
     * [wrapper] lets a runner add the variant's condition (`WithFontScale`) around the card only, so
     * the window box stays the rule's own.
     *
     * The column carries the host's 16 dp padding in the host's modifier order, so the card is measured at
     * the width a user actually gets (379 dp in a 411 dp portrait, not the full 411) while the window box
     * the assertions measure against stays the rule's own. Without it the text wraps later than it does in
     * `SettingsScreen`, and a section that only overflows at the real width would read as reachable.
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
                        Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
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
     * Four of the card's switches, each whole inside the band after scrolling. Their `testTag` is the card's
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
     * The Share Instance switch, named by its `testTag` like every other switch on the card
     * ([assertEverySwitchIsTagged] holds that). Locating it as "the switch with no tag" — what this did
     * until the `sentry` flavour's Crash Reports switch made two of them untagged — cannot name the
     * control it matched, and reddens for a reason that has nothing to do with layout.
     */
    protected fun assertShareInstanceSwitchReachable() {
        assertEverySwitchIsTagged()
        assertControlReachable(
            rowLabel = resText(R.string.settings_advanced_share_title),
            node = composeRule.onNodeWithTag("share_instance_hosting_toggle"),
            label = "Share Instance switch",
        )
    }

    /** `Filter Options`, the card's navigation affordance, whole inside the band. */
    protected fun assertFilterOptionsButtonReachable() {
        assertButtonReachable(resText(R.string.settings_advanced_filter_options))
    }

    /**
     * The inline `Restart` button of a pending change, whole inside the band. Both pending rows carry
     * their own button, so the runner names which [occurrence] it means rather than leaving the match
     * ambiguous (`onNodeWithText` would refuse two matches and the failure would read like a layout bug).
     */
    protected fun assertInlineRestartButtonReachable(occurrence: Int = 0) {
        assertButtonReachable(resText(R.string.settings_advanced_restart), occurrence)
    }

    /**
     * The last content row is the end of the scrollable content: with it brought into view, the
     * distance from its own bottom edge to the end of the content is the card's bottom inset and
     * the host column's bottom padding and nothing else. A card that grew a row below it — or whose
     * scroll could not be finished — fails here even though every single containment check above
     * passed, because those only ask that a control fit once it is where the viewport is.
     *
     * The bound lives on the runner ([maxTailBelowLastRowDp]) because each window measures a
     * different legitimate slack. [assertRestsAtTheEndOfTheContent] is the two-term form and why
     * it is scroll-position-independent; the published `ScrollAxisRange` is in pixels, so the axis
     * is divided by the display density before it is compared with a dp bound.
     */
    protected fun assertLastContentRowRestsAtTheScrollEnd() {
        val column = requireSingleScrollColumn()
        val label = resText(R.string.settings_advanced_autostart_description)
        column.performScrollToNode(hasText(label, substring = false))

        val row = composeRule.onNodeWithText(label, substring = false)
        assertContainedInViewport(row, "autostart description")
        assertContainedInWindow(row, "autostart description")

        assertRestsAtTheEndOfTheContent(
            column,
            row,
            "the card's last content row ('$label')",
            maxTailBelowLastRowDp,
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
     * Extent is required by the caller: [assertControlReachable]'s `extent != null && extent > 0f`
     * runs earlier in this same test on the controls it reaches for, which is the branch this
     * makes — on the extent, never on the axis's mere presence, because a column that fits its band
     * publishes an axis with zero extent and then measures a foot that is all empty band (finding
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

    private fun assertButtonReachable(
        label: String,
        occurrence: Int = 0,
    ) {
        val matcher = hasClickAction() and hasText(label, substring = false)
        val matches = composeRule.onAllNodes(matcher).fetchSemanticsNodes().size
        assertTrue(
            "expected at least ${occurrence + 1} clickable '$label' affordance(s) in this state, found " +
                "$matches — the state the runner asked for is not the state on screen",
            matches >= occurrence + 1,
        )
        assertControlReachable(
            rowLabel = label,
            node = composeRule.onAllNodes(matcher)[occurrence],
            label = "'$label' button #${occurrence + 1} of $matches",
            matcher = matcher,
        )
    }

    /**
     * Scroll the card band to the row named [rowLabel], close whatever distance the scroll leaves, then
     * require the control whole inside the viewport, whole inside the window, and tall enough to press.
     * The shared [assertWithinWindow] runs too: it is what the plan prescribes, and it catches overflow
     * on the clipped bounds that the containment checks skip.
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
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, node)
        assertWithinWindow(node)
        assertContainedInViewport(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured against unmodified production,
     * the Filter Announces switch still straddled the foot of the 272 dp band by 6.5 dp after it, the
     * same shape issue 115 recorded (`compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
     * There is no `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is
     * closed the way a user's next flick closes it: fire the column's own `ScrollBy` semantics action,
     * in the direction the measurement says is short, until the control lies wholly inside
     * [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving, so a control
     * that no scroll position can bring inside still fails, with the position it reached in the message.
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
            if (containedBy(band, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > band.bottom) 1f else -1f
            val before = scrollOffset() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, wanted * advanceSign * stepPx) }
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

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's
     * own box. A row that slips behind the column's top edge is neither readable nor pressable, and the
     * window alone cannot see that. In this rig the two boxes coincide — the card has no chrome above it —
     * and the check is kept anyway, because the host the card is being extracted into (`SettingsScreen`)
     * starts its column under an app bar, where they do not.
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

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? =
        composeRule
            .onNode(hasScrollAction())
            .fetchSemanticsNode("scroll column")
            .config
            .getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            ?.value()

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version
     * reads the delta as the gesture instead (whose positive direction moves content back). Calibrated
     * on the first flick that moves the axis rather than assumed: a layer-C failure must mean "this
     * layout strands a control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    /**
     * The switches this build composes are exactly the locators the harness knows, and every one of them
     * carries a tag. That replaces the old "exactly one switch is untagged" count, which identified Share
     * Instance by elimination and reddened the moment the `sentry` flavour composed a second untagged
     * switch (Crash Reports). Both halves matter: the tag rule is what forces a new switch to get a
     * locator, and the set rule is what tells a run — in either flavour — that a switch it never names has
     * appeared or gone away, which is a change to what the reachability checks below are claiming.
     */
    private fun assertEverySwitchIsTagged() {
        val toggles = composeRule.onAllNodes(isToggleable())
        val switches =
            (0 until toggles.fetchSemanticsNodes().size)
                .map { index -> toggles[index].fetchSemanticsNode("switch $index").config }
                .filter { it[SemanticsProperties.Role] == Role.Switch }
        val untagged = switches.count { !it.contains(SemanticsProperties.TestTag) }
        assertEquals(
            "every switch the card composes must carry a testTag, so the harness names it instead of " +
                "identifying it by elimination; $untagged of ${switches.size} have none",
            0,
            untagged,
        )
        assertEquals(
            "the switches this build composes are not the ones the harness knows, so the reachability " +
                "checks below would describe a card the app does not show",
            expectedSwitchTags(),
            switches.map { it[SemanticsProperties.TestTag] }.sorted(),
        )
    }

    /** The locators this build must compose: the rig's five switches, plus Crash Reports where the flavour adds it. */
    private fun expectedSwitchTags(): List<String> =
        (ALWAYS_COMPOSED_SWITCH_TAGS + if (BuildConfig.CRASH_REPORTING_AVAILABLE) listOf(CRASH_REPORTING_SWITCH_TAG) else emptyList()).sorted()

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
            containedBy(container, bounds),
        )
    }

    /** True when [outer] wholly encloses [inner], allowing [CONTAINMENT_TOLERANCE_DP] per edge. */
    private fun containedBy(
        outer: DpRect,
        inner: DpRect,
    ): Boolean =
        inner.left >= outer.left - CONTAINMENT_TOLERANCE_DP &&
            inner.top >= outer.top - CONTAINMENT_TOLERANCE_DP &&
            inner.right <= outer.right + CONTAINMENT_TOLERANCE_DP &&
            inner.bottom <= outer.bottom + CONTAINMENT_TOLERANCE_DP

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

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /**
         * The switches layer C's rig always renders, by locator: the four
         * [assertTaggedSwitchesReachable] scrolls to, plus Share Instance.
         */
        private val ALWAYS_COMPOSED_SWITCH_TAGS =
            listOf(
                "transport_node_toggle",
                "share_instance_hosting_toggle",
                "announce_filter_toggle",
                "threads_enabled_toggle",
                "auto_start_on_boot_toggle",
            )

        /** The Crash Reports switch, composed only where `BuildConfig.CRASH_REPORTING_AVAILABLE` is on. */
        private const val CRASH_REPORTING_SWITCH_TAG = "crash_reporting_toggle"

        /**
         * One flick's distance: 48 dp of the density the layer-C runners pin (xhdpi), comfortably larger
         * than the few dp a `performScrollToNode` leaves over, small enough that a near-miss is corrected
         * without overshooting the control past the top edge.
         */
        private val SCROLL_STEP_DP = 48.dp

        /** Ceiling on flicks per control; the loop also stops when the axis stops moving. */
        private const val MAX_SCROLL_STEPS = 40
    }
}
