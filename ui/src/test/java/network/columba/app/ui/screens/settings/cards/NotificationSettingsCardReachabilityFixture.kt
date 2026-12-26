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
import androidx.compose.ui.test.SemanticsMatcher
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.model.NotificationPrivacyLevel
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.R
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared wiring for the layer-C variants of [NotificationSettingsCard].
 *
 * The card is a header (title row, master Switch, collapse chevron) plus an expanded body that now
 * embeds the notification preference surface: the permission warning card, the per-type switches (with
 * the indented announce sub-options) and the message privacy chooser. In the app it sits in the Settings
 * screen's scrolling column, and that is the shape rendered here, band modifiers included. The body is
 * taller than the band in every tested window, so the reachability contract is the band's: the header
 * controls stay reachable at rest, and every embedded control (privacy-level row, warning action, type
 * switch) must be bringable whole into the window — with the deepest clickable action lying inside the
 * band once the scroll is at its stop rather than content the scroll walks past.
 *
 * Scrolling uses the node's own `performScrollTo` plus the column's `ScrollBy` semantics action, never
 * injected swipes (see `findings/robolectric-verticalscroll-scroll-execution.md` and
 * `findings/compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so the residual a
 * `performScrollTo` leaves is closed in bounded steps with the delta sign calibrated from the axis rather
 * than assumed (`findings/scrollby-delta-sign-at-scroll-start-looks-like-the-end.md`). The scroll is
 * measured, not assumed: [assertCardOverflowsTheBand] states non-vacuity before any reachability claim.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag; [assertFrameIsWindow] proves that box
 * measures the width and height the runner claims and coincides with the composition root.
 *
 * The runners are `NotificationSettingsCardFontScaleTest` and `NotificationSettingsCardLandscapeTest` —
 * one class per file so CI's filename-based shard discovery selects them (plan §0 rule 11).
 */
abstract class NotificationSettingsCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the card at its fullest — notifications on, permission blocked (the warning card and its
     * action compose), announce notifications on (the indented sub-options compose), and the "Name only"
     * privacy level — inside the band the app gives it, then certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderFullestCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme { HostBandColumn { wrapper { composeFullestCard() } } }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * Non-vacuity of the font-scale variant: the paragraph the scaled run measures must actually be
     * taller than its unscaled twin. Robolectric's legacy renderer stubs `Paint.measureText`, so a
     * missing [GraphicsMode.Mode.NATIVE] would lay out at 1x while every containment claim kept
     * passing. Both fullest cards are composed in one host band at the same width; the unscaled one
     * is the upper card and the scaled wrapper's one is the lower, and the privacy paragraph appears
     * in both with bounds that can be compared directly.
     */
    protected fun assertPrivacyParagraphGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                HostBandColumn {
                    composeFullestCard()
                    scaled { composeFullestCard() }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()

        val matches = composeRule.onAllNodes(hasText(resText(R.string.message_privacy_body), substring = false))
        val found = matches.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled and scaled fullest cards to each expose the privacy paragraph, " +
                "found $found: the comparison below could otherwise measure one node twice and " +
                "call it font scale",
            found == 2,
        )
        val rects =
            matches
                .fetchSemanticsNodes()
                .indices
                .map { matches[it].getUnclippedBoundsInRoot() }
                .sortedBy { it.top }
        val unscaled = rects[0]
        val scaledRect = rects[1]
        assertTrue(
            "the scaled card must sit below the unscaled one in the host band " +
                "(upper card $unscaled, lower card $scaledRect)",
            scaledRect.top > unscaled.top,
        )
        val unscaledHeight = unscaled.bottom - unscaled.top
        val scaledHeight = scaledRect.bottom - scaledRect.top
        assertTrue(
            "the privacy paragraph must grow with font scale: unscaled height $unscaledHeight dp, " +
                "scaled height $scaledHeight dp at $unscaled / $scaledRect; equal heights mean the " +
                "scaled wrapper no longer affects this variant's layout",
            scaledHeight > unscaledHeight,
        )
    }

    /** The host's band, modifier for modifier: `SettingsScreen` lays its cards out in ... */
    @Composable
    private fun HostBandColumn(content: @Composable () -> Unit) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .testTag(HARNESS_WINDOW_TAG),
        ) {
            // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
            // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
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
                content()
            }
        }
    }

    /** The card at its fullest: every embedded section composed with its conditional content present. */
    @Composable
    private fun composeFullestCard() {
        NotificationSettingsCard(
            isExpanded = true,
            onExpandedChange = {},
            notificationsEnabled = true,
            onNotificationsEnabledChange = {},
            notificationPermissionBlocked = true,
            notificationPermissionPermanentlyDenied = false,
            onNotificationPermissionAction = {},
            privacyLevel = NotificationPrivacyLevel.NAME_ONLY,
            onPrivacyLevelChange = {},
            receivedMessage = true,
            onReceivedMessageToggle = {},
            receivedMessageFavorite = true,
            onReceivedMessageFavoriteToggle = {},
            heardAnnounce = true,
            onHeardAnnounceToggle = {},
            announceDirectOnly = true,
            onAnnounceDirectOnlyToggle = {},
            announceExcludeTcp = true,
            onAnnounceExcludeTcpToggle = {},
            bleConnected = false,
            onBleConnectedToggle = {},
            bleDisconnected = false,
            onBleDisconnectedToggle = {},
        )
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
     */
    private fun assertFrameIsWindow() {
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        assertTrue(
            "the harness window measured ${(frame.right - frame.left)}x${(frame.bottom - frame.top)}, " +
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
     * Non-vacuity, stated rather than assumed: the full body must not fit the band, so every check below
     * measures a scroll rather than a card that happened to sit inside the window.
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
            composeRule.onNode(hasClickAction() and hasText(resText(R.string.settings_notif_card_title), substring = false)),
            "card title row",
            clickable = true,
            atRest = true,
        )
        assertReachableWhole(
            composeRule.onAllNodes(isToggleable())[0],
            "master notification switch",
            clickable = true,
            atRest = true,
        )
    }

    /** The permission warning's action button, reachable after scrolling into the expanded body. */
    protected fun assertPermissionWarningActionReachable() {
        assertReachableWhole(
            composeRule.onNode(hasClickAction() and hasText(resText(R.string.notif_perm_grant), substring = false)),
            "permission warning action",
            clickable = true,
        )
    }

    /** The three privacy-level rows of the chooser inside the message privacy section, in declaration order. */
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
     * Every per-type switch row — the five base rows plus the two indented announce sub-options, plus the
     * master switch in the header: eight `Switch`es in declaration order.
     */
    protected fun assertTypeRowsReachable() {
        val switches = composeRule.onAllNodes(isToggleable())
        switches.assertCountEquals(TYPE_SWITCH_COUNT)
        for (index in 1 until TYPE_SWITCH_COUNT) {
            assertReachableWhole(switches[index], "notification type switch #$index", clickable = true)
            assertWidthFloor(switches[index], "notification type switch #$index")
        }
        assertWidthFloor(switches[0], "master notification switch")
    }

    /**
     * The deepest clickable action inside the band at the end of the scroll, and the tail of the
     * scrollable content, measured from the control's own edge plus the axis remainder — the bound that
     * still sees content grown under the tail when the axis reads zero.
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
        // The last section's rows sit beside a multi-line text column, so a row's deepest edge can be
        // its description text below the clickable control, not the control's own bottom. Measure the
        // last row from the deepest content edge so font-grown rows cannot hide under the tail.
        val textNodes = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
        val deepestContentBottom =
            textNodes
                .fetchSemanticsNodes()
                .indices
                .map { textNodes[it].getUnclippedBoundsInRoot().bottom }
                .fold(deepestBounds.bottom) { acc, bottom -> if (bottom > acc) bottom else acc }
        val visibleBelowDp = (reachableBand().bottom - deepestContentBottom).coerceAtLeast(0.dp)
        val hiddenBelowDp = residualDp(column).dp
        val belowActionDp = visibleBelowDp + hiddenBelowDp
        assertTrue(
            "after the scroll is at its end, $belowActionDp of content lies below the card's last row " +
                "edge (deepest clickable action bottom ${deepestBounds.bottom}, deepest content bottom " +
                "$deepestContentBottom; $visibleBelowDp between that edge and the foot of the band, " +
                "$hiddenBelowDp still under the viewport): at most $MAX_TAIL_BELOW_DEEPEST_ROW of card, " +
                "row and screen padding may separate the card's last row from the end of the scrollable " +
                "content in this $windowWidthDp x $windowHeightDp window",
            belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ROW,
        )
    }

    /**
     * Scroll [node] into view if anything still lies below the viewport, then require it whole inside the
     * reachable band, whole inside the window, and large enough to operate or read.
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
     * Flick the column to its end, judged by the axis rather than by assumption. A step that fails to
     * advance the axis while distance remains means [advanceSign] points the wrong way, so it is reversed
     * and the same distance retried.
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

    /** Close the distance the reveal leaves by firing the column's own `ScrollBy` semantics action. */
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

    /** The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's box. */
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

    /** Calibrated on the first flick that moves the axis rather than assumed. */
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

    private fun assertContainedInBand(
        node: SemanticsNodeInteraction,
        label: String,
    ) = assertContained(node, reachableBand(), label, "reachable band")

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

    private fun assertWidthFloor(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_SWITCH_WIDTH_DP there is nothing to hit",
            width >= MIN_SWITCH_WIDTH_DP,
        )
    }

    private fun levelName(level: NotificationPrivacyLevel): String = resText(level.displayNameRes)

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

        /** Well under every control's measured height, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** Material's minimum interactive width — the narrowest control this card composes. */
        private val MIN_OPERABLE_WIDTH_DP = 40.dp

        /** The master and type switches measure ~52 dp wide; floored at a quarter so a squeeze reddens. */
        private val MIN_SWITCH_WIDTH_DP = 13.dp

        /** Master switch plus the five base rows plus the two indented announce sub-options. */
        private const val TYPE_SWITCH_COUNT = 8

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column. */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for the scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on the flick loops: several times more than this card needs at any tested window size. */
        private const val MAX_SCROLL_STEPS = 120

        /** How far in dp the tail loop still treats the column as "not at its end". */
        private const val SCROLL_END_TOLERANCE_DP = 1f

        /** `NotificationTypeItem`'s `padding(vertical = 4.dp)` beneath the row's text column. */
        private val ROW_VERTICAL_PADDING_DP = 4.dp

        /**
         * How much card, row and screen padding may separate a row's deepest content edge from the end
         * of the scrollable content: the card's 16 dp inset, the row's 4 dp bottom padding and screen
         * padding, with 8 dp of slack.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ROW = 16.dp + ROW_VERTICAL_PADDING_DP + SCREEN_PADDING_DP + 8.dp

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
