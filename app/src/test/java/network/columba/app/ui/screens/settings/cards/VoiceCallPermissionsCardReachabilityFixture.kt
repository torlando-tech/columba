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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import kotlin.math.abs

/**
 * Shared wiring for the layer-C variants of [VoiceCallPermissionsCard] (issue 134).
 *
 * The card is one non-lazy `Column` body inside a Material `Card` with no scroll container of its own; in
 * the app it sits in the Settings screen's scrolling column (`SettingsScreen.kt:324-334`, the card emitted
 * at `:416-420`), and that is the shape rendered here, band modifiers included. Its touch surface is the
 * header chevron, the master `Switch`, and one `Open Settings` button per still-missing permission
 * (`VoiceCallPermissionsCard.kt:168-183`, `:311-322`), so every claim is geometric and the state is fixed
 * to all-permissions-missing — the richest action set the card can render.
 *
 * Two windows, two honest claims, stated separately rather than blended into one "reachable" verb:
 *
 *  - [assertCardBodyFullyVisibleAtRest] — phone portrait at 2x font: the band must publish **no** positive
 *    scroll extent and all three actions must already lie whole inside it. Reading the axis rather than
 *    `assertIsDisplayed` on each label is what makes this falsifiable: a body that grows past the band
 *    publishes a range, and this reddens instead of quietly becoming a scroll test (finding
 *    `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`).
 *  - [assertEveryActionReachableByScrolling] + [assertDeepestActionRestsAtTheScrollEnd] — short landscape,
 *    where the same body overflows the band: the column must publish a positive range (non-vacuity), each
 *    action must be bringable whole into the band, and the deepest one must sit at the end of the
 *    scrollable content rather than still below it.
 *
 * Every check is four-edge containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the
 * harness window narrowed to the scroll column's own box — a row that slips under the settings app bar is
 * neither readable nor pressable, and the window alone cannot see that) and the window, plus measured size
 * floors. Clipped bounds report a half-cut control as exactly the band that happens to be visible, so an
 * action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared [assertWithinWindow] accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floors refuse; the switch is floored on width as well, since containment is
 * blind to a sideways squeeze.
 *
 * Scrolling is the column's own `ScrollBy` semantics action, in bounded steps, never injected swipes
 * (finding `robolectric-verticalscroll-scroll-execution.md`). Neither `performScrollToNode` nor a per-node
 * `performScrollTo` is used: this card's three actions share one label, so a matcher cannot address the
 * second and third, and revealing a node with `performScrollTo` measured out at minutes per control under
 * Robolectric — enough to make one landscape test a five-minute run. [scrollUntilInsideBand] drives the
 * axis directly, in the direction the measurement says is short, calibrating the delta's sign from the
 * first flick that moves it and probing the opposite direction once when a delta clamps at the range's end
 * and so looks exactly like a refusal
 * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`).
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font paragraph too tall for the
 * band.
 *
 * Composition runs with `mainClock.autoAdvance = false` and advances exactly the card's initial 500 ms
 * poll: the poll ends in an unbounded `delay(3000)` loop (`VoiceCallPermissionsCard.kt:88-96`) which
 * `waitForIdle()` would pump forever with auto-advance on (plan §2.1 item 5, WAVES busy-state recipe).
 * Without that advance the body is the spinner branch and there would be no action to measure at all.
 *
 * The runners are `VoiceCallPermissionsCardFontScaleTest` and `VoiceCallPermissionsCardLandscapeTest` — one
 * class per file so CI's filename-based shard discovery selects them (plan §0 rule 11).
 */
