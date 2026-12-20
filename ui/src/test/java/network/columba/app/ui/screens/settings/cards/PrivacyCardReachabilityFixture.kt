package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.activity.ComponentActivity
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
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared wiring for the layer-C variants of [PrivacyCard] (issue 129).
 *
 * The card is one non-lazy `Column` inside `CollapsibleSettingsCard`, with no scroll container of its
 * own; in the app it sits in the Settings screen's scrolling column (`SettingsScreen.kt:329-334`, the
 * card emitted at `:382-393`) and that is the shape rendered here, band modifiers included. Its body is
 * two `Switch` rows with their hint lines, the Message Privacy heading with its long paragraph, the
 * three-row `NotificationPrivacyChooser`, and the `clickable` Blocked Users row — every one of which
 * grows with the font, so the reachability contract is the band's: each control must be bringable whole
 * into the window, and the deepest one must be inside the band at the end of the scroll rather than
 * something the scroll walks past.
 *
 * The controls are the card's whole touch surface: the collapse chevron and the clickable title row in
 * the header, the two `Switch`es, the three `selectable` privacy-level rows, and the Blocked Users row.
 * Every one of those is a real production control reached through its published semantics; the layer-A
 * goldens keep the labels as text and nothing about geometry, so geometry is pinned here and only here.
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the harness
 * window narrowed to the scroll column's own box) and the window: clipped bounds report a half-cut row
 * as exactly the band that happens to be visible, so an action that cannot be operated whole would pass
 * on them (finding `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow]
 * accepts any overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both
 * run). Because the host `Column` measures each child against the height left, a control squeezed to a
 * sliver still lies wholly inside the band, so each control additionally carries a measured extent floor
 * on both axes — the sideways case being the one no containment of any kind can see (issue 120).
 *
 * Scrolling is the node's own `performScrollTo` plus the column's `ScrollBy` semantics action, never
 * injected swipes (finding `robolectric-verticalscroll-scroll-execution.md`): `performScrollTo` resolves
 * the scroll ancestor for that specific node and stops short, leaving the residual a user's next flick
 * closes (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so
 * [scrollUntilInsideBand] closes it in bounded steps, in the direction the measurement says is short,
 * with the sign convention calibrated rather than assumed (finding
 * `scrollby-delta-sign-at-scroll-start-looks-like-the-end.md`). The scroll is measured, not required: a
 * plain `verticalScroll` publishes no axis when its content fits, and requiring one reddens correct code
 * on a short card (finding `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`), so the
 * scrolled and at-rest branches end in the same four-edge containment plus the floors. Non-vacuity is
 * stated instead by [assertCardOverflowsTheBand], which every runner calls first.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is
 * wrapped in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment
 * checks measure against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures
 * the width and height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width
 * over a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font row too tall for
 * the band.
 *
 * The runners are `PrivacyCardFontScaleTest` and `PrivacyCardLandscapeTest` — one class per file so CI's
 * filename-based shard discovery selects them.
 */
abstract class PrivacyCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the card at its fullest — both restriction switches on (their `…blocked_hint` strings are
     * the longer pair), three blocked peers so the badge composes, and the "Name only" level, whose
     * description line is the longest of the three — inside the band the app gives it, then certify the
     * window.
     *
     * This is deliberately the content-fullest state and not a minimal one: it is what makes the card
     * taller than either window, so the reachability claims below are about a real scroll rather than
     * about a card that happened to fit. [wrapper] lets a runner re-wrap it (the font-scale variant).
     */
    protected fun renderFullestCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag(HARNESS_WINDOW_TAG),
                ) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(…)
                    // .verticalScroll(…).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them, and that `paddingValues` is the 64 dp `TopAppBar` (`SettingsScreen.kt:305`).
                    // Left out, this rig would hand the card a band 64 dp taller than the user's, so a
                    // control could pass here and be stranded on the real page.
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
                            PrivacyCard(
                                isExpanded = true,
                                onExpandedChange = {},
                                blockUnknownSenders = true,
                                onBlockUnknownSendersChange = {},
                                allowCallsFromContactsOnly = true,
                                onAllowCallsFromContactsOnlyChange = {},
                                blockedPeerCount = 3,
                                onNavigateToBlockedUsers = {},
                                notificationPrivacyLevel = NotificationPrivacyLevel.NAME_ONLY,
                                onNotificationPrivacyLevelChange = {},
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
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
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

    /**
     * Non-vacuity, stated rather than assumed: this card's fullest body must not fit the band, so every
     * check below measures a scroll rather than a card that happened to sit inside the window. Nothing
     * here depends on how tall the card *is* — the reachability branches take the layout as they find it
     * — so if the body ever stopped filling either band, the scroll-dependent checks would silently stop
     * testing anything, and this is what says so.
     */
    protected fun assertCardOverflowsTheBand() {
        val residual = residualDp(requireSingleScrollColumn())
        assertTrue(
            "the hosting column publishes no scroll range in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value} window: with the fullest state composed the card should be " +
                "taller than the band, so the reachability checks below would pass at rest without " +
                "exercising a scroll",
            residual > 0f,
        )
    }

    /** The collapse chevron and the clickable title row: the header must never need a scroll. */
    protected fun assertHeaderControlsStayInsideWindow() {
        assertReachableWhole(
            composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            "collapse chevron",
            clickable = false,
            atRest = true,
        )
        assertReachableWhole(
            composeRule.onNode(hasClickAction() and hasText(resText(R.string.settings_privacy_title), substring = false)),
            "card title row",
            clickable = true,
            atRest = true,
        )
    }

    /**
     * Both restriction rows, label and `Switch` together.
     *
     * The two switches are read in tree order, which is the order the layer-A goldens record them in:
     * `PrivacyCard-messagesFromContactsOnly.txt` puts the checked state on the first switch row,
     * `PrivacyCard-callsFromContactsOnly.txt` on the second. Each is also required to publish a click
     * action, so a row that lost its `onCheckedChange` wiring fails here as well as in layer B.
     */
    protected fun assertRestrictionRowsReachable() {
        assertReachableWhole(
            composeRule.onNodeWithText(resText(R.string.settings_privacy_messages_contacts_only), substring = false),
            "messages row label",
            clickable = false,
        )
        assertReachableWhole(
            composeRule.onNodeWithText(resText(R.string.settings_privacy_calls_contacts_only), substring = false),
            "calls row label",
            clickable = false,
        )
        val switches = composeRule.onAllNodes(isToggleable())
        switches.assertCountEquals(3)
        assertReachableWhole(switches[0], "messages switch", clickable = true)
        assertReachableWhole(switches[1], "calls switch", clickable = true)
        assertReachableWhole(switches[2], "app-lock switch", clickable = true)
    }

    /**
     * The three privacy-level rows of the `NotificationPrivacyChooser`, in declaration order.
     *
     * Each is a `selectable` row, so the node that carries the level's label is also the node the user
     * taps; the labels are matched exactly because "Name only" is a substring of nothing here but the
     * loosest matcher would also catch the paragraph above.
     */
    protected fun assertPrivacyLevelRowsReachable() {
        NotificationPrivacyLevel.entries.forEach { level ->
            assertReachableWhole(
                composeRule.onNode(hasClickAction() and hasText(levelName(level), substring = false)),
                "privacy level '${levelName(level)}'",
                clickable = true,
            )
        }
    }

    /**
     * The deepest action in the card inside the band at the end of the scroll, and the tail of the
     * scrollable content.
     *
     * The action is found by geometry — the clickable node whose bottom edge lies lowest — rather than by
     * name, so the claim survives the card growing a new tail: whatever ends up last has to be wholly
     * inside the band at the column's stop. That is the "last content row is reachable" claim in its
     * strongest form, and it is what a plain "can it be scrolled to" check cannot see: content added below
     * pushes an already-scrollable control back above the band's top edge at full scroll.
     *
     * The tail bound closes the other half of that hole. Containment at the column's stop only asks that
     * the action fit where the scroll happened to end, and this scroll runs the axis to its end, so a row
     * that grew below the last card row would still leave the action perfectly contained — only a bound
     * measured from the CONTROL's own edge can see it (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`). The distance from the action's bottom
     * to the end of the scrollable content is the part of it still visible inside the band **plus** the
     * part the axis reports as under the viewport, and at most card inset, screen padding and 8 dp of
     * slack may fill it. The two terms print separately because they blame differently: a large in-band
     * term means content grew under the tail (product), a large under-the-viewport term means the scroll
     * never reached its end (rig).
     *
     * The emptiness pass below is the companion claim. A node that publishes a click action with no
     * extent — collapsed to zero by a layout mistake — is tappable nowhere, and containment alone would
     * wave it through wherever it sat. Unclipped bounds are what make that pass honest: a control merely
     * scrolled out of the viewport reports an empty *clipped* rect, which is not a defect.
     */
    protected fun assertDeepestActionInsideBandAtTheEndOfTheScroll() {
        val column = requireSingleScrollColumn()
        scrollColumnToEnd(column)
        val actions = composeRule.onAllNodes(hasClickAction())
        val rects = actions.fetchSemanticsNodes().indices.map { actions[it].getUnclippedBoundsInRoot() }
        assertTrue(
            "the expanded card composes no clickable node at all, so the tail claim would be vacuous",
            rects.isNotEmpty(),
        )
        val degenerate =
            rects.mapIndexedNotNull { index, rect ->
                if (rect.right - rect.left <= 0.dp || rect.bottom - rect.top <= 0.dp) {
                    "#$index at $rect"
                } else {
                    null
                }
            }
        assertTrue(
            "actionable nodes with no extent cannot be tapped: " + degenerate.joinToString(", "),
            degenerate.isEmpty(),
        )
        var deepest = 0
        rects.forEachIndexed { index, rect ->
            if (rect.bottom > rects[deepest].bottom) {
                deepest = index
            }
        }
        assertReachableWhole(
            actions[deepest],
            "deepest action in the card (#$deepest at ${rects[deepest]}, residual ${residualDp(column)}dp)",
            clickable = true,
            atRest = true,
        )
        val deepestBounds = rects[deepest]
        val visibleBelowDp = (reachableBand().bottom - deepestBounds.bottom).coerceAtLeast(0.dp)
        val hiddenBelowDp = residualDp(column).dp
        val belowActionDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "after the scroll is at its end, $belowActionDp of content lies below the deepest action " +
                "($visibleBelowDp between its bottom edge at ${deepestBounds.bottom} and the foot of the " +
                "band, $hiddenBelowDp still under the viewport): at most $MAX_TAIL_BELOW_DEEPEST_ROW of " +
                "card and screen padding may separate the card's last row from the end of the scrollable " +
                "content in this $windowWidthDp x $windowHeightDp window",
            belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ROW,
        )
    }

    /**
     * Scroll [node] into view if anything still lies below the viewport, then require it whole inside the
     * reachable band, whole inside the window, and large enough to operate or read. The shared
     * [assertWithinWindow] runs too: it is what the plan prescribes, and it catches overflow on the
     * clipped bounds the containment checks skip.
     */
    private fun assertReachableWhole(
        node: SemanticsNodeInteraction,
        label: String,
        clickable: Boolean,
        atRest: Boolean = false,
    ) {
        node.assertExists("the $label must be composed for reachability to mean anything")
        if (clickable) {
            node.assert(hasClickAction()) { "$label must publish the tap the user aims at" }
        }
        if (!atRest) {
            val column = requireSingleScrollColumn()
            if (residualDp(column) > 0f) {
                node.performScrollTo()
                composeRule.waitForIdle()
                scrollUntilInsideBand(column, node)
            }
        }
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableExtent(node, label)
    }

    /**
     * Flick the column to its end, judged by the axis rather than by assumption. The loop runs while
     * [residualDp] says distance remains; a step that fails to advance the axis while distance remains
     * means [advanceSign] — a guess about this version's `ScrollBy` delta convention — points the wrong
     * way, so it is reversed and the same distance retried. Two steps that move nothing end the loop, so a
     * tail no scroll position can reach still fails on the containment that follows, residual in the
     * message. Judging by the axis rather than by movement is what makes this work from the start of the
     * scroll: there, a step pointed the wrong way moves nothing at all, which looks exactly like the end.
     */
    private fun scrollColumnToEnd(column: SemanticsNodeInteraction) {
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < 2 && residualDp(column) > SCROLL_END_TOLERANCE_DP) {
            val before = scrollOffset() ?: 0f
            column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, advanceSign * stepPx) }
            composeRule.waitForIdle()
            steps++
            if ((scrollOffset() ?: 0f) - before > 0f) {
                stalled = 0
            } else {
                if (residualDp(column) > SCROLL_END_TOLERANCE_DP) {
                    advanceSign = -advanceSign
                }
                stalled++
            }
        }
    }

    /**
     * Close the distance the reveal leaves: fire the column's own `ScrollBy` semantics action until the
     * control lies wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis
     * stops moving, so a control no scroll position can bring inside still fails, on the containment
     * assertions that follow, with the position it reached in the message.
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
     * own box. A row that slips behind the column's top edge — under the settings app bar in this rig — is
     * neither readable nor pressable, and the window alone cannot see that.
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

    /** The distance still under the viewport, in dp, or 0 when the column publishes no scroll axis. */
    private fun residualDp(column: SemanticsNodeInteraction): Float {
        val config = column.fetchSemanticsNode("scroll column").config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does not
        // publish throws — which would turn "this column fits its content" into a confusing crash.
        if (!config.contains(AXIS_KEY)) {
            return 0f
        }
        val axis = config[AXIS_KEY]
        return ((axis.maxValue() - axis.value()) / density()).coerceAtLeast(0f)
    }

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? {
        val config =
            composeRule
                .onNode(hasScrollAction())
                .fetchSemanticsNode("scroll column")
                .config
        return if (config.contains(AXIS_KEY)) config[AXIS_KEY].value() else null
    }

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version
     * reads the delta as the gesture instead (whose positive direction moves content back). Calibrated on
     * the first flick that moves the axis rather than assumed: a layer-C failure must mean "this layout
     * strands a control", never "compose-ui-test changed a sign convention".
     */
    private var advanceSign = -1f

    private fun requireSingleScrollColumn(): SemanticsNodeInteraction {
        val columns = composeRule.onAllNodes(hasScrollAction())
        val found = columns.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column around the card, found $found: the containment checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return columns[0]
    }

    /** The node's full measured box, wholly inside the reachable band — operable or readable whole. */
    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, reachableBand(), label, "reachable band")

    /**
     * The node's full measured box, wholly inside the harness window on all four edges. The shared
     * [assertWithinWindow] accepts any overlap, so the strict version lives here and both run.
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
            "'$label' measures ${(bounds.bottom - bounds.top).value}dp tall and " +
                "${(bounds.right - bounds.left).value}dp wide inside a " +
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not " +
                "wholly inside $container, so this row cannot be operated or read whole in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window",
            containedBy(container, bounds),
        )
    }

    private fun containedBy(
        container: DpRect,
        bounds: DpRect,
    ): Boolean =
        bounds.left >= container.left - CONTAINMENT_TOLERANCE_DP &&
            bounds.top >= container.top - CONTAINMENT_TOLERANCE_DP &&
            bounds.right <= container.right + CONTAINMENT_TOLERANCE_DP &&
            bounds.bottom <= container.bottom + CONTAINMENT_TOLERANCE_DP

    /**
     * The control's own extent, measured on both axes: at least [MIN_OPERABLE_HEIGHT_DP] tall and at least
     * [MIN_OPERABLE_WIDTH_DP] wide. Containment alone is not enough — once the rows above have consumed the
     * band, the host `Column` measures the next child against the height left, and a control squeezed that
     * way still sits wholly inside the window with nothing of it left to press. The sideways case is the
     * one no containment of any kind can see (issue 120's last child of a non-wrapping `Row` landed at
     * 34.5dp), so the floor is the only instrument for it. Measured here (the probe pass, 411x891dp at
     * 2x, height x width): collapse chevron 40.0x40.0dp, title row 42.0x299.0dp, both row labels
     * 75.0x283.0dp — the 2x hint text wraps — both `Switch`es 32.0x52.0dp, the three privacy-level rows
     * 141.0/141.0/109.0dp tall at 347.0dp wide, and the deepest action (the Blocked Users row)
     * 53.5x347.0dp. Every control clears both floors, and the chevron sits exactly on the width one.
     */
    private fun assertOperableExtent(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to " +
                "press or read, even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_WIDTH_DP its label has been " +
                "squeezed into a column of glyphs, which four-edge containment cannot see",
            width >= MIN_OPERABLE_WIDTH_DP,
        )
    }

    private fun levelName(level: NotificationPrivacyLevel): String = resText(level.displayNameRes)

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
        /** The scroll axis the column publishes once it is scrollable (`VerticalScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's measured 32-141 dp of height, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Material's own minimum interactive width, which is also the narrowest control this card composes
         * — the collapse chevron, measured exactly 40.0dp in the 411dp 2x runner against 283-347dp for
         * every row. It therefore sits above the 34.5dp squeezed chip issue 120 shipped with, without
         * floating arbitrarily below what correct layout produces.
         */
        private val MIN_OPERABLE_WIDTH_DP = 40.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:333`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for the scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /**
         * Cap on the flick loops: several times more than this card needs at any tested window size, so the
         * loops end on the axis stalling rather than on the cap — [scrollColumnToEnd] may spend its first
         * step running the wrong way while it learns the delta sign from the axis.
         */
        private const val MAX_SCROLL_STEPS = 120

        /**
         * How far in dp the tail loop still treats the column as "not at its end". The axis is compared
         * against this rather than zero, so the rounding of the last flick cannot spin the loop.
         */
        private const val SCROLL_END_TOLERANCE_DP = 1f

        /**
         * How much card and screen padding may separate the card's last row from the end of the
         * scrollable content, and nothing else: the card's own 16 dp inset (`CollapsibleSettingsCard`)
         * plus [SCREEN_PADDING_DP], with 8 dp of slack. Measured (probe pass): the fullest card's deepest
         * action bottom sits exactly 32.0 dp above the foot of the band at the column's stop, with 0.0 dp
         * left under the viewport, in BOTH the 411x891dp 2x-font and 640x320dp landscape runners — card
         * inset 16 + screen padding 16, no slack used. A 60 dp row grown under the tail (the mutation
         * proof) measures 104.0 dp against this bound in both runners while the axis still reports 0.0 dp
         * of remaining extent: the in-band term is the only one that can see it.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ROW = 16.dp + SCREEN_PADDING_DP + 8.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
