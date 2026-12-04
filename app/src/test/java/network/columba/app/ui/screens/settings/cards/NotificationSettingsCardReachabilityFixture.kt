package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
 * Shared wiring for the layer-C variants of [NotificationSettingsCard] (issue 128).
 *
 * The card is a header (title, the master Switch, the collapse chevron) plus a body of exactly two nodes —
 * one hint line and the full-width "Manage Notifications" button (`NotificationSettingsCard.kt:25-60`) —
 * with no scroll container of its own. In the app it sits in the Settings screen's scrolling column
 * (`SettingsScreen.kt:329-334`, the card emitted at `:393-412`), and that is the shape rendered here, band
 * modifiers included. Its reachability contract is therefore the *first-paint* one, and stronger than
 * "reachable after scrolling": with the card expanded inside the band the user gets, the collapse chevron,
 * the master Switch and the route button must all be operable whole without scrolling at all. Every
 * mutation that grows the hint, re-arranges the header, or squeezes the button shows up either as a failed
 * containment or as a positive scroll extent on a card that needs none.
 *
 * Three controls, not two, because this card keeps a live control in its header: the master Switch stays
 * operable while the card is collapsed (`NotificationSettingsCard.kt:30-35`), so a header that drifted
 * partly out of the band would strand the one affordance the user needs most often. Its width is floored as
 * well as its height — containment is blind to a sideways squeeze, and this header packs title, switch and
 * chevron into one `Row` whose title half carries `weight(1f)` (`CollapsibleSettingsCard.kt:85-111`), which
 * is what keeps the switch from being squeezed at 2x font. The measured width behind that floor is quoted
 * on [MIN_OPERABLE_WIDTH_DP].
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against the [reachableBand] (the harness window
 * narrowed to the scroll column's own box) and against the window: clipped bounds report a half-cut control
 * as exactly the band that happens to be visible, so an action that cannot be operated whole would pass on
 * them (finding `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any
 * overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because
 * a `Column` measures each child against the height left in the band, a control squeezed to a sliver still
 * lies wholly inside it, so each control additionally carries measured size floors.
 *
 * No scroll is driven, and that is deliberate rather than unfinished: measured in both runners the card
 * leaves the column with no scroll extent at all (see [assertNothingLiesBelowTheAction]), so there is
 * nothing to close and the two scroll-driving primitives the harness has are unusable here anyway — injected
 * swipes never move a `verticalScroll` column under Robolectric 4.16.1 (finding
 * `robolectric-verticalscroll-scroll-execution.md`) and `performScrollToNode` stops as soon as a row is
 * revealed (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * The tail claim is measured from the action's own bottom edge, never from the viewport, and it branches on
 * the axis' *extent* rather than on whether an axis exists: a column that fits its band publishes
 * `ScrollAxisRange(value, maxValue = 0)`, and a bound on `maxValue - value` then reads `0` whatever sits
 * under the action while the card keeps fitting the band (the 130 datum in finding
 * `tail-bound-audit-results.md`, where that form passed 252 dp of hidden content on a sibling card). So with
 * a positive extent the claim is the in-band distance plus the axis remainder — the sum that reads the same
 * wherever a reveal stopped — and with a zero extent it is measured to the card's own container bottom, a
 * `testTag`-ed box the rig wraps the card in (the card exposes no `modifier` parameter, so the tag is
 * fixture-side and no production code changes).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font row too tall for the band.
 *
 * The runners are `NotificationSettingsCardFontScaleTest` and `NotificationSettingsCardLandscapeTest` — one
 * class per file so CI's filename-based shard discovery selects them (plan §0 rule 11).
 */
abstract class NotificationSettingsCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card with notifications on inside the band the app actually gives it, then
     * certify the window.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        renderInHostBand { notificationCard(wrapper) }
    }

    /**
     * The band [NotificationSettingsCard] has to live in, with nothing else in it: certification that the
     * frame the containment checks measure against really is this window comes from [assertFrameIsWindow].
     */
    private fun renderInHostBand(content: @Composable ColumnScope.() -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:329-334`), and that `paddingValues` is the 64 dp `TopAppBar`
                    // (`SettingsScreen.kt:302-312`). Left out, this rig would hand the card a band 64 dp
                    // taller than the user's, so a control could pass here and be stranded on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                        content = content,
                    )
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
    }

    /**
     * The card inside the box [assertNothingLiesBelowTheAction] measures its tail against.
     * `NotificationSettingsCard` takes no `modifier`, so the tag has to live on a wrapper the rig owns.
     */
    @Composable
    private fun notificationCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            Box(modifier = Modifier.testTag(CARD_CONTAINER_TAG)) {
                NotificationSettingsCard(
                    isExpanded = true,
                    onExpandedChange = {},
                    notificationsEnabled = true,
                    onNotificationsEnabledChange = {},
                    onManageClick = {},
                )
            }
        }
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another size —
     * or a box taller than the window the rule actually shows — in which case an action stranded off-screen
     * would still lie "inside the window".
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

    /** The collapse chevron: the card-chrome control that must never need a scroll. */
    protected fun assertCollapseChevronStaysInsideWindow() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse), useUnmergedTree = true)
        chevron.assertExists("the expanded card must offer a collapse action")
        assertControlReachable(chevron, "collapse chevron")
    }

    /**
     * The master Switch — this card's header control, reachable whether or not the body is open. Height and
     * width are both floored: containment alone cannot see the header's title half stealing the switch's
     * measure, and a switch squeezed to a sliver is a switch the user cannot hit at all.
     */
    protected fun assertMasterSwitchStaysInsideWindow() {
        val switch = composeRule.onNode(isToggleable())
        switch.assertExists("the expanded card must expose its master notification switch")
        assertControlReachable(switch, "master notification switch")
        val bounds = switch.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'master notification switch' measures ${width.value}dp wide at $bounds in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: the header's title half is " +
                "squeezing it out of the row, and under $MIN_OPERABLE_WIDTH_DP there is nothing to hit",
            width >= MIN_OPERABLE_WIDTH_DP,
        )
    }

    /**
     * The route affordance without any scrolling: whole inside the band, whole inside the window, tall
     * enough to press. Everything the user has to do before reaching it is already painted above it, so this
     * is where a grown hint or a larger gap strands it.
     */
    protected fun assertManageActionVisibleWithoutScrolling() {
        assertControlReachable(manageAction(), manageLabel())
    }

    /**
     * Nothing below the action but padding — measured from the action's own bottom edge to the end of the
     * content, so the reading does not depend on where the viewport happens to rest.
     *
     * Two branches, selected by the axis' extent and not by whether an axis exists at all, because both
     * readings of a fitting column make a leftover bound blind: with `maxValue = 0` (or with the axis dropped
     * entirely) `maxValue - value` is `0` no matter what sits under the action, and the card stays green up
     * to the free band plus the bound (the 130 datum in finding `tail-bound-audit-results.md`).
     *
     *  - extent > 0: the distance from the action to the end of the content is the part still visible inside
     *    the band **plus** the part the axis reports under the viewport. The terms telescope, so the sum is
     *    the same number wherever the reveal stopped, and neither term is clamped — a tail row taller than the
     *    band pays for itself with its own overhang instead of turning into a false failure (137 datum (c)).
     *  - extent == 0, measured in both runners today: the axis term cannot carry the claim, so the visible
     *    term is taken to the card's own container bottom. Anything the card grows beneath its action lives
     *    inside that box and must pay against a card-padding-sized bound; measured to the raw band foot it
     *    would count empty band and redden correct code.
     *
     * Both terms are printed separately, so a failure attributes itself.
     */
    protected fun assertNothingLiesBelowTheAction() {
        val bounds = manageAction().getUnclippedBoundsInRoot()
        // The published `ScrollAxisRange` is in pixels — `verticalScroll` publishes px offsets — so the tail
        // is converted through the display density before it meets a dp bound. Compared raw, the allowance
        // below would silently halve at xhdpi and redden a card whose action is fully visible.
        val extent = scrollExtent()
        val value = extent?.value ?: 0f
        val maxValue = extent?.maxValue ?: 0f
        if (maxValue > 0f) {
            val visibleBelowDp = reachableBand().bottom - bounds.bottom
            val hiddenBelowDp = ((maxValue - value) / density()).dp
            val belowActionDp = visibleBelowDp + hiddenBelowDp
            assertTrue(
                "after the band's tail action ('${manageLabel()}') $belowActionDp of content still lies " +
                    "below it — $visibleBelowDp between its bottom edge at ${bounds.bottom} and the foot of " +
                    "the band, plus $hiddenBelowDp under the viewport (axis at $value of $maxValue px) — in " +
                    "this ${windowWidthDp.value}x${windowHeightDp.value}dp window: at most " +
                    "$MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and screen padding may separate the card's " +
                    "last row from the end of the scrollable content",
                belowActionDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_CONTAINER_TAG).getUnclippedBoundsInRoot().bottom
            val belowActionDp = cardBottom - bounds.bottom
            assertTrue(
                "the card still holds $belowActionDp beneath its tail action ('${manageLabel()}', bottom " +
                    "edge ${bounds.bottom}) inside its own container, which ends at $cardBottom, in this " +
                    "${windowWidthDp.value}x${windowHeightDp.value}dp window (axis at $value of $maxValue px, " +
                    "so the column hides nothing under the viewport and every dp below the action belongs to " +
                    "the card): at most $MAX_TAIL_INSIDE_CARD_DP of card inset may sit below it",
                belowActionDp <= MAX_TAIL_INSIDE_CARD_DP,
            )
        }
    }

    /**
     * Non-vacuity of the whole font-scale variant: the action the checks above measured really is the
     * enlarged one. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim
     * kept passing (plan §2.1 item 1).
     *
     * `createAndroidComposeRule` permits one `setContent` per test, so the comparison happens side by side:
     * the same band holds the card twice, unscaled and scaled, and the two route actions are told apart by
     * vertical position rather than by traversal order — the unscaled card is the band's first child, so its
     * action is the upper one. The claim is ordering, never a multiple: Android's font-scale table is
     * non-linear, and `2f` renders at an effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertRouteActionGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderInHostBand {
            notificationCard { content -> content() }
            notificationCard(scaled)
        }
        val label = manageLabel()
        val actions = composeRule.onAllNodes(hasClickAction() and hasText(label, substring = false))
        val found = actions.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two '$label' actions between " +
                "them, found $found: the comparison below could otherwise measure one control twice and " +
                "call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> actions[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the '$label' action measured $enlarged tall in the lower (scaled) card and $unscaled tall in " +
                "the unscaled card above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window: the containment checks above would then be characterizing a 1x card, not the " +
                "large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    /** Whole-in-band, whole-in-window and operably tall, plus the plan's overlap check. */
    private fun assertControlReachable(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    /** The column's published scroll extent in px, or null when it publishes no vertical scroll axis. */
    private fun scrollExtent(): ScrollExtent? {
        val config =
            requireSingleScrollColumn()
                .fetchSemanticsNode("scroll column")
                .config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does not
        // publish throws — which would turn "this column cannot scroll" into a confusing crash.
        if (!config.contains(AXIS_KEY)) return null
        val axis = config[AXIS_KEY]
        return ScrollExtent(axis.value(), axis.maxValue())
    }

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
            "'$label' is ${(bounds.bottom - bounds.top).value}dp tall inside a " +
                "${(container.bottom - container.top).value}dp $containerName: at $bounds it is not wholly " +
                "inside $container, so this action cannot be operated whole in this " +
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
     * The control's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not enough
     * — once the rows above have consumed the band, `Column` measures the next child against the height
     * left, and a button squeezed that way still sits wholly inside the window with nothing of it left to
     * press.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $MIN_OPERABLE_HEIGHT_DP there is nothing to press, " +
                "even though a squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP,
        )
    }

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's own
     * box. Content that slips behind the column's top edge — under the settings app bar in this rig — is
     * neither readable nor pressable, and the window alone cannot see that.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = requireSingleScrollColumn().getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    private fun manageAction(): SemanticsNodeInteraction = composeRule.onNode(hasClickAction() and hasText(manageLabel(), substring = false))

    private fun manageLabel(): String = resText(R.string.settings_notif_card_manage)

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    /** The `ScrollAxisRange` the band publishes, in pixels. */
    private data class ScrollExtent(
        val value: Float,
        val maxValue: Float,
    )

    companion object {
        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Well below the smallest natural control height in this card — the master switch, measured 32 dp
         * tall on this rig (see [MIN_OPERABLE_WIDTH_DP]'s probe) — and far above the zero a control squeezed
         * out of the band's remaining height collapses to.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Measured on this rig by raising the floor above the real value once, so the assertion message
         * printed the offender's box: `DpRect(left=271.0.dp, top=104.0.dp, right=323.0.dp,
         * bottom=136.0.dp)` in the 411x891 window at 2x font and `DpRect(left=500.0.dp, top=104.0.dp,
         * right=552.0.dp, bottom=136.0.dp)` in the 640x320 landscape band — 52 dp wide and 32 dp tall in
         * both, because the header's title half carries `weight(1f)` and absorbs the squeeze
         * (`CollapsibleSettingsCard.kt:85-111`). Floored at a quarter of the measured width, so a switch a
         * layout change really did collapse still reddens while correct code never brushes the bound.
         */
        private val MIN_OPERABLE_WIDTH_DP = 13.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:333`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /**
         * With the card's tail action in view, only padding may still lie under the viewport: the card body's
         * own 16 dp inset (`CollapsibleSettingsCard.kt:75`), this band's bottom pad (`SCREEN_PADDING_DP`,
         * which the host composes too), and rounding from the axis' pixel units. A stranded control is a
         * whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /**
         * The zero-extent branch's bound. With the axis at rest (`axis at 0.0 of 0.0 px`, measured in both
         * runners) nothing hides under the viewport, so everything between the tail action and the card's own
         * lower edge has to be padding: measured **16.0 dp** in the 411x891 portrait runner (the
         * `CollapsibleSettingsCard` body's 16 dp bottom inset, `CollapsibleSettingsCard.kt:66-74`) and
         * **20.0 dp** in the 640x320 landscape one, where the full-width button's measured box sits 4 dp off
         * that inset. The bound leaves slack for the wider of the two, and a row grown under the action pays
         * into it in full: the 120 dp proof mutant measures **148.0 dp** here (inset + the card body's 8 dp
         * inter-row gap + the row) and reddens it.
         */
        private val MAX_TAIL_INSIDE_CARD_DP = 16.dp + 8.dp

        /** The scroll axis the band publishes once it is scrollable (`VerticalScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** The rig's own box around the card, for the zero-extent tail measurement (no production tag). */
        private const val CARD_CONTAINER_TAG = "notification-settings-card-container"
    }
}
