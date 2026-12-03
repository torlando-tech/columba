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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import kotlin.math.abs

/**
 * Shared wiring for the layer-C variants of [MessageDeliveryRetrievalCard] (issue 126).
 *
 * The card is one non-lazy `Column` inside `CollapsibleSettingsCard` with no scroll container of its own; in
 * the app it sits in the Settings screen's scrolling column (`SettingsScreen.kt:325-332`), which is the shape
 * rendered here, band modifiers included. Its expanded body is the longest of the settings cards:
 * delivery-method button, retry toggle, two relay radio rows, the relay form (view-all button plus a
 * destination-hash field, a nickname field and a `Set as Relay` button), a manage-preferred button, the
 * retrieval block with five interval chips and `Sync Now`, the size block with six chips, and the sort row.
 * So the contract is the band's: every control must be bringable whole into it, and the deepest one must be
 * the tail of the scrollable content rather than something still hidden below it.
 *
 * The rendered state is the card's worst case: `isAutoSelect = false` with `currentRelayName = null`, the only
 * combination that renders the whole manual-relay form — every other branch replaces rows with something
 * shorter (the relay card, or the waiting-for-announces hint). `lastSyncTimestamp` is null deliberately: that
 * row is driven by `rememberLifecycleTickerMillis`, whose `while (enabled) delay(...)` loop
 * (`LifecycleTicker.kt:26-35`) is the shape plan §2.1 item 5 forbids around an interaction test, and dropping
 * it removes one line of content, which is the direction that makes the remaining claims harder rather than
 * easier. `isSyncing` stays false for the reason issue 116 recorded: an indeterminate
 * `CircularProgressIndicator` never lets the composition settle.
 *
 * Every check is four-edge containment on `getUnclippedBoundsInRoot`, against the [reachableBand] (the harness
 * window narrowed to the scroll column's own box) and against the window: clipped bounds report a half-cut row
 * as exactly the band that happens to be visible, so an action that cannot be operated whole would pass on
 * them (finding `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any
 * overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a
 * `Column` measures each child against the height left in the band, a control squeezed to a sliver still lies
 * wholly inside it, so each action additionally carries a measured height floor. The chip groups live in
 * `FlowRow`s, which wrap rather than squeeze, so no sideways floor is needed here (contrast issue 120's `Row`
 * of `FilterChip`s).
 *
 * Scrolling is `performScrollToNode` plus the band's own `ScrollBy` semantics action, never injected swipes
 * (finding `robolectric-verticalscroll-scroll-execution.md`): `performScrollToNode` reveals the target and
 * stops short (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so
 * [scrollUntilInsideBand] closes the remaining distance in bounded steps, in the direction the measurement
 * says is short, with the sign convention calibrated rather than assumed. The scroll target is always an
 * unambiguous text matcher — the row label a switch sits beside, never the role — because the card has three
 * switches and six identically-shaped chips. Non-vacuity is measured first: the band must publish a positive
 * scroll range, which is also what reddens a card that cannot be scrolled at all.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped in a
 * `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure against
 * is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and height the
 * runner claims and that its bounds coincide with the composition root. `ComposeUiHarness.withWindowHeightDp`
 * is not used: it pins the width at 640 dp, and the extra width over a real phone (411 dp) removes exactly the
 * wrapping pressure that makes a 2x-font row too tall for the band. The band itself carries [BAND_TAG] rather
 * than being located by `hasScrollAction()` alone, because this card's manual-relay form contains two
 * `OutlinedTextField`s and the checks must not have to guess which scrollable node is the page.
 *
 * The runners are `MessageDeliveryRetrievalCardFontScaleTest` and
 * `MessageDeliveryRetrievalCardLandscapeTest` — one class per file so CI's filename-based shard discovery
 * selects them.
 */
abstract class MessageDeliveryRetrievalCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card in its worst-case state inside the band the app actually gives it, then
     * certify the window. [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between them
                    // (`SettingsScreen.kt:325-332`), and that `paddingValues` is the 64 dp `TopAppBar`
                    // (`SettingsScreen.kt:302-315`). Left out, this rig would hand the card a band 64 dp
                    // taller than the user's, so a control could pass here and be stranded on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP)
                                .testTag(BAND_TAG),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        wrapper {
                            MessageDeliveryRetrievalCard(
                                isExpanded = true,
                                onExpandedChange = {},
                                defaultMethod = "direct",
                                tryPropagationOnFail = false,
                                currentRelayName = null,
                                currentRelayHops = null,
                                isAutoSelect = false,
                                onMethodChange = {},
                                onTryPropagationToggle = {},
                                onAutoSelectToggle = {},
                                onAddManualRelay = { _, _ -> },
                                autoRetrieveEnabled = true,
                                retrievalIntervalSeconds = 3600,
                                lastSyncTimestamp = null,
                                isSyncing = false,
                                onAutoRetrieveToggle = {},
                                onIntervalChange = {},
                                onSyncNow = {},
                                onViewMoreRelays = {},
                                onManagePropagationNodes = {},
                                incomingMessageSizeLimitKb = 1024,
                                onIncomingMessageSizeLimitChange = {},
                                sortMessagesBySentTime = false,
                                onSortMessagesBySentTimeToggle = {},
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
     * The measured window, before any reachability claim: the tagged frame must be present exactly once, must
     * measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another size — or
     * a box taller than the window the rule actually shows — in which case an action stranded off-screen would
     * still lie "inside the window".
     */
    private fun assertFrameIsWindow() {
        val frame = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val root = composeRule.onNode(isRoot()).getUnclippedBoundsInRoot()
        assertTrue(
            "the harness window measured ${(frame.right - frame.left)}x${frame.bottom - frame.top}, " +
                "not the ${windowWidthDp}x$windowHeightDp this variant claims (root $root): the " +
                "reachability numbers below would describe a different screen than the qualifier asks for",
            dpNear(frame.right - frame.left, windowWidthDp) &&
                dpNear(frame.bottom - frame.top, windowHeightDp),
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
        val chevron =
            composeRule.onNodeWithContentDescription(
                resText(R.string.collapsible_card_collapse),
                useUnmergedTree = true,
            )
        chevron.assertExists("the expanded card must offer a collapse action")
        assertWithinWindow(chevron)
        assertContainedInBand(chevron, "collapse chevron")
        assertContainedInWindow(chevron, "collapse chevron")
        assertOperableHeight(chevron, "collapse chevron")
    }

    /** Delivery-method button, retry switch and both relay radio rows. */
    protected fun assertDeliveryMethodControlsReachable() {
        assertTextActionReachable(resText(R.string.settings_delivery_direct))
        assertSwitchReachable(RETRY_SWITCH_INDEX, resText(R.string.settings_delivery_retry_title), "retry switch")
        assertTextActionReachable(resText(R.string.settings_delivery_auto_select))
        assertTextActionReachable(resText(R.string.settings_delivery_use_specific))
    }

    /** The manual-relay form, the manage-preferred entry point and the retrieval block. */
    protected fun assertRelayFormAndRetrievalControlsReachable() {
        assertTextActionReachable(resText(R.string.settings_delivery_view_all))
        assertTextActionReachable(resText(R.string.settings_delivery_hash_label))
        assertTextActionReachable(resText(R.string.settings_delivery_nickname_label))
        assertTextActionReachable(resText(R.string.settings_delivery_set_relay))
        assertTextActionReachable(resText(R.string.settings_delivery_manage_preferred))
        assertSwitchReachable(
            AUTO_RETRIEVE_SWITCH_INDEX,
            resText(R.string.settings_delivery_auto_retrieve),
            "auto-retrieve switch",
        )
        INTERVAL_CHIP_LABELS.forEach { label -> assertTextActionReachable(label) }
        assertIndexedTextActionReachable(
            resText(R.string.settings_delivery_custom),
            INTERVAL_CUSTOM_CHIP_INDEX,
            CUSTOM_CHIP_COUNT,
            "retrieval-interval Custom chip",
        )
        assertTextActionReachable(resText(R.string.settings_delivery_sync_now))
    }

    /** The size-limit block and the sort row, which is the card's deepest control. */
    protected fun assertSizeLimitAndSortControlsReachable() {
        SIZE_CHIP_LABELS.forEach { label -> assertTextActionReachable(label) }
        assertTextActionReachable(resText(R.string.settings_delivery_unlimited))
        assertIndexedTextActionReachable(
            resText(R.string.settings_delivery_custom),
            SIZE_CUSTOM_CHIP_INDEX,
            CUSTOM_CHIP_COUNT,
            "size-limit Custom chip",
        )
        assertSwitchReachable(SORT_SWITCH_INDEX, resText(R.string.settings_delivery_sort_sender), "sort switch")
    }

    /**
     * The card's deepest control must still be operable once the content is fully scrolled: the band is
     * flicked to the end of its scroll range and there the sort switch must lie whole inside the reachable
     * band, whole inside the window, and no shorter than the height floor.
     *
     * Inside the viewport is not the whole claim — a switch that fits there says nothing about whether it is
     * still the last thing in the content, so the check also measures what lies **under** it at the end of
     * the scroll: the distance from the switch's bottom edge to the bottom of the reachable band. Only
     * padding may fill that distance, so a row added below the sort row reddens this whether or not it is
     * tall enough to push the switch out of the viewport: mutation M4 (a 900 dp block) is the coarse case,
     * and branch `harness/msg-delivery-card-mutE` (a 40 dp row, which leaves both controls inside the band)
     * is the short one the bound catches.
     *
     * The axis must also be at its maximum, because "inside the viewport at the end" is only a claim if the
     * scroll really finished. The axis is published in pixels and the edges in dp, so each is compared in
     * its own unit and the leftover is computed in dp.
     */
    protected fun assertSortToggleRestsAtTheScrollEnd() {
        val band = requireBand()
        val switch = requireSwitchAt(SORT_SWITCH_INDEX)
        val (value, maxValue) = scrollToEnd(band)

        assertWithinWindow(switch)
        assertContainedInBand(switch, "sort switch")
        assertContainedInWindow(switch, "sort switch")
        assertOperableHeight(switch, "sort switch")

        assertTrue(
            "the flick loop stopped at $value of $maxValue px instead of the band's end, so the sort " +
                "switch was measured somewhere in the middle of the content in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: a tail claim needs the end",
            maxValue - value <= AT_SCROLL_END_TOLERANCE_PX,
        )

        val bandBottom = reachableBand().bottom
        val switchBottom = switch.getUnclippedBoundsInRoot().bottom
        val leftoverDp = (bandBottom - switchBottom).value
        assertTrue(
            "at the end of the scroll the sort switch's bottom edge sits at $switchBottom inside a band " +
                "that ends at $bandBottom, leaving ${leftoverDp}dp of content under the viewport: at most " +
                "$MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and band padding may remain below the card's " +
                "deepest control in this ${windowWidthDp.value}x${windowHeightDp.value}dp window, so a row " +
                "added below the sort row cannot pass for padding",
            leftoverDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP.value,
        )
    }

    private fun assertTextActionReachable(label: String) {
        val matcher = hasText(label, substring = false)
        assertActionReachable(matcher, requireSingle(matcher, "'$label'"), "'$label'")
    }

    /**
     * A control whose label is shared with the same control in another section: exactly [expectedCount]
     * nodes must exist or the index would silently point at the wrong section, and the scroll target is that
     * label — the flick loop then closes whatever distance the reveal left.
     */
    private fun assertIndexedTextActionReachable(
        label: String,
        index: Int,
        expectedCount: Int,
        name: String,
    ) {
        val matcher = hasText(label, substring = false)
        assertActionReachable(matcher, requireAt(matcher, index, expectedCount, name), name)
    }

    private fun assertSwitchReachable(
        index: Int,
        rowLabel: String,
        name: String,
    ) = assertActionReachable(hasText(rowLabel, substring = false), requireSwitchAt(index), name)

    /**
     * Scroll the band to [scrollMatcher], close any distance the reveal leaves, then require the node whole
     * inside the reachable band, whole inside the window, and tall enough to press. The shared
     * [assertWithinWindow] runs too: it is what the plan prescribes, and it catches overflow on the clipped
     * bounds the containment checks skip.
     */
    private fun assertActionReachable(
        scrollMatcher: SemanticsMatcher,
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val band = requireBand()
        val extent =
            SCROLL_AXIS
                .find(band.snapshotTree())
                ?.groupValues
                ?.get(2)
                ?.toFloatOrNull()
        assertTrue(
            "the column holding the card publishes no positive scroll range (got $extent) in this " +
                "${windowWidthDp}x$windowHeightDp window, so the '$label' checks below would prove " +
                "nothing about reachability",
            extent != null && extent > 0f,
        )

        band.performScrollToNode(scrollMatcher)
        composeRule.waitForIdle()
        scrollUntilInsideBand(band, node)
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableHeight(node, label)
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a switch
     * there still straddled the foot of the band by 6.5 dp after it. There is no `performScroll(DpOffset)` in
     * compose-ui-test 1.11.2, so the remaining distance is closed the way a user's next flick closes it: fire
     * the band's own `ScrollBy` semantics action until the control lies wholly inside [reachableBand]. Bounded
     * by [MAX_SCROLL_STEPS] and stopped once the axis stops moving, so a control that no scroll position can
     * bring inside still fails, on the containment assertions that follow, with the position it reached in the
     * message.
     */
    private fun scrollUntilInsideBand(
        band: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        val stepPx = SCROLL_STEP_DP.value * density()
        ensureAdvanceSign(band)
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS) {
            val reachable = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            if (containedBy(reachable, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > reachable.bottom) 1f else -1f
            val before = scrollOffset(band) ?: 0f
            flick(band, wanted * advanceSign * stepPx)
            steps++
            val moved = (scrollOffset(band) ?: 0f) - before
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
     * Advance the band to the end of its content and return the published `ScrollAxisRange` as
     * `(value, maxValue)` in px. The end is recognised the only way compose-ui-test 1.11.2 allows — the axis
     * stops moving — and returning the axis is what keeps the caller honest: a tail assertion measured before
     * the scroll finished is no tail assertion at all.
     *
     * The direction is measured by [ensureAdvanceSign] before the loop runs: a wrong sign that clamps against
     * the head would report the start of the content as its end, and the tail claim below would be measured
     * against the top of the card.
     */
    private fun scrollToEnd(band: SemanticsNodeInteraction): Pair<Float, Float> {
        val stepPx = SCROLL_STEP_DP.value * density()
        ensureAdvanceSign(band)
        var steps = 0
        var stalled = 0
        while (steps < MAX_SCROLL_STEPS && stalled < STALLS_AT_SCROLL_END) {
            val before = scrollOffset(band) ?: 0f
            flick(band, advanceSign * stepPx)
            steps++
            val moved = (scrollOffset(band) ?: 0f) - before
            when {
                moved > 0f -> stalled = 0
                moved < 0f -> advanceSign = -advanceSign
                else -> stalled++
            }
        }
        val (value, maxValue) = requireScrollAxis(band)
        assertTrue(
            "the column holding the card publishes no positive scroll range (maxValue=$maxValue) in this " +
                "${windowWidthDp}x$windowHeightDp window, so a claim about its deepest control would " +
                "prove nothing",
            maxValue > 0f,
        )
        return value to maxValue
    }

    /** The band's published `ScrollAxisRange`, or a failure naming the missing property. */
    private fun requireScrollAxis(band: SemanticsNodeInteraction): Pair<Float, Float> {
        val axis =
            requireNotNull(SCROLL_AXIS.find(band.snapshotTree())) {
                "the column hosting the card published no VerticalScrollAxisRange"
            }
        return axis.groupValues[1].toFloat() to axis.groupValues[2].toFloat()
    }

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's own
     * box. A row that slips behind the column's top edge — under the settings app bar in this rig — is neither
     * readable nor pressable, and the window alone cannot see that.
     */
    private fun reachableBand(): DpRect {
        val window = composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot()
        val scroller = composeRule.onNodeWithTag(BAND_TAG).getUnclippedBoundsInRoot()
        return DpRect(
            left = maxOf(window.left, scroller.left),
            top = maxOf(window.top, scroller.top),
            right = minOf(window.right, scroller.right),
            bottom = minOf(window.bottom, scroller.bottom),
        )
    }

    /**
     * The band's current scroll offset in px, read from the `VerticalScrollAxisRange` the printer shows.
     *
     * Not read from the node's `SemanticsConfiguration`: the tagged Column carries the scroll semantics and the
     * `testTag` in the same modifier chain, and in this Compose version the config the test framework hands
     * back for that node does not include the axis — every read came back absent, which the loops below would
     * report as "the axis stopped moving" and turn a nine-dp shortfall into a false stranding. The printer's
     * tree is the same source the non-vacuity check uses, so both agree.
     */
    private fun scrollOffset(band: SemanticsNodeInteraction): Float? {
        val axis = SCROLL_AXIS.find(band.snapshotTree()) ?: return null
        return axis.groupValues[1].toFloatOrNull()
    }

    /** One `ScrollBy` semantics flick of [deltaPx] — the way a user's next drag moves the column. */
    private fun flick(
        band: SemanticsNodeInteraction,
        deltaPx: Float,
    ) {
        band.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, deltaPx) }
        composeRule.waitForIdle()
    }

    /**
     * `+1` when a positive `ScrollBy` delta advances the band toward its end, `-1` when this version reads the
     * delta as the gesture instead (whose positive direction moves content back). Decided by
     * [ensureAdvanceSign], never by assumption.
     */
    private var advanceSign = -1f

    private var advanceSignMeasured = false

    /**
     * Decide [advanceSign] by measurement, once per test, before any loop depends on it.
     *
     * Both scroll loops stop when the axis stops moving, which is also exactly what a wrong sign looks like
     * where the axis is clamped: at the head of the content a backward flick moves nothing, so a loop that
     * guessed the convention concludes the band cannot scroll and the containment assertion reddens a control
     * sitting a few dp past the foot of the band — a false stranding in a correct layout, and the first
     * control of the first landscape test is always one the reveal left unscrolled.
     *
     * Two probes settle it from any position: fire `+step`, and fire `-step` only if the axis refused to
     * move; the sign of the delta that did move it is the convention. A band that moves neither way
     * contradicts the positive-extent check every caller runs first, so it fails here rather than
     * mis-attributing a layout.
     */
    private fun ensureAdvanceSign(band: SemanticsNodeInteraction) {
        if (advanceSignMeasured) {
            return
        }
        val stepPx = SCROLL_STEP_DP.value * density()
        val start = scrollOffset(band) ?: 0f
        flick(band, stepPx)
        var delta = (scrollOffset(band) ?: 0f) - start
        if (delta == 0f) {
            flick(band, -stepPx)
            delta = (scrollOffset(band) ?: 0f) - start
        }
        assertTrue(
            "flicking the column a step each way changed its scroll offset by $delta in this " +
                "${windowWidthDp}x$windowHeightDp window, so this rig cannot tell which end of the content " +
                "its scroll axis is at and no reachability claim here would mean anything",
            delta != 0f,
        )
        advanceSign = if (delta > 0f) 1f else -1f
        advanceSignMeasured = true
    }

    /** The scrolling column around the card: tagged by this rig, and the only node that is both tagged and scrollable. */
    private fun requireBand(): SemanticsNodeInteraction {
        val bands = composeRule.onAllNodes(hasScrollAction() and hasTestTag(BAND_TAG))
        val found = bands.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one scrolling column around the card, found $found: the containment checks " +
                "below would not know which viewport to measure against",
            found == 1,
        )
        return bands[0]
    }

    private fun requireSingle(
        matcher: SemanticsMatcher,
        label: String,
    ): SemanticsNodeInteraction {
        val nodes = composeRule.onAllNodes(matcher)
        val found = nodes.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly one node for $label (matcher $matcher), found $found in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: the reachability checks need " +
                "one node to measure",
            found == 1,
        )
        return nodes[0]
    }

    private fun requireAt(
        matcher: SemanticsMatcher,
        index: Int,
        expectedCount: Int,
        label: String,
    ): SemanticsNodeInteraction {
        val nodes = composeRule.onAllNodes(matcher)
        val found = nodes.fetchSemanticsNodes().size
        assertTrue(
            "expected exactly $expectedCount nodes matching $matcher, found $found, to locate $label: " +
                "index $index would silently point at the wrong control or the wrong section",
            found == expectedCount && index < found,
        )
        return nodes[index]
    }

    /**
     * The card's switches in composition order — retry-via-relay, auto-retrieve, sort-by-sender's-time —
     * located by the role `Modifier.toggleable` publishes, because none of them carries a testTag. The count
     * guard is what makes an index mean what it says.
     */
    private fun requireSwitchAt(index: Int): SemanticsNodeInteraction =
        requireAt(
            SWITCH_ROLE_MATCHER,
            index,
            SWITCH_COUNT,
            "switch #$index of retry / auto-retrieve / sort",
        )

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
     * The action's own height, measured: [MIN_OPERABLE_HEIGHT_DP] or more. Containment alone is not enough —
     * once the rows above have consumed the band, `Column` measures the next child against the height left, and
     * a button squeezed that way still sits wholly inside the window with nothing of it left to press.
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

    protected fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /** Every Material 3 `Switch` publishes this role; none of this card's other controls does. */
        private val SWITCH_ROLE_MATCHER = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)

        /** Retry-via-relay, auto-retrieve, sort-by-sender's-time — in composition order. */
        private const val SWITCH_COUNT = 3

        private const val RETRY_SWITCH_INDEX = 0

        private const val AUTO_RETRIEVE_SWITCH_INDEX = 1

        private const val SORT_SWITCH_INDEX = 2

        /** The interval chips' hardcoded labels (`MessageDeliveryRetrievalCard.kt:440-463`). */
        private val INTERVAL_CHIP_LABELS = listOf("1h", "3h", "6h", "12h")

        /** The size chips whose labels are literals in the card (`MessageDeliveryRetrievalCard.kt:560-584`). */
        private val SIZE_CHIP_LABELS = listOf("1 MB", "5 MB", "10 MB", "25 MB")

        /** Both custom chips print the same label, so the sections are told apart by tree order. */
        private const val CUSTOM_CHIP_COUNT = 2

        private const val INTERVAL_CUSTOM_CHIP_INDEX = 0

        private const val SIZE_CUSTOM_CHIP_INDEX = 1

        /** `ScrollAxisRange(value=…, maxValue=…)` as the band publishes it in the semantics tree. */
        private val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's natural 24-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for the two scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on the scroll loops: more than this card needs at any tested window size. */
        private const val MAX_SCROLL_STEPS = 60

        /** [scrollToEnd] stops once the axis has failed to move across this many flicks in a row. */
        private const val STALLS_AT_SCROLL_END = 2

        /**
         * A scroll counts as finished once the axis `value` is within this many px of its maximum: the axis is
         * pixel-quantised, so a fraction of a pixel is rounding rather than content nobody can reach.
         */
        private const val AT_SCROLL_END_TOLERANCE_PX = 2f

        /**
         * What may lie under the card's deepest control at the end of the scroll: nothing but padding.
         *
         * Measured, not derived. With nothing below the sort row the leftover is 66.5 dp in the 411x891
         * 2x-font runner (switch bottom edge `824.5.dp`, band bottom `891.0.dp`) and at most 40 dp in the
         * 640x320 short runner. A 40 dp row below the sort row — branch
         * `harness/msg-delivery-card-mutE` — makes it 118.5 dp and 92.0 dp, and both runners fail. Any real
         * addition (a 32 dp chip, or a 32 dp switch row plus the 8 dp between rows) lands past this bound
         * even from the tightest baseline, while the slack up to it is what the card's own trailing padding
         * needs.
         *
         * Chosen by measurement rather than by summing named insets: this card's body carries more trailing
         * padding than the `16 dp + SCREEN_PADDING_DP + 8.dp` formula the BatteryOptimizationCard fixture
         * derives for its band, and an assertion that guesses the layout's padding reports the guess, not
         * the layout.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 80.dp

        /** This rig's own tag on the scrolling column, so [requireBand] cannot land on a text field. */
        private const val BAND_TAG = "columba-ui-harness-band"

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
