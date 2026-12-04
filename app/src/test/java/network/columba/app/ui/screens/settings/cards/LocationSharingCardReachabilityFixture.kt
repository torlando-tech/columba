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
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared wiring for the layer-C variants of [LocationSharingCard] (issue 124).
 *
 * The card is one non-lazy `Column` inside `CollapsibleSettingsCard`, with no scroll container of its
 * own; in the app it sits in the Settings screen's scrolling column (`SettingsScreen.kt:325-332`) and
 * that is the shape rendered here, band modifiers included. Its body is the tallest of the settings
 * cards — description, the background-location row, the session list, two picker rows and the whole
 * group-tracker block — so the reachability contract is the band's: every control it exposes must be
 * bringable whole into the window, and the deepest one must be inside the band at the end of the
 * scroll rather than something the scroll walks past.
 *
 * The controls are the card's whole touch surface: the master `Switch` and the collapse chevron in the
 * header, the `clickable` background-location row, the per-session `Stop` buttons and `Stop All
 * Sharing`, the duration and precision picker rows, the group tracker's three `clickable` toggle rows,
 * its eight interval chips, `Send Now`, `Request Now`, and the edit button of the allowed-requesters
 * section. Every one of those is a real production control reached through its published semantics; the
 * layer-A goldens keep the labels as text and nothing about geometry, so geometry is pinned here and
 * only here.
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the
 * harness window narrowed to the scroll column's own box) and the window: clipped bounds report a
 * half-cut row as exactly the band that happens to be visible, so an action that cannot be operated
 * whole would pass on them (finding `assert-within-window-only-requires-overlap.md`; the shared
 * `assertWithinWindow` accepts any overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict
 * version lives here — both run). Because a `Column` inside a scrolling column measures each child
 * against the height left, a control squeezed to a sliver still lies wholly inside the band, so each
 * action also carries a measured height floor; the chips, which a `Row` could squeeze sideways instead
 * (the shape issue 120 recorded), additionally carry a measured width floor.
 *
 * Scrolling is the node's own `performScrollTo` plus the column's `ScrollBy` semantics action, never
 * injected swipes (finding `robolectric-verticalscroll-scroll-execution.md`): `performScrollTo` resolves
 * the scroll ancestor for that specific node — which is what makes it usable for the two chips whose
 * labels are identical — and stops short, leaving the residual a user's next flick closes (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so
 * [scrollUntilInsideBand] closes it in bounded steps, in the direction the measurement says is short,
 * with the sign convention calibrated rather than assumed. The scroll is measured, not required: a plain
 * `verticalScroll` publishes no axis when its content fits, and requiring one reddens correct code on a
 * short card (finding `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`), so the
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
 * The runners are `LocationSharingCardFontScaleTest` and `LocationSharingCardLandscapeTest` — one class
 * per file so CI's filename-based shard discovery selects them.
 */
