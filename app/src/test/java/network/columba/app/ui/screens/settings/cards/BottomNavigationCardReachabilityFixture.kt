package network.columba.app.ui.screens.settings.cards

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.navigation.NavTab
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.snapshotTree
import network.columba.app.ui.theme.ColumbaTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [BottomNavigationCard] (issue 120).
 *
 * The card is one non-lazy `Column` with no scroll container of its own; in the app it sits near the end
 * of the Settings screen's scrolling column (`SettingsScreen.kt:586`), behind eleven card composables
 * (`SettingsScreen.kt:344-575`, some of them conditional), and that is the
 * shape rendered here — band modifiers included, and a stand-in block above the card for everything the
 * page puts ahead of it. The stand-in is what makes the checks below mean something: with the card alone
 * in the frame, at 1x the whole thing fits a portrait band and every control is trivially "reachable"
 * without a user scrolling an inch. [assertCardBeginsBelowTheFold] therefore certifies before any
 * reachability claim that the card's own header is out of the band at rest, i.e. that everything measured
 * afterwards was measured at a scrolled position. The stand-in's height is a lower bound on what the real
 * page stacks above this card, not a measured value.
 *
 * So the contract is the band's: every control the card exposes must be bringable whole into it, and the
 * deepest one — the last add-chip — must be the tail of the scrollable content rather than something still
 * hidden below it.
 *
 * The controls are the card's whole touch surface: the header chevron (collapse), each shortcut row's
 * remove, move-up and move-down buttons (`onTabsChange` is their only effect and the layer-A goldens keep
 * them as text only), the pinned row's inert reorder buttons and its lock, and the add-chips. Their
 * geometry is pinned here and only here.
 *
 * Every check is four-edge containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the
 * harness window narrowed to the scroll column's own box — a row that slips under the settings app bar is
 * neither readable nor pressable, and the window alone cannot see that) and the window, plus a measured
 * height floor. Clipped bounds report a half-cut row as exactly the band that happens to be visible, so an
 * action that cannot be operated whole would pass on them (finding
 * `assert-within-window-only-requires-overlap.md`; the shared `assertWithinWindow` accepts any overlap and
 * `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because a `Column`
 * measures each child against the height left in the band, a control squeezed to a sliver still lies wholly
 * inside it, which is what the floor refuses.
 *
 * Scrolling is `performScrollToNode` plus the column's own `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): the reveal stops short — measured on
 * the sibling settings cards — so [scrollUntilInsideBand] closes the remaining distance in bounded steps,
 * in the direction the measurement says is short, with the sign convention calibrated rather than assumed
 * (finding `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). Non-vacuity is
 * measured first: the column must publish a positive scroll range, which is also what reddens a card that
 * cannot be scrolled at all.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped
 * in a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks
 * measure against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width
 * and height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over
 * a real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font row too tall for the
 * band — and this card's horizontal crowding of three add-chips is itself width-driven.
 *
 * The runners are `BottomNavigationCardFontScaleTest` and `BottomNavigationCardLandscapeTest` — one class
 * per file so CI's filename-based shard discovery selects them.
 */
abstract class BottomNavigationCardReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * Render the expanded card below the page block it follows on the Settings screen, then certify the
     * window and that the card really starts out of sight.
     *
     * [wrapper] lets a runner re-wrap the card (the font-scale variant does). [tabs] selects the bar the
     * card edits, because it decides how many shortcut rows and how many add-chips have to be reached.
     */
    protected fun renderExpandedCard(
        tabs: List<NavTab> = NavTab.DEFAULT,
        wrapper: @Composable (@Composable () -> Unit) -> Unit = { content -> content() },
    ) {
        composeRule.setContent {
            ColumbaTheme {
                Box(modifier = Modifier.fillMaxSize().testTag(HARNESS_WINDOW_TAG)) {
                    // The host's band, modifier for modifier: `SettingsScreen` lays its cards out in
                    // `Column(Modifier.fillMaxSize().padding(paddingValues).consumeWindowInsets(...)
                    // .verticalScroll(...).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between
                    // them (`SettingsScreen.kt:324-332`), and that `paddingValues` is the 64 dp
                    // `TopAppBar` (`SettingsScreen.kt:302-303`). Left out, this rig would hand the card a
                    // band 64 dp taller than the user's, so a control could pass here and be stranded on
                    // the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        // Stand-in for the eleven card composables `SettingsScreen` places above this one.
                        Box(modifier = Modifier.fillMaxWidth().height(PAGE_ABOVE_CARD_DP.dp))
                        // The card is boxed in a size-less, tag-only container so the tail claim can
                        // measure to the card's own bottom edge if the column ever publishes no scroll
                        // extent (see [assertRestsAtTheEndOfTheContent]); a `Box` with nothing but a
                        // `testTag` wraps its child exactly, so this makes the card's edge addressable
                        // without changing where anything sits.
                        Box(modifier = Modifier.testTag(CARD_UNDER_TEST_TAG)) {
                            wrapper {
                                BottomNavigationCard(
                                    isExpanded = true,
                                    onExpandedChange = {},
                                    tabs = tabs,
                                    onTabsChange = {},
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
     * Non-vacuity of the page block: at rest the card's own header must be below the band, so every
     * control the checks below measure was measured at a scrolled position and none of them passed just
     * because the rig happened to show the whole card at once.
     */
    protected fun assertCardBeginsBelowTheFold() {
        val chevron = composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse))
        chevron.assertExists("the expanded card must offer a collapse action")
        val bounds = chevron.getUnclippedBoundsInRoot()
        val band = reachableBand()
        assertTrue(
            "the card's header already rests at $bounds inside the band $band, so the rig no longer " +
                "places this card below the fold: the reachability checks would be counting controls " +
                "a user sees without scrolling anything",
            bounds.top > band.bottom,
        )
    }

    /** The collapse chevron: the card-chrome control, reached with the header. */
    protected fun assertCollapseChevronReachable() {
        assertActionReachable(
            hasContentDescription(resText(R.string.collapsible_card_collapse)),
            composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            "collapse chevron",
        )
    }

    /** Each shortcut row's three buttons: the whole `onTabsChange` surface of the editable rows. */
    protected fun assertShortcutRowButtonsReachable(tabs: List<NavTab>) {
        tabs.filterNot { it == NavTab.SETTINGS }.forEach { tab ->
            assertActionReachable(
                hasContentDescription(removeLabel(tab)),
                composeRule.onNodeWithContentDescription(removeLabel(tab)),
                "'${tabLabel(tab)}' remove button",
            )
            assertActionReachable(
                hasContentDescription(moveLabel(R.string.settings_bnav_move_up, tab)),
                composeRule.onNodeWithContentDescription(moveLabel(R.string.settings_bnav_move_up, tab)),
                "'${tabLabel(tab)}' move-up button",
            )
            assertActionReachable(
                hasContentDescription(moveLabel(R.string.settings_bnav_move_down, tab)),
                composeRule.onNodeWithContentDescription(moveLabel(R.string.settings_bnav_move_down, tab)),
                "'${tabLabel(tab)}' move-down button",
            )
        }
    }

    /**
     * The pinned Settings row: its lock and its two inert buttons. They render disabled in every state, so
     * nothing but geometry can catch one of them collapsing to nothing — and the lock is the only thing
     * telling the user why that row cannot be removed, so it must be bringable into view whole.
     *
     * The lock is a 14 dp `Icon` (`BottomNavigationCard.kt:164-169`), not a press target, so it is measured
     * with no height floor: that floor exists to catch a *control* squeezed to nothing, and applying it to
     * a deliberately small glyph would pin Material's icon size instead of behavior — a size the layer-A
     * golden already characterizes. Its two sibling buttons are controls, floor included, inert as they are.
     */
    protected fun assertPinnedSettingsRowReachable() {
        assertActionReachable(
            hasContentDescription(resText(R.string.settings_bnav_pinned)),
            composeRule.onNodeWithContentDescription(resText(R.string.settings_bnav_pinned)),
            "'${tabLabel(NavTab.SETTINGS)}' pinned lock",
            heightFloor = null,
        )
        assertActionReachable(
            hasContentDescription(moveLabel(R.string.settings_bnav_move_up, NavTab.SETTINGS)),
            composeRule.onNodeWithContentDescription(moveLabel(R.string.settings_bnav_move_up, NavTab.SETTINGS)),
            "'${tabLabel(NavTab.SETTINGS)}' move-up button",
        )
        assertActionReachable(
            hasContentDescription(moveLabel(R.string.settings_bnav_move_down, NavTab.SETTINGS)),
            composeRule.onNodeWithContentDescription(moveLabel(R.string.settings_bnav_move_down, NavTab.SETTINGS)),
            "'${tabLabel(NavTab.SETTINGS)}' move-down button",
        )
    }

    /**
     * The add-chips for the shortcuts not in the bar, each scrolled to and measured.
     *
     * Chips are the only part of this card that is squeezed *sideways*: `BottomNavigationCard.kt:114-132`
     * puts them in one `Row` with no wrap and no horizontal scroll, and a `Row` hands each child the width
     * left to it, so enlarging one chip shrinks the next: at 2x font in a 411 dp portrait window the last
     * of the three free shortcuts measures 34.5 dp wide on a card whose content is 379.5 dp (finding
     * `bottom-navigation-card-chip-row-squeezes-at-large-font.md`). Containment alone cannot see that (a
     * chip squeezed to 1 dp still lies wholly inside the band), so each chip also carries
     * [MIN_OPERABLE_CHIP_WIDTH_DP], measured; the shortcut rows above them need no such floor because their
     * buttons are fixed-size.
     */
    protected fun assertAddChipsReachable(tabs: List<NavTab>) {
        NavTab.CONFIGURABLE.filterNot { it in tabs }.forEach { tab ->
            val label = tabLabel(tab)
            val matcher = hasClickAction() and hasText(label, substring = false)
            assertActionReachable(
                matcher,
                composeRule.onNode(matcher),
                "'$label' add-chip",
                widthFloor = MIN_OPERABLE_CHIP_WIDTH_DP,
            )
        }
    }

    /**
     * The card's deepest control is the tail of the scrollable content: measured from its own bottom edge,
     * only the card's bottom inset and this band's bottom pad may separate it from the end of the content. A
     * row that grew below the last chip — or a scroll that could not be finished — fails here even though
     * every single containment check above passed, because those only ask that the chip fit where the
     * viewport happens to rest.
     *
     * This used to read `maxValue - value` alone — the content below the VIEWPORT — and call that the
     * distance below the control. It is not one (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`): the two are equal only when the reveal
     * leaves the control's bottom exactly on the foot of the band, and [scrollUntilInsideBand] stops at the
     * first position that contains the control, so a stop `g` short of the foot hides any row shorter than
     * `g + bound` under the last row — inside the viewport, invisible to the axis, and wholly contained for
     * every four-edge check. Once the last flick clamps at `value == maxValue` the axis term is `0` however
     * much content still lies under the control.
     */
    protected fun assertDeepestChipRestsAtTheScrollEnd(tabs: List<NavTab>) {
        val available = NavTab.CONFIGURABLE.filterNot { it in tabs }
        val lastFreeTab =
            requireNotNull(available.lastOrNull()) {
                "this state has no add-chip, so there is no tail to check"
            }
        val label = tabLabel(lastFreeTab)
        val column = requireSingleScrollColumn()
        val chip = composeRule.onNode(hasClickAction() and hasText(label, substring = false))
        column.performScrollToNode(hasText(label, substring = false))
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, chip)

        assertWithinWindow(chip)
        assertContainedInBand(chip, "'$label' add-chip")
        assertContainedInWindow(chip, "'$label' add-chip")
        assertOperableHeight(chip, "'$label' add-chip", MIN_OPERABLE_HEIGHT_DP)
        assertOperableWidth(chip, "'$label' add-chip", MIN_OPERABLE_CHIP_WIDTH_DP)

        assertRestsAtTheEndOfTheContent(
            column,
            chip,
            "'$label' add-chip",
            MAX_TAIL_BELOW_DEEPEST_ACTION_DP,
            MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ACTION_DP,
        )
    }

    /**
     * How far [node]'s own bottom edge sits from the end of the scrollable content — the card's bottom inset
     * and this band's bottom pad here, and nothing else — which containment at wherever the reveal happened
     * to stop cannot see. It is the sum of two terms: the part of the [reachableBand] still under the
     * control, and the part the published axis reports as under the viewport. Their sum is the distance from
     * the control to the end of the content, so it is the same number wherever the scroll stopped, with the
     * reveal's overshoot simply moving the length from one term to the other (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`).
     *
     * Both terms print separately, because they fail for different reasons: a non-zero axis term means the
     * flick loop never reached the end of the range, so the control was measured mid-content; an in-band term
     * over the bound while the axis reads `value == maxValue` — where a reveal of a card's tail lands, the
     * tail being within one 48 dp flick of the content end — means content really does lie between the
     * control's bottom edge and the end of the content.
     *
     * The in-band term is deliberately not clamped at zero (137 datum (c)): a control taller than the band
     * overhangs the foot on its own account, and collapsing that overhang would push the whole complaint onto
     * the axis term and redden correct code instead of degrading the measurement the way the layout does.
     *
     * The branch is on the axis' **extent**, never on the axis's mere presence: a `verticalScroll` column
     * whose content fits its band publishes either no `VerticalScrollAxisRange` or one with `maxValue = 0`
     * depending on the Compose version (findings
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md` and
     * `tail-check-must-measure-from-control-edge-not-viewport.md` §second audit), and in that state the end of
     * the content is the card's own bottom edge, not the foot of the band: measured to the foot the term
     * counts the empty band under the card and reddens correct code — 367.5 dp on the unmutated card in the
     * 411x891 dp runner of the second audit. With no extent the whole page is visible, so what is left to
     * claim is the card-internal one: the deepest control must be the card's last row, measured to
     * [CARD_UNDER_TEST_TAG]. The [assertActionReachable] precondition already requires `maxValue > 0` for
     * every control this class reaches, so the two-term branch is the live one here; the card-edge branch is
     * what the claim becomes if a shorter card or a taller band ever makes that precondition false.
     *
     * The axis is published in pixels (`verticalScroll` publishes px offsets), so it is converted through the
     * display density before being compared with a dp bound. The host column is a plain `verticalScroll` and
     * not a lazy list, so every child has been measured and `maxValue` is exact rather than extrapolated
     * (contrast finding `mutation-proofs-invisible-to-bounds-and-axis.md` §2).
     */
    private fun assertRestsAtTheEndOfTheContent(
        column: SemanticsNodeInteraction,
        node: SemanticsNodeInteraction,
        label: String,
        maxBelowContentEndDp: Dp,
        maxInsideCardBelowDp: Dp,
    ) {
        val controlBottom = node.getUnclippedBoundsInRoot().bottom
        val axis = SCROLL_AXIS.find(column.snapshotTree())
        val value = axis?.groupValues?.get(1)?.toFloatOrNull() ?: 0f
        val maxValue = axis?.groupValues?.get(2)?.toFloatOrNull() ?: 0f
        if (maxValue > 0f) {
            val bandBottom = reachableBand().bottom
            val inBandBelow = bandBottom - controlBottom
            val hiddenBelow = ((maxValue - value) / density()).dp
            assertTrue(
                "$label ends at $controlBottom inside a band that stops at $bandBottom: " +
                    "${inBandBelow.value}dp of the band and ${hiddenBelow.value}dp of still-unscrolled " +
                    "content lie below it (axis $value of $maxValue px), so " +
                    "${(inBandBelow + hiddenBelow).value}dp separates the control's bottom edge from the end " +
                    "of the scrollable content where at most $maxBelowContentEndDp of card inset and screen " +
                    "padding may in this ${windowWidthDp}x$windowHeightDp window",
                inBandBelow + hiddenBelow <= maxBelowContentEndDp,
            )
        } else {
            val cardBottom = composeRule.onNodeWithTag(CARD_UNDER_TEST_TAG).getUnclippedBoundsInRoot().bottom
            val insideCardBelow = cardBottom - controlBottom
            assertTrue(
                "$label ends at $controlBottom and its card at $cardBottom while the column publishes " +
                    "${axis?.groupValues?.get(2) ?: "no"} scroll extent at all, so the whole page is visible " +
                    "and only the card's own body can lie under its deepest control: $insideCardBelow of card " +
                    "lies there, where at most $maxInsideCardBelowDp of bottom inset may in this " +
                    "${windowWidthDp}x$windowHeightDp window",
                insideCardBelow <= maxInsideCardBelowDp,
            )
        }
    }

    /**
     * Scroll the card band to [matcher], close any distance the reveal leaves, then require the found node
     * whole inside the reachable band, whole inside the window, and — for [heightFloor] non-null, i.e. for
     * anything the user presses — tall enough to press. The shared [assertWithinWindow] runs too: it is
     * what the plan prescribes, and it catches overflow on the clipped bounds the containment checks skip.
     */
    private fun assertActionReachable(
        matcher: SemanticsMatcher,
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp? = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = null,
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
        composeRule.waitForIdle()
        scrollUntilInsideBand(column, node)
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        if (heightFloor != null) {
            assertOperableHeight(node, label, heightFloor)
        }
        if (widthFloor != null) {
            assertOperableWidth(node, label, widthFloor)
        }
    }

    /**
     * `performScrollToNode` reveals the target row and stops — measured on the sibling settings cards, a
     * switch there still straddled the foot of the 272 dp band by 6.5 dp after it, the shape issue 115
     * recorded (`compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`). There is no
     * `performScroll(DpOffset)` in compose-ui-test 1.11.2, so the remaining distance is closed the way a
     * user's next flick closes it: fire the column's own `ScrollBy` semantics action until the control lies
     * wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving,
     * so a control that no scroll position can bring inside still fails, on the containment assertions
     * that follow, with the position it reached in the message.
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

    /** The column's current offset in px, or null when it publishes no vertical scroll axis. */
    private fun scrollOffset(): Float? {
        val config =
            composeRule
                .onNode(hasScrollAction())
                .fetchSemanticsNode("scroll column")
                .config
        // `SemanticsConfiguration` has `get`/`contains` but no `getOrNull`, and reading a key it does
        // not publish throws — which would turn "this column cannot scroll" into a confusing crash.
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
            "expected exactly one scrolling column around the card, found $found: the containment " +
                "checks below would not know which viewport to measure against",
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
     * The action's own height, measured: [floor] or more. Containment alone is not enough — once the rows
     * above have consumed the band, `Column` measures the next child against the height left, and a button
     * squeezed that way still sits wholly inside the window with nothing of it left to press.
     */
    private fun assertOperableHeight(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor there is nothing to " +
                "press, even though a squeezed box still lies wholly inside the window",
            height >= floor,
        )
    }

    /**
     * The action's own width, measured: [floor] or more. For the parts of this card a `Row` squeezes
     * horizontally, the partner assertion to [assertOperableHeight]: containment proves the chip is inside
     * the band, this proves some of it is left to aim at.
     */
    private fun assertOperableWidth(
        node: SemanticsNodeInteraction,
        label: String,
        floor: Dp,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $floor there is nothing to press, even " +
                "though a squeezed chip still lies wholly inside the band",
            width >= floor,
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

    protected fun tabLabel(tab: NavTab): String = resText(tab.labelRes)

    private fun removeLabel(tab: NavTab): String = resText(R.string.settings_bnav_remove, tabLabel(tab))

    private fun moveLabel(
        id: Int,
        tab: NavTab,
    ): String = resText(id, tabLabel(tab))

    private fun dpNear(
        actual: Dp,
        expected: Dp,
    ): Boolean = kotlin.math.abs((actual - expected).value) <= CONTAINMENT_TOLERANCE_DP.value

    companion object {
        /**
         * Height of the stand-in block above the card, in dp. A lower bound on what `SettingsScreen`
         * stacks there (eleven card composables, several taller than this one, some conditional), chosen so the card's header is
         * out of the tallest band these runners use — [assertCardBeginsBelowTheFold] reddens if that ever
         * stops being true.
         */
        private const val PAGE_ABOVE_CARD_DP = 800

        /** `ScrollAxisRange(value=…, maxValue=…)` as the column publishes it in the semantics tree. */
        private val SCROLL_AXIS =
            Regex(
                """VerticalScrollAxisRange = 'ScrollAxisRange\(value=([0-9.]+), maxValue=([0-9.]+)""",
            )

        /** The scroll axis the column publishes once it is scrollable (`ScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /** Well under every control's natural 24-48 dp, well above a squeezed row's zero. */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Narrowest add-chip that still exists as a target. Measured at 2x font in this window the last
         * chip lands at **34.5 dp** wide (`DpRect(left=345.0, right=379.5)`, on a card whose content is
         * 379.5 dp): the `Row` squeezes it instead of wrapping, so its label stacks into narrow lines and
         * the node measures ~300 dp tall. That squeeze is a pre-existing defect, recorded in
         * `findings/bottom-navigation-card-chip-row-squeezes-at-large-font.md`, not this harness's to fix.
         * Flooring at the measured width would freeze the defect as the contract, and flooring above it
         * would redden these tests on correct code — so the floor sits far below what the layout produces
         * today and far above the zero the squeeze tends toward, which is what "a chip a user can still
         * aim at" means without pretending the card is comfortable.
         */
        private val MIN_OPERABLE_CHIP_WIDTH_DP = 24.dp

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
         * How far the card's deepest control may sit from the end of the scrollable content, measured from the
         * control's own bottom edge: the card body's own 16 dp inset (`CollapsibleSettingsCard.kt:75`), this
         * band's bottom pad (`SCREEN_PADDING_DP`, which the host composes too), and rounding from the axis'
         * pixel units to dp. Measured on correct code, both terms printed by a probe run with this bound at
         * `0.dp`: **32.0 dp** in the 411x835 dp runner at 2x font (`inBand 0.0 + axis 32.0`) and **40.0 dp**
         * in the 640x272 dp runner (`inBand 0.0 + axis 40.0`, where the add-chip row ends 8 dp lower against
         * the card's edge), so the bound is the larger measurement plus 8 dp — the old `16 + 16 + 8` constant
         * sat exactly on the landscape measurement, with no rounding headroom at all. A row that grew below
         * the control is a whole row tall (the 32 dp row of this PR's mutation proofs: 80.0 / 88.0 dp), so a
         * bound this tight still reddens one — and unlike the viewport-only number it reddens one however far
         * the reveal stopped short of the content end.
         */
        private val MAX_TAIL_BELOW_DEEPEST_ACTION_DP = 40.dp + 8.dp

        /**
         * The same claim in the state where the column reports no extent, measured to the card's own bottom
         * edge instead of the content end: the card body's 16 dp bottom inset plus rounding. The band's own
         * bottom pad is deliberately not budgeted here, because this measurement stops at the card's edge.
         */
        private val MAX_TAIL_INSIDE_CARD_BELOW_DEEPEST_ACTION_DP = 16.dp + 8.dp

        /** This rig's card container, so the zero-extent branch can measure to the card's own bottom edge. */
        private const val CARD_UNDER_TEST_TAG = "bottom-navigation-card-under-test"

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"
    }
}