abstract class VoiceCallPermissionsCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /** All three permissions denied: every row renders its description and its settings action. */
    protected val permissions = VoiceCallPermissionsCardState()
    private val recorder = VoiceCallPermissionsCardRecorder()

    @Before
    fun installSeams() {
        permissions.stubConstructedHelper()
    }

    @After
    fun removeSeams() {
        permissions.clearSeams()
    }

    /**
     * Render the expanded, permission-missing card in the band the Settings screen gives it, then certify
     * the window. [wrapper] lets a runner re-wrap the card (the font-scale variant does).
     */
    protected fun renderExpandedCard(wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() }) {
        renderBand(listOf(wrapper))
    }

    /**
     * The host band — `SettingsScreen`'s card column and nothing else — holding one card per entry of
     * [cards]. One `setContent` per test is what the rule allows, so the font-scale non-vacuity comparison
     * puts both copies in this single composition and tells them apart by position.
     */
    private fun renderBand(cards: List<@Composable (@Composable () -> Unit) -> Unit>) {
        permissions.applyPermissionShadow(composeRule.activity)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between them
                    // (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp `TopAppBar`
                    // (`SettingsScreen.kt:302-311`). Left out, this rig would hand the card a band 64 dp
                    // taller than the user's, so a control could pass here and be stranded on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        cards.forEach { wrapper -> wrapper { recorder.Card() } }
                    }
                }
            }
        }
        composeRule.mainClock.advanceTimeBy(INITIAL_POLL_DELAY_MS)
        composeRule.waitForIdle()
        assertFrameIsWindow()
        if (cards.size == 1) {
            assertEquals(
                "the permission-missing state must render one settings action per permission row, or the " +
                    "reachability checks below would be measuring a shorter card than the one being extracted",
                PERMISSION_ACTION_COUNT,
                actionButtons().size,
            )
        }
    }

    /**
     * The measured window, before any reachability claim: the tagged frame must be present exactly once,
     * must measure the size this variant states, and must coincide with the composition root.
     *
     * Without this the containment assertions below could measure a box its parent coerced to another size
     * — or a box taller than the window the rule actually shows — in which case an action stranded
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
            "the harness window $frame does not coincide with the composition root $root, so assertions " +
                "against it are not assertions about the window the rule shows",
            dpNear(frame.left, root.left) &&
                dpNear(frame.top, root.top) &&
                dpNear(frame.right, root.right) &&
                dpNear(frame.bottom, root.bottom),
        )
    }

    /**
     * The header's two controls, at the scroll position the user meets the card at — none. This card keeps
     * a live control in its header: the master Switch is operable whether or not the body is open, so a
     * header that drifted partly out of the band would strand the one affordance the user needs most often.
     */
    protected fun assertHeaderControlsReachableAtRest() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse), useUnmergedTree = true)
        chevron.assertExists("the expanded card must offer a collapse action")
        assertControlReachable(chevron, "collapse chevron")

        val switch = composeRule.onNode(isToggleable())
        switch.assertExists("the expanded card must expose its voice-call switch")
        assertControlReachable(switch, "voice-call switch")
        val width = switch.getUnclippedBoundsInRoot().let { it.right - it.left }
        assertTrue(
            "'voice-call switch' measures ${width.value}dp wide at " +
                "${switch.getUnclippedBoundsInRoot()} in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: the header's title half is squeezing it out of the row, " +
                "and under $MIN_OPERABLE_SWITCH_WIDTH_DP there is nothing to hit",
            width >= MIN_OPERABLE_SWITCH_WIDTH_DP,
        )
    }

    /**
     * The portrait claim, in two parts, because they are different claims:
     *
     *  1. **No control may be under the fold at rest.** Measured from the deepest action's own edges
     *     against [reachableBand], exactly as `findings/tail-check-must-measure-from-control-edge-not-viewport.md`
     *     requires — a scroll extent says how much is under the viewport, not how much is under a control.
     *  2. **What may hang below is the card's own trailing padding**, and only up to
     *     [MAX_TAIL_BELOW_DEEPEST_ACTION_DP] of it. That allowance is a padding bound, so it is applied to
     *     the axis extent with the control check already established above it, never instead of that check:
     *     on its own it would let a grown body hide behind the fold while the variant still claimed no
     *     scrolling was needed.
     */
    protected fun assertCardBodyFullyVisibleAtRest() {
        val extent = scrollExtent()
        val leftoverDp = if (extent == null) 0f else (extent.maxValue - extent.value) / density()
        val deepest = actionButtons().last()
        val bounds = deepest.getUnclippedBoundsInRoot()
        val band = reachableBand()
        assertTrue(
            "the deepest 'Open Settings' action rests at $bounds while the band of this " +
                "${windowWidthDp.value}x$windowHeightDp window is $band: this variant claims the card is " +
                "reachable without scrolling, so no control may start below the fold",
            containedBy(band, bounds),
        )
        assertTrue(
            "the column hosting the card has ${leftoverDp}dp of content under the viewport " +
                "(axis ${extent?.value ?: 0f} of ${extent?.maxValue ?: 0f}px) in this " +
                "${windowWidthDp.value}x$windowHeightDp window: every control is above the fold " +
                "(asserted just above), so the only thing allowed below it is the card's own trailing " +
                "padding, and $MAX_TAIL_BELOW_DEEPEST_ACTION_DP is the allowance for card plus screen " +
                "padding — more than that means the body grew under the last action",
            leftoverDp <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP.value,
        )
        actionButtons().forEachIndexed { index, button -> assertControlReachable(button, "action #$index") }
    }

    /**
     * The overflow claim, used by the runner whose band is too short for the card: the column must publish a
     * positive range (non-vacuity), then each action must arrive whole inside the band after the closing
     * `ScrollBy` flicks.
     */
    protected fun assertEveryActionReachableByScrolling() {
        val extent =
            requireNotNull(scrollExtent()) {
                "the column hosting the card publishes no VerticalScrollAxisRange, so nothing in this " +
                    "${windowWidthDp.value}x$windowHeightDp window needed scrolling and the scroll-to " +
                    "checks below would prove nothing"
            }
        assertTrue(
            "the column hosting the card reports a zero scroll range (axis $extent) in this " +
                "${windowWidthDp.value}x$windowHeightDp window, so the scroll-to checks below would prove " +
                "nothing about reachability",
            extent.maxValue - extent.value > 0f,
        )
        val column = requireSingleScrollColumn()
        actionButtons().forEachIndexed { index, button ->
            scrollUntilInsideBand(column, button)
            assertControlReachable(button, "action #$index")
        }
    }

    /**
     * The card's deepest action is the tail of the scrollable content: with it brought into the band, only
     * card and screen padding may still lie below it. A row that grew under the last permission's button —
     * or a scroll that could not be finished — fails here even though every single containment check above
     * passed, because those only ask that a control fit once the viewport rests.
     *
     * The measure is geometric, not scroll-dependent (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`): the leftover axis extent alone answers
     * "how much is under the fold", not "how much is under the control", and a correction loop that stops
     * `g` short of the foot leaves room for a row shorter than `g + bound` to hide under the tail. The
     * distance is therefore taken from the CONTROL's lower edge and split into its two terms, which are
     * printed separately because they mean different things: a large in-band term means the reveal stopped
     * short (a rig problem), a large below-fold term means content grew under the tail (a product problem).
     *
     * The published `ScrollAxisRange` is in pixels (`verticalScroll` publishes px offsets), so the axis is
     * converted through the display density before it meets a dp bound. This column is a plain
     * `verticalScroll`, not a lazy list, so every child has been measured and `maxValue` is exact rather
     * than extrapolated.
     */
    protected fun assertDeepestActionRestsAtTheScrollEnd() {
        val column = requireSingleScrollColumn()
        val deepest = actionButtons().last()
        scrollUntilInsideBand(column, deepest)
        val bounds = deepest.getUnclippedBoundsInRoot()
        val inBandBelow = (reachableBand().bottom - bounds.bottom).coerceAtLeast(0.dp)
        val axis =
            requireNotNull(scrollExtent()) { "the column hosting the card published no VerticalScrollAxisRange" }
        val hiddenBelow = ((axis.maxValue - axis.value) / density()).dp
        assertTrue(
            "after bringing the deepest 'Open Settings' action into view ${inBandBelow.value}dp of content " +
                "is still visible below it inside the band and ${hiddenBelow.value}dp lies under the " +
                "viewport (action $bounds, band ${reachableBand()}, axis at ${axis.value} of " +
                "${axis.maxValue}px): at most $MAX_TAIL_BELOW_DEEPEST_ACTION_DP of card and screen padding " +
                "may lie below the deepest control in this ${windowWidthDp.value}x$windowHeightDp window",
            inBandBelow + hiddenBelow <= MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
        )
    }

    /**
     * Non-vacuity of the font-scale variant: the actions the checks above measured really are the enlarged
     * ones. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim
     * kept passing (plan §2.1 item 1).
     *
     * The rule permits one `setContent` per test, so the comparison happens side by side: the same band
     * holds the card twice, unscaled and scaled, and the two copies of an action are told apart by vertical
     * position rather than traversal order — the unscaled card is the band's first child. The claim is
     * ordering, never a multiple: Android's font-scale table is non-linear, and `2f` renders at an effective
     * ~1.7x (plan §2.1 item 2).
     */
    protected fun assertLayoutGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        renderBand(listOf({ content -> content() }, scaled))
        val actions = composeRule.onAllNodes(voiceCallPermActionButton())
        val found = actions.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer " +
                "$PERMISSION_ACTION_COUNT settings actions between them, found $found: the comparison " +
                "below could otherwise measure one control twice and call it font scale",
            found == PERMISSION_ACTION_COUNT * 2,
        )
        val boxes = (0 until found).map { index -> actions[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val firstCard = boxes.take(PERMISSION_ACTION_COUNT).maxOf { it.bottom - it.top }
        val secondCard = boxes.takeLast(PERMISSION_ACTION_COUNT).maxOf { it.bottom - it.top }
        assertTrue(
            "the tallest settings action measured $secondCard in the lower (scaled) card and $firstCard in " +
                "the unscaled card above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window: the containment checks would then be characterizing a 1x card, not the large-font " +
                "one this variant claims to measure",
            secondCard > firstCard,
        )
    }

    /** Whole inside the band, whole inside the window, tall enough to press — at wherever it rests. */
    private fun assertControlReachable(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        assertWithinWindow(node)
        assertContained(node, reachableBand(), label, "reachable band")
        assertContained(node, composeRule.onNodeWithTag(HARNESS_WINDOW_TAG).getUnclippedBoundsInRoot(), label, "window")
        assertOperableSize(node, label)
    }

    private fun actionButtons(): List<SemanticsNodeInteraction> = voiceCallPermActionButtonsByPosition(composeRule)

    /**
     * Close the distance the measurement says is open, with the column's own `ScrollBy` semantics action, in
     * bounded steps — never injected swipes.
     *
     * The sign convention of a `ScrollBy` delta (offset versus gesture) is calibrated rather than assumed: a
     * layer-C failure must mean "this layout strands a control", never "compose-ui-test changed a
     * convention". A flick that moves the axis nothing is ambiguous, because that is also what a delta
     * clamped at the start or the end of the range looks like — measured here on the landscape variant at
     * scroll offset 0, where the wrong sign produced exactly zero movement twice and the loop gave up with
     * `axis at 0.0 of 392.0px` — so the opposite direction is probed exactly once per control, and the sign
     * is taken from that probe if it moved. A flick that moves the control away from the band is undone
     * immediately and counts as a stall, so the loop cannot wander to the far end and oscillate there: two
     * stalls end it, and the containment assertions then fail fast with the position reached in the message.
     */
    private fun scrollUntilInsideBand(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
    ) {
        val stepPx = SCROLL_STEP_DP.value * density()
        var steps = 0
        var stalled = 0
        var probed = false
        while (steps < MAX_SCROLL_STEPS) {
            val band = reachableBand()
            val bounds = node.getUnclippedBoundsInRoot()
            if (containedBy(band, bounds)) {
                return
            }
            val wanted = if (bounds.bottom > band.bottom) 1f else -1f
            val before = scrollOffset() ?: 0f
            var moved = flick(column, wanted * advanceSign, stepPx)
            steps++
            if (moved == 0f && !probed) {
                probed = true
                moved = flick(column, -wanted * advanceSign, stepPx)
                steps++
                if (moved != 0f && (moved > 0f) == (wanted > 0f)) {
                    advanceSign = -advanceSign
                }
            }
            when {
                moved == 0f -> stalled++
                (moved > 0f) != (wanted > 0f) -> {
                    advanceSign = -advanceSign
                    val landed = scrollOffset() ?: before
                    flick(column, (before - landed) / stepPx, stepPx)
                    stalled++
                }
                else -> stalled = 0
            }
            if (stalled >= 2) {
                return
            }
        }
    }

    /**
     * One `ScrollBy` flick of [stepPx] in [direction]; returns the axis movement it produced, in px.
     *
     * `ScrollBy` performs its scroll in a coroutine launched on the composition's scope, so the movement
     * materialises only once the frame clock runs. With [renderBand]'s `autoAdvance = false` busy-state
     * recipe a bare `waitForIdle` therefore reads the axis back exactly where it started, in BOTH
     * directions, which is indistinguishable from a refused delta: measured here as `axis at 0.0 of
     * 392.0px` after flicks of ±96 px. Advance the clock past the launched scroll before measuring.
     */
    private fun flick(
        column: SemanticsNodeInteraction,
        direction: Float,
        stepPx: Float,
    ): Float {
        val settleMs = 120L
        val before = scrollOffset() ?: 0f
        column.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, direction * stepPx) }
        composeRule.mainClock.advanceTimeBy(settleMs)
        composeRule.waitForIdle()
        return (scrollOffset() ?: 0f) - before
    }

    /**
     * The band scrolled content can actually rest in: the tagged window narrowed to the scroll column's own
     * box. A row that slips behind the column's top edge — under the settings app bar in this rig — is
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

    /** The column's published scroll range in px, or null when it publishes no vertical scroll axis. */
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

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? = scrollExtent()?.value

    /**
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version reads
     * the delta as the gesture instead (whose positive direction moves content back). Calibrated on the
     * first flick that moves the axis.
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
                "${windowWidthDp.value}x$windowHeightDp window",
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
     * The control's own height and width, measured: at least [MIN_OPERABLE_HEIGHT_DP] x
     * [MIN_OPERABLE_WIDTH_DP]. Containment alone is not enough — once the rows above have consumed the band,
     * `Column` measures the next child against the height left, and a button squeezed that way still sits
     * wholly inside the window with nothing of it left to press. The width floor is the sideways analogue:
     * this card's header packs title, switch and chevron into one `Row`, and a squeezed control cannot be
     * hit even though its box is contained.
     */
    private fun assertOperableSize(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${height.value}dp tall x ${width.value}dp wide at $bounds in this " +
                "${windowWidthDp.value}x${windowHeightDp.value}dp window: under " +
                "$MIN_OPERABLE_HEIGHT_DP x $MIN_OPERABLE_WIDTH_DP there is nothing to press, even though a " +
                "squeezed box still lies wholly inside the window",
            height >= MIN_OPERABLE_HEIGHT_DP && width >= MIN_OPERABLE_WIDTH_DP,
        )
    }

    /** Display density, for reading the pixel-valued scroll axis beside dp bounds. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    protected fun resText(id: Int): String = harnessResText(id)

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    /** The `ScrollAxisRange` the band publishes, in pixels. */
    private data class ScrollExtent(
        val value: Float,
        val maxValue: Float,
    )

    companion object {
        /** `VoiceCallPermissionsCard.kt:79` — the first poll's delay, advanced before any measuring. */
        private const val INITIAL_POLL_DELAY_MS = 600L

        /** Microphone, overlay, full-screen: the action count the denied state must render. */
        private const val PERMISSION_ACTION_COUNT = 3

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Well below the smallest natural control height in this card — the full-screen status row measured
         * in the portrait runner, and the master switch at 32 dp in the sibling rig with the identical
         * header structure (`NotificationSettingsCardReachabilityFixture` records 52x32 dp) — and far above
         * the zero a control squeezed out of the band's remaining height collapses to.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /** Same argument as [MIN_OPERABLE_HEIGHT_DP] for the width of a header control. */
        private val MIN_OPERABLE_WIDTH_DP = 13.dp

        /**
         * Measured on this rig by raising the floor above the real value once, so the assertion message
         * printed the offender's box: `DpRect(left=271.0.dp, top=122.0.dp, right=323.0.dp,
         * bottom=154.0.dp)` in the 411x891 window at 2x font and `DpRect(left=500.0.dp, top=104.0.dp,
         * right=552.0.dp, bottom=136.0.dp)` in the 640x320 landscape band — 52 dp wide and 32 dp tall in
         * both, because the header's title half carries `weight(1f)` (`VoiceCallPermissionsCard.kt:136-152`)
         * and absorbs the squeeze. Floored at a quarter of the measured width, so a switch a layout change
         * really did collapse still reddens while correct code never brushes the bound.
         */
        private val MIN_OPERABLE_SWITCH_WIDTH_DP = 13.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column (`SettingsScreen.kt:331`). */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for [scrollUntilInsideBand], in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /** Cap on [scrollUntilInsideBand]: far more than the distance to any control of this card. */
        private const val MAX_SCROLL_STEPS = 60

        /**
         * With the card's deepest control in view, only padding may still lie under it: the card body's own
         * 16 dp inset (`VoiceCallPermissionsCard.kt:127`), this band's bottom pad (`SCREEN_PADDING_DP`,
         * which the host composes too), and rounding from the axis' pixel units to dp. A stranded control is
         * a whole row tall, so a bound this tight still reddens one.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 16.dp + SCREEN_PADDING_DP + 8.dp

        /** The scroll axis the band publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