abstract class LocationSharingCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * How far this variant's window may separate the card's deepest clickable from the end of the
     * scrollable content. It is the distance [assertRestsAtTheEndOfTheContent] measures on unmutated code
     * in that variant plus 8dp of slack — 140.0dp in the 411x891dp 2x runner, 76.0dp in the 640x320dp one,
     * because what legitimately lies under that control is the group tracker's trailing text and how much
     * of it wraps is a function of the window. One shared number would have to cover the larger window and
     * would then be loose enough in the smaller one to hide a row the smaller window can see, so each
     * runner states its own.
     */
    protected abstract val maxTailBelowDeepestActionDp: Dp

    /**
     * Render the expanded card at its fullest — master on, background permission granted, two open
     * sessions, group tracker sending to a host with receive on, host mode on with two allowed
     * requesters — inside the band the app gives it, then certify the window.
     *
     * This is deliberately the content-fullest state and not a minimal one: it is what makes the card
     * taller than either window, so the reachability claims below are about a real scroll rather than
     * about a card that happened to fit. [wrapper] lets a runner re-wrap it (the font-scale variant).
     */
    protected fun renderFullestCard(
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        val params =
            LocationSharingCardParams().apply {
                enabled = true
                hasBackgroundLocationPermission = true
                activeSessions =
                    listOf(
                        locationSharingSession(hash = "aa11", name = "Alice"),
                        locationSharingSession(hash = "bb22", name = "Bob"),
                    )
                telemetryCollectorEnabled = true
                telemetryCollectorAddress = "bb22"
                telemetrySendIntervalSeconds = 900
                telemetryRequestEnabled = true
                telemetryRequestIntervalSeconds = 1800
                telemetryHostModeEnabled = true
                telemetryAllowedRequesters = setOf("aa11", "bb22")
                contacts = listOf(locationSharingContact("aa11", "Alice"), locationSharingContact("bb22", "Bob"))
            }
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
                    // them, and that `paddingValues` is the 64 dp `TopAppBar`. Left out, this rig would
                    // hand the card a band 64 dp taller than the user's, so a control could pass here and
                    // be stranded on the real page.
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
                            LocationSharingCardRecorder().Card(params)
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

    /** The master switch and the collapse chevron: the header must never need a scroll. */
    protected fun assertHeaderControlsStayInsideWindow() {
        assertOperable(
            composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            "collapse chevron",
            atRest = true,
        )
        // The master gate is the card's own header `Switch` — the only `toggleable` node above the
        // group tracker, whose three switches are read-only (`onCheckedChange = null`) and so publish no
        // toggle action of their own.
        assertOperable(onAllToggleables()[0], "master switch", atRest = true)
    }

    /** The `clickable` background-location row, which opens the permission flow. */
    protected fun assertPermissionRowReachable() {
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_bg_always)),
            "background-location row",
        )
    }

    /** Each session's `Stop` button and the `Stop All Sharing` button below them. */
    protected fun assertSessionActionsReachable() {
        val stops = composeRule.onAllNodesWithText(resText(R.string.settings_location_stop), substring = false)
        stops.assertCountEquals(2)
        assertOperable(stops[0], "first session Stop button")
        assertOperable(stops[1], "second session Stop button")
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_stop_all), substring = false),
            "Stop All Sharing button",
        )
    }

    /** The two picker rows: default duration and location precision. */
    protected fun assertPickerRowsReachable() {
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_default_duration)),
            "default duration row",
        )
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_precision_label)),
            "location precision row",
        )
    }

    /** The group tracker's three `clickable` toggle rows. */
    protected fun assertGroupTrackerToggleRowsReachable() {
        listOf(
            resText(R.string.settings_location_share_with_group) to "share-with-group row",
            resText(R.string.settings_location_receive_from_group) to "receive-locations row",
            resText(R.string.settings_location_host_group) to "host-group row",
        ).forEach { (label, name) ->
            assertOperable(composeRule.onNodeWithText(label, substring = false), name)
        }
    }

    /**
     * The group host row, which opens the host picker and shows the selected contact's name.
     *
     * Qualified with `hasClickAction()` because the same name is on screen twice here: once as this
     * row's value, once as the name line of the second active-session row above it, and a bare
     * `hasText` matches both (the session row itself is not clickable, its `Stop` button carries a
     * different label).
     */
    protected fun assertGroupHostRowReachable() {
        assertOperable(
            composeRule.onNode(hasClickAction() and hasText("Bob", substring = false)),
            "group host row",
        )
    }

    /** `Send Now` and `Request Now`, the two buttons the telemetry props enable. */
    protected fun assertGroupTrackerButtonsReachable() {
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_send_now), substring = false),
            "Send Now button",
        )
        assertOperable(
            composeRule.onNodeWithText(resText(R.string.settings_location_request_now), substring = false),
            "Request Now button",
        )
    }

    /**
     * All eight interval chips, in tree order: four in the send row, four in the request row.
     *
     * They go in `FlowRow`s, which wrap — so unlike the `Row` of chips issue 120 recorded, the last chip
     * of a row is not squeezed sideways here. Measured, not assumed: with the floor lifted above reality
     * once, the eight reported `92, 107, 107, 72` dp in the send row and the same four again in the request
     * row, in the 411x891dp 2x runner. Every action gets [MIN_OPERABLE_WIDTH_DP] in
     * [assertOperableExtent]; these lines add the full row to the failure message.
     */
    protected fun assertIntervalChipsReachable() {
        val chips = composeRule.onAllNodes(CHIP)
        chips.assertCountEquals(8)
        val widths =
            (0 until 8).map { index ->
                assertOperable(chips[index], "interval chip #$index")
                val bounds = chips[index].getUnclippedBoundsInRoot()
                (bounds.right - bounds.left).value
            }
        val underFloor = widths.filter { it < MIN_OPERABLE_WIDTH_DP.value }
        assertTrue(
            "every interval chip must stay wide enough to press; measured " +
                widths.mapIndexed { index, width -> "#$index=${width}dp" }.joinToString(", ") +
                " in this ${windowWidthDp.value}x${windowHeightDp.value}dp window — under " +
                "$MIN_OPERABLE_WIDTH_DP a chip's label has been squeezed into a column of glyphs " +
                "(34.5dp in issue 120), which four-edge containment cannot see; offenders: " +
                underFloor.joinToString { "${it}dp" },
            underFloor.isEmpty(),
        )
    }

    /**
     * The deepest action in the card inside the band at the end of the scroll.
     *
     * The action is found by geometry — the clickable node whose bottom edge lies lowest — rather than
     * by name, so the claim survives the card growing a new tail: whatever ends up last has to be
     * wholly inside the band at the column's stop. That is the "last content row is reachable" claim in
     * its strongest form, and it is what a plain "can it be scrolled to" check cannot see: content
     * added below pushes an already-scrollable control back above the band's top edge at full scroll.
     *
     * "Inside the band at the column's stop" is not a bound, though: containment holds however much content
     * grew below the action, because the stop moves down with it. [assertRestsAtTheEndOfTheContent] supplies
     * the number — the distance from the action's own bottom edge to the end of the scrollable content,
     * which is the card's bottom inset and the screen's padding here and nothing else.
     *
     * The emptiness pass below is the companion claim. A node that publishes a click action with no
     * extent — collapsed to zero by a layout mistake — is tappable nowhere, and containment alone would
     * wave it through wherever it sat. Unclipped bounds are what make that pass honest: a control merely
     * scrolled out of the viewport reports an empty *clipped* rect, which is not a defect.
     */
    protected fun assertDeepestActionInsideBandAtTheEndOfTheScroll() {
        assertCardOverflowsTheBand()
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
        assertOperable(
            actions[deepest],
            "deepest action in the card (#$deepest at ${rects[deepest]}, residual ${residualDp(column)}dp)",
            atRest = true,
        )
        assertRestsAtTheEndOfTheContent(
            column,
            actions[deepest],
            "the deepest action in the card (#$deepest)",
            maxTailBelowDeepestActionDp,
        )
    }

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content, which containment at
     * wherever the scroll happened to stop cannot see: the part of the reachable band still under it, plus
     * the part the published axis reports as under the viewport. The sum is the same wherever the reveal
     * stopped (finding `tail-check-must-measure-from-control-edge-not-viewport.md`) — the leftover axis
     * alone answers "what is below the fold", not "what is below this control", so anything shorter than
     * the gap between the two reads `0` and hides in the difference, and once the last flick clamps at the
     * end of the range the axis term is identically `0` whatever still lies under the control.
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term means the
     * flick loop never reached the end of the range, so the control was measured mid-content; an in-band
     * term over the bound with the axis clamped at `value == maxValue` — which is where these checks
     * measure — means content really does lie between the control's bottom edge and the end of the card.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c), `review-configure-step`): a
     * control taller than the band overhangs the foot on its own account, and collapsing that overhang to
     * `0` would push the whole complaint onto the axis term and redden correct code instead of degrading
     * the measurement the way the layout does.
     *
     * Extent is required, not asked for: [assertCardOverflowsTheBand] runs first in this same test and
     * demands `maxValue - value > 0`, which is the branch this makes — on the extent, never on the axis's
     * mere presence, because a column that fits its band publishes an axis with zero extent and then
     * measures a foot that is all empty band (finding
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
            requireNotNull(column.fetchSemanticsNode("scroll column").config.getOrNull(AXIS_KEY)) {
                "$label: the hosting column publishes no vertical scroll axis, so there is no scroll end " +
                    "to measure this tail claim at"
            }
        val hiddenBelow = ((axis.maxValue() - axis.value()) / density()).dp
        assertTrue(
            "$label ends at $controlBottom inside a band that stops at $bandBottom at the end of the " +
                "scroll: ${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of still-unscrolled " +
                "content lie below it (axis ${axis.value()} of ${axis.maxValue()}px), where at most " +
                "$maxBelowDp of card inset and screen padding may separate the card's last row from the end " +
                "of the scrollable content in this ${windowWidthDp.value}x${windowHeightDp.value}dp window",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /** The card header's master `Switch`, first `toggleable` node in the tree. */
    private fun onAllToggleables() = composeRule.onAllNodes(isToggleable())

    /**
     * Scroll [node] into view if anything still lies below the viewport, then require it whole inside the
     * reachable band, whole inside the window, and large enough to operate. The shared [assertWithinWindow]
     * runs too: it is what the plan prescribes, and it catches overflow on the clipped bounds the
     * containment checks skip.
     */
    private fun assertOperable(
        node: SemanticsNodeInteraction,
        label: String,
        atRest: Boolean = false,
    ) {
        node.assertExists("the $label must be composed for reachability to mean anything")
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
     * own box. A row that slips behind the column's top edge — under the settings app bar in this rig —
     * is neither readable nor pressable, and the window alone cannot see that.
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

    /** The node's full measured box, wholly inside the reachable band — operable whole. */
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
                "wholly inside $container, so this action cannot be operated whole in this " +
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
     * The action's own extent, measured on both axes: at least [MIN_OPERABLE_HEIGHT_DP] tall and at least
     * [MIN_OPERABLE_WIDTH_DP] wide. Containment alone is not enough — once the rows above have consumed the
     * band, the host `Column` measures the next child against the height left, and a control squeezed that
     * way still sits wholly inside the window with nothing of it left to press. The sideways case is the
     * one no containment of any kind can see (issue 120's last child of a non-wrapping `Row` landed at
     * 34.5dp), so the floor is the only instrument for it. Measured here, 411x891dp at 2x: chevron 40.0dp,
     * session `Stop` 78.5dp, interval chips 72-107dp, every toggle row full width.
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
                "press, even though a squeezed box still lies wholly inside the window",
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
         * An interval chip: `FilterChip` puts its `selectable` state on the same node its `onClick`
         * drives, so this is the seam a user taps. Both selection values are accepted, because the other
         * chips in a row are unselected and all eight have to be measured.
         */
        private val CHIP: SemanticsMatcher =
            hasClickAction() and
                (
                    SemanticsMatcher.expectValue(SemanticsProperties.Selected, true) or
                        SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)
                    )

        /** The scroll axis the column publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's natural 24-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Material's own minimum interactive width, which is also the narrowest control this card composes:
         * measured 40.0 dp on the collapse chevron in the 411 dp 2x runner, against 72-107 dp for the
         * interval chips and 78.5 dp for a session `Stop`. It therefore sits above the 34.5 dp squeezed chip
         * issue 120 shipped with, without floating arbitrarily below what correct layout produces.
         */
        private val MIN_OPERABLE_WIDTH_DP = 40.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for the scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /**
         * Cap on the flick loops: several times more than this card needs at any tested window size, so
         * the loops end on the axis stalling rather than on the cap — [scrollColumnToEnd] may spend its
         * first step running the wrong way while it learns the delta sign from the axis.
         */
        private const val MAX_SCROLL_STEPS = 120

        /**
         * How far in dp the tail loop still treats the column as "not at its end". The axis is compared
         * against this rather than zero, so the rounding of the last flick cannot spin the loop.
         */
        private const val SCROLL_END_TOLERANCE_DP = 1f

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
