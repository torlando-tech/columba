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
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import network.columba.app.ui.theme.CustomTheme
import network.columba.app.ui.theme.PresetTheme
import network.columba.app.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * Shared wiring for the layer-C variants of [ThemeSelectionCard] (issue 133).
 *
 * The card is one non-lazy `Column` inside `CollapsibleSettingsCard`, with no scroll container of its own;
 * in the app it sits in the Settings screen's scrolling column (`SettingsScreen.kt:325-332`) and that is the
 * shape rendered here, band modifiers included. Its body is description, three mode chips, eight built-in
 * chips, the custom-theme row when there are custom themes, the selected theme's description and a
 * `ThemeColorPreview` row (`ThemeSelectionCard.kt:68-151`) — and the chip rows are `FlowRow`s, so they add
 * wrapped lines as the labels grow rather than squeezing sideways. That makes the band's contract the
 * scrolled one: every control the card exposes must be bringable wholly into the window, and the deepest
 * one must lie inside the band at the end of the scroll rather than something the scroll walks past.
 *
 * The controls are the card's whole touch surface: the title half of the header and the collapse chevron,
 * the header's "Custom Themes" route button (which lives in `headerAction`, `ThemeSelectionCard.kt:56-66`,
 * and so stays painted above a folded body), the three mode chips, the eight built-in chips and the custom
 * row. Every one of those is a real production control reached through its published semantics; the layer-A
 * goldens keep the labels as text and nothing about geometry, so geometry is pinned here and only here.
 *
 * Every check is containment on `getUnclippedBoundsInRoot` against both the [reachableBand] (the harness
 * window narrowed to the scroll column's own box) and the window: clipped bounds report a half-cut row as
 * exactly the band that happens to be visible, so an action that cannot be operated whole would pass on them
 * (finding `assert-within-window-only-requires-overlap.md`; the shared `assertWithinWindow` accepts any
 * overlap and `ComposeUiHarness.kt` is Phase-0-owned, so the strict version lives here — both run). Because
 * a `Column` inside a scrolling column measures each child against the height left, a control squeezed to a
 * sliver still lies wholly inside the band, so each action also carries a measured size floor; the chips
 * carry a width floor as well, since a squeezed chip label is invisible to containment of any kind (issue
 * 120's last chip of a non-wrapping `Row` landed at 34.5 dp). The measured numbers behind both floors are
 * quoted on [MIN_OPERABLE_HEIGHT_DP] and [MIN_OPERABLE_WIDTH_DP].
 *
 * Scrolling is the node's own `performScrollTo` plus the column's `ScrollBy` semantics action, never injected
 * swipes (finding `robolectric-verticalscroll-scroll-execution.md`): `performScrollTo` resolves the scroll
 * ancestor for that specific node and stops short, leaving the residual a user's next flick closes (finding
 * `compose-ui-test-scrollto-node-stops-short-and-scrollby-flick-works.md`), so [scrollUntilInsideBand]
 * closes it in bounded steps, in the direction the measurement says is short, with the sign convention
 * calibrated rather than assumed. The scroll is measured, not required: a plain `verticalScroll` publishes no
 * axis when its content fits, and requiring one reddens correct code on a short card (finding
 * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`), so the scrolled and at-rest branches
 * end in the same four-edge containment plus the floors. Non-vacuity is stated instead by
 * [assertCardOverflowsTheBand], which the scrolled checks call first.
 *
 * **Window:** the device shape comes from each runner's `@Config` qualifier and the composition is wrapped in
 * a `fillMaxSize` box carrying the reserved harness window tag, so the box the containment checks measure
 * against is *the* window the rule shows — [assertFrameIsWindow] proves that box measures the width and
 * height the runner claims and that its bounds coincide with the composition root.
 * `ComposeUiHarness.withWindowHeightDp` is not used: it pins the width at 640 dp, and the extra width over a
 * real phone (411 dp) removes exactly the wrapping pressure that makes a 2x-font chip row too tall for the
 * band.
 *
 * The runners are `ThemeSelectionCardFontScaleTest` and `ThemeSelectionCardLandscapeTest` — one class per
 * file so CI's filename-based shard discovery selects them (plan §0 rule 11).
 */
abstract class ThemeSelectionCardReachabilityFixture {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    /** Width of the window this variant renders in, as the runner's device qualifier sets it. */
    protected abstract val windowWidthDp: Dp

    /** Height of the window this variant renders in, as the same qualifier yields it. */
    protected abstract val windowHeightDp: Dp

    /**
     * How far this variant's window may separate the card's deepest clickable from the end of the
     * scrollable content, and its `Preview:` row from that same end. Each is the distance
     * [assertRestsAtTheEndOfTheContent] measures on unmutated code in that variant, plus 8dp of slack —
     * what legitimately lies under the deepest clickable is the selected theme's description and preview
     * lines, and how many lines those are is a function of the window and the font scale, so the two
     * variants measured 189.0dp / 112.0dp and 48.0dp / 40.0dp respectively. One shared number would have to
     * cover the larger window and would then be loose enough in the smaller one to hide a row the smaller
     * window can see; each runner states its own.
     */
    protected abstract val maxTailBelowDeepestActionDp: Dp

    /** See [maxTailBelowDeepestActionDp]: the same bound for the card's last content row. */
    protected abstract val maxTailBelowLastContentRowDp: Dp

    /**
     * Render the expanded card at its fullest — two custom themes offered with one of them selected, dark
     * appearance forced — inside the band the app gives it, then certify the window.
     *
     * This is deliberately the content-fullest state and not a minimal one: it composes all three chip rows
     * (mode, built-in, custom) plus the description and preview lines, which is what makes the card taller
     * than either window, so the reachability claims below are about a real scroll rather than about a card
     * that happened to fit. [wrapper] lets a runner re-wrap the card (the font-scale variant does).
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
                    // .verticalScroll(…).padding(16.dp))` with `Arrangement.spacedBy(16.dp)` between them,
                    // and that `paddingValues` is the 64 dp `TopAppBar`. Left out, this rig would hand the
                    // card a band 64 dp taller than the user's, so a control could pass here and be stranded
                    // on the real page.
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        themeCard(wrapper)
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

    /**
     * Non-vacuity, stated rather than assumed: this card's fullest body must not fit the band, so every
     * scrolled check below measures a scroll rather than a card that happened to sit inside the window.
     * Nothing else here depends on how tall the card *is* — the reachability branches take the layout as they
     * find it — so if the body ever stopped filling either band, the scroll-dependent checks would silently
     * stop testing anything, and this is what says so.
     */
    protected fun assertCardOverflowsTheBand() {
        val residual = residualDp(requireSingleScrollColumn())
        assertTrue(
            "the hosting column publishes no scroll range in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: with the fullest state composed the card should be " +
                "taller than the band, so the reachability checks below would pass at rest without " +
                "exercising a scroll",
            residual > 0f,
        )
    }

    /**
     * The card's three header affordances — the clickable title half, the "Custom Themes" route button and
     * the collapse chevron — at rest, with no scroll driven at all. They are the controls the user reaches
     * first and the ones that stay available when the body is folded, so a header that drifted partly out of
     * the band would strand the route to the custom-theme screen behind a scroll the user has no reason to
     * make.
     */
    protected fun assertHeaderControlsStayInsideWindow() {
        // The title half is the header `Row`'s only weighted child (`CollapsibleSettingsCard.kt:90`), so it
        // absorbs every pixel the row cannot give: measured `DpRect(left=32.0.dp, top=96.0.dp,
        // right=82.0.dp, bottom=306.0.dp)` at 2x font — 50 dp wide with a `Theme` label stacked into a
        // column of glyphs 210 dp tall — against `DpRect(left=32.0.dp, top=108.0.dp, right=401.5.dp,
        // bottom=132.0.dp)` at 1x landscape. That squeeze is a production defect, filed as
        // `theme-selection-card-header-title-squeezes-at-large-font.md`, not a contract of this card, so
        // the row is floored for height only; containment still requires it whole inside the band.
        assertReachableAtRest(
            clickableWithLabel(resText(R.string.settings_theme_title)),
            "header title row",
            widthFloor = null,
        )
        assertReachableAtRest(routeButton(), "'Custom Themes' route button")
        // The chevron is a 40x40 `IconButton` in both runners (`DpRect(left=335.0.dp, top=181.5.dp,
        // right=375.0.dp, bottom=221.5.dp)` at 2x portrait), so a 40 dp floor would be zero-margin; floored
        // for height only, and it is the widest-locked control in the header either way.
        assertReachableAtRest(
            composeRule.onNodeWithContentDescription(resText(R.string.collapsible_card_collapse)),
            "collapse chevron",
            widthFloor = null,
        )
    }

    /** The three theme-mode chips: System, Light, Dark. */
    protected fun assertModeChipsReachable() {
        val labels =
            listOf(
                resText(R.string.theme_mode_system) to "System mode chip",
                resText(R.string.theme_mode_light) to "Light mode chip",
                resText(R.string.theme_mode_dark) to "Dark mode chip",
            )
        labels.forEach { (label, name) -> assertReachable(clickableWithLabel(label), name) }
    }

    /**
     * All eight built-in theme chips, in tree order. They are the reason this card is tall: at 2x font each
     * label needs most of the 411 dp width, so the `FlowRow` stacks them into many lines and the last ones
     * fall below the band even before the custom row is added.
     */
    protected fun assertBuiltInChipsReachable() {
        val chips = composeRule.onAllNodes(CHIP)
        chips.assertCountEquals(BUILT_IN_CHIP_COUNT + MODE_CHIP_COUNT + CUSTOM_CHIP_COUNT)
        val builtIn = PresetTheme.entries.toList().map { clickableWithLabel(resText(it.displayNameRes)) to it.name }
        builtIn.forEach { (chip, name) -> assertReachable(chip, "$name built-in chip") }
    }

    /** The two custom-theme chips, which are the card's tail controls: nothing clickable sits below them. */
    protected fun assertCustomChipsReachable() {
        assertReachable(clickableWithLabel(AURORA.displayName), "'${AURORA.displayName}' custom chip")
        assertReachable(clickableWithLabel(SLATE.displayName), "'${SLATE.displayName}' custom chip")
    }

    /**
     * The deepest action in the card inside the band at the end of the scroll.
     *
     * The action is found by geometry — the clickable node whose bottom edge lies lowest — rather than by
     * name, so the claim survives the card growing a new tail: whatever ends up last has to be wholly inside
     * the band at the column's stop. That is the "last content row is reachable" claim in its strongest form,
     * and it is what a plain "can it be scrolled to" check cannot see: content added below pushes an
     * already-scrollable control back above the band's top edge at full scroll.
     *
     * "Inside the band at the column's stop" is not a bound, though: containment holds however much content
     * grew below the action, because the stop moves down with it. [assertRestsAtTheEndOfTheContent] supplies
     * the number — the distance from the action's own bottom edge to the end of the scrollable content,
     * which is the card's bottom inset and the screen's padding here and nothing else.
     *
     * The emptiness pass below is the companion claim. A node that publishes a click action with no extent —
     * collapsed to zero by a layout mistake — is tappable nowhere, and containment alone would wave it through
     * wherever it sat. Unclipped bounds are what make that pass honest: a control merely scrolled out of the
     * viewport reports an empty *clipped* rect, which is not a defect.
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
        assertReachableAtRest(
            actions[deepest],
            "deepest action in the card (#$deepest at ${rects[deepest]}, residual ${residualDp(column)}dp)",
        )
        assertRestsAtTheEndOfTheContent(
            column,
            actions[deepest],
            "the deepest action in the card (#$deepest)",
            maxTailBelowDeepestActionDp,
        )
    }

    /**
     * The card's actual last content row — the `ThemeColorPreview` line below every chip (`:149-150`) — wholly
     * inside the band at the end of the scroll. Nothing is clickable down here, so the deepest-action check
     * cannot see it, yet it is the row that tells the user which appearance the preview swatches carry, and it
     * is the first thing a growing tail strands.
     */
    protected fun assertPreviewRowInsideBandAtTheEndOfTheScroll() {
        assertCardOverflowsTheBand()
        val column = requireSingleScrollColumn()
        scrollColumnToEnd(column)
        val preview = composeRule.onNodeWithText(resText(R.string.settings_theme_preview_label), substring = false)
        preview.assertExists("the card must render its preview row")
        assertReachableAtRest(
            preview,
            "'Preview:' row",
            heightFloor = MIN_TEXT_LINE_HEIGHT_DP,
            widthFloor = MIN_TEXT_LINE_WIDTH_DP,
        )
        assertRestsAtTheEndOfTheContent(
            column,
            preview,
            "the 'Preview:' row",
            maxTailBelowLastContentRowDp,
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
     * Extent is assumed, not asked for: the callers' [assertCardOverflowsTheBand] has already required
     * `maxValue - value > 0` in this same test, which is the branch this makes — on the extent, never on
     * the axis's mere presence, because a column that fits its band publishes an axis with zero extent and
     * then measures a foot that is all empty band (finding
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

    /**
     * Non-vacuity of the font-scale variant: the chip whose containment the checks above measured really is
     * the enlarged one. Robolectric's legacy renderer stubs `Paint.measureText`, so with a missing
     * `@GraphicsMode(GraphicsMode.Mode.NATIVE)` the card would lay out at 1x while every containment claim kept
     * passing (plan §2.1 item 1).
     *
     * `createAndroidComposeRule` permits one `setContent` per test, so the comparison happens side by side: the
     * same band holds the card twice, unscaled and scaled, and the two route buttons are told apart by vertical
     * position rather than by traversal order — the unscaled card is the band's first child, so its button is
     * the upper one. The claim is ordering, never a multiple: Android's font-scale table is non-linear, and
     * `2f` renders at an effective ~1.7x (plan §2.1 item 2).
     */
    protected fun assertRouteButtonGrewUnder(scaled: @Composable (@Composable () -> Unit) -> Unit) {
        composeRule.setContent {
            ColumbaTheme {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .testTag(HARNESS_WINDOW_TAG),
                ) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .padding(top = TOP_BAR_HEIGHT_DP)
                                .verticalScroll(rememberScrollState())
                                .padding(SCREEN_PADDING_DP),
                        verticalArrangement = Arrangement.spacedBy(CARD_SPACING_DP),
                    ) {
                        themeCard { content -> content() }
                        themeCard(scaled)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        assertFrameIsWindow()
        val label = resText(R.string.settings_theme_custom_themes_button)
        val buttons = composeRule.onAllNodes(hasClickAction() and hasText(label, substring = false))
        val found = buttons.fetchSemanticsNodes().size
        assertTrue(
            "expected the unscaled card and the scaled one to offer exactly two '$label' buttons between " +
                "them, found $found: the comparison below could otherwise measure one control twice and " +
                "call it font scale",
            found == 2,
        )
        val boxes = (0 until found).map { index -> buttons[index].getUnclippedBoundsInRoot() }.sortedBy { it.top }
        val unscaled = boxes[0].bottom - boxes[0].top
        val enlarged = boxes[1].bottom - boxes[1].top
        assertTrue(
            "the '$label' button measured $enlarged tall in the lower (scaled) card and $unscaled tall in " +
                "the unscaled card above it, in the same ${windowWidthDp.value}x${windowHeightDp.value}dp " +
                "window: the containment checks above would then be characterizing a 1x card, not the " +
                "large-font one this variant claims to measure",
            enlarged > unscaled,
        )
    }

    @Composable
    private fun themeCard(wrapper: @Composable (@Composable () -> Unit) -> Unit) {
        wrapper {
            ThemeSelectionCard(
                isExpanded = true,
                onExpandedChange = {},
                selectedTheme = AURORA,
                customThemes = listOf(AURORA, SLATE),
                themeMode = ThemeMode.DARK,
                onThemeChange = {},
                onThemeModeChange = {},
                onNavigateToCustomThemes = {},
            )
        }
    }

    /**
     * Scroll [node] into view if anything still lies below the viewport, then require it whole inside the
     * reachable band, whole inside the window, and large enough to operate. The shared [assertWithinWindow]
     * runs too: it is what the plan prescribes, and it catches overflow on the clipped bounds the containment
     * checks skip.
     */
    private fun assertReachable(
        node: SemanticsNodeInteraction,
        label: String,
    ) {
        node.assertExists("the $label must be composed for reachability to mean anything")
        val column = requireSingleScrollColumn()
        if (residualDp(column) > 0f) {
            node.performScrollTo()
            composeRule.waitForIdle()
            scrollUntilInsideBand(column, node)
        }
        assertFullyReachable(node, label)
    }

    /**
     * Same containment and floors with no scroll driven — the claim for controls that must work at first
     * paint. [widthFloor] is `null` for the two header controls whose width is not their own to decide (see
     * [assertHeaderControlsStayInsideWindow]); every other control carries both floors.
     */
    private fun assertReachableAtRest(
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = MIN_OPERABLE_WIDTH_DP,
    ) {
        node.assertExists("the $label must be composed for reachability to mean anything")
        assertFullyReachable(node, label, heightFloor, widthFloor)
    }

    private fun assertFullyReachable(
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp = MIN_OPERABLE_HEIGHT_DP,
        widthFloor: Dp? = MIN_OPERABLE_WIDTH_DP,
    ) {
        assertWithinWindow(node)
        assertContainedInBand(node, label)
        assertContainedInWindow(node, label)
        assertOperableExtent(node, label, heightFloor, widthFloor)
    }

    /**
     * Flick the column to its end, judged by the axis rather than by assumption. The loop runs while
     * [residualDp] says distance remains; a step that fails to advance the axis while distance remains means
     * [advanceSign] — a guess about this version's `ScrollBy` delta convention — points the wrong way, so it is
     * reversed and the same distance retried. Two steps that move nothing end the loop, so a tail no scroll
     * position can reach still fails on the containment that follows, residual in the message. Judging by the
     * axis rather than by movement is what makes this work from the start of the scroll: there, a step pointed
     * the wrong way moves nothing at all, which looks exactly like the end (finding
     * `scrollby-delta-sign-at-scroll-start-looks-like-the-end.md`).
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
     * Close the distance the reveal leaves: fire the column's own `ScrollBy` semantics action until the control
     * lies wholly inside [reachableBand]. Bounded by [MAX_SCROLL_STEPS] and stopped once the axis stops moving,
     * so a control no scroll position can bring inside still fails, on the containment assertions that follow,
     * with the position it reached in the message.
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
     * box. A row that slips behind the column's top edge — under the settings app bar in this rig — is neither
     * readable nor pressable, and the window alone cannot see that.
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
     * `+1` when a positive `ScrollBy` delta advances the column toward its end, `-1` when this version reads
     * the delta as the gesture instead (whose positive direction moves content back). Calibrated on the first
     * flick that moves the axis rather than assumed: a layer-C failure must mean "this layout strands a
     * control", never "compose-ui-test changed a sign convention".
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
     * The control's own extent, measured on both axes: at least [heightFloor] tall, and — where a floor is
     * given — at least that wide. Containment alone is not enough: once the rows above have consumed the
     * band, the host `Column` measures the next child against the height left, and a control squeezed that
     * way still sits wholly inside the window with nothing of it left to press. The sideways case is the one
     * no containment of any kind can see (issue 120's last child of a non-wrapping `Row` landed at
     * 34.5 dp), so the width floor is the only instrument for it, and it is the reason the floors are
     * per-control rather than one pair for the whole card.
     */
    private fun assertOperableExtent(
        node: SemanticsNodeInteraction,
        label: String,
        heightFloor: Dp,
        widthFloor: Dp?,
    ) {
        val bounds = node.getUnclippedBoundsInRoot()
        val height = bounds.bottom - bounds.top
        assertTrue(
            "'$label' measures ${height.value}dp tall at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $heightFloor there is nothing to press, " +
                "even though a squeezed box still lies wholly inside the window",
            height >= heightFloor,
        )
        if (widthFloor == null) {
            return
        }
        val width = bounds.right - bounds.left
        assertTrue(
            "'$label' measures ${width.value}dp wide at $bounds in this ${windowWidthDp.value}x" +
                "${windowHeightDp.value}dp window: under $widthFloor its label has been squeezed " +
                "into a column of glyphs, which four-edge containment cannot see",
            width >= widthFloor,
        )
    }

    /** A clickable carrying [label] as its merged text — a chip, the header route, or the title half. */
    private fun clickableWithLabel(label: String): SemanticsNodeInteraction = composeRule.onNode(hasClickAction() and hasText(label, substring = false))

    /** The header's "Custom Themes" button; the section heading with the same words is not clickable. */
    private fun routeButton(): SemanticsNodeInteraction = clickableWithLabel(resText(R.string.settings_theme_custom_themes_button))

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
         * A chip is any `FilterChip` node — the seam a user taps, carrying its click action and its
         * `Selected` property. Used for the population count, where both selection values must be included.
         */
        private val EITHER_SELECTION: SemanticsMatcher =
            SemanticsMatcher.expectValue(SemanticsProperties.Selected, true) or
                SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)

        private val CHIP: SemanticsMatcher = hasClickAction() and EITHER_SELECTION

        /** The scroll axis the column publishes once it is scrollable (`VerticalScrollAxisRange`). */
        private val AXIS_KEY = SemanticsProperties.VerticalScrollAxisRange

        /** Slack for edge rounding, mirroring compose-ui-test's own bounds-assertion tolerance. */
        private val CONTAINMENT_TOLERANCE_DP = 0.5.dp

        /**
         * Below every control's natural height and far above the zero a control squeezed out of the band's
         * remaining height collapses to. Measured on this rig by a throwaway probe that printed each
         * clickable's `getUnclippedBoundsInRoot()`: the shortest control is the header title row at
         * `DpRect(left=32.0.dp, top=108.0.dp, right=401.5.dp, bottom=132.0.dp)` — 24 dp — in the 640x320dp
         * runner, with the chips 32 dp (landscape) / 37.5 dp (portrait 2x, e.g.
         * `DpRect(left=160.5.dp, top=572.5.dp, right=252.0.dp, bottom=610.0.dp)`), the route button 40 dp /
         * 53.5 dp and the chevron 40 dp in both.
         */
        private val MIN_OPERABLE_HEIGHT_DP = 20.dp

        /**
         * Applied to the chips and the header route button, floored far below their measurements so a
         * genuinely squeezed label still reddens. Measured on the same probe run: the narrowest chip is
         * `DpRect(left=120.0.dp, top=248.0.dp, right=184.5.dp, bottom=280.0.dp)` — 64.5 dp — in the
         * 640x320dp runner and 91.5 dp in the 411x891dp one at 2x font, with the route button 150.5 /
         * 241 dp. A chip squeezed into a glyph column (34.5 dp in issue 120) still fails at this bound,
         * and the two controls whose own width is decided by the header `Row` opt out by passing
         * `widthFloor = null`.
         */
        private val MIN_OPERABLE_WIDTH_DP = 40.dp

        /**
         * The preview line is text, not a control, so it gets its own pair: measured
         * `DpRect(left=32.0.dp, top=588.0.dp, right=81.5.dp, bottom=604.0.dp)` — 49.5x16 dp — at 1x
         * landscape and 96.5x32 dp at 2x portrait. Floored at half the 1x measurement, which is enough to
         * redden a row a layout change collapsed to nothing without reddening a narrower translation.
         */
        private val MIN_TEXT_LINE_HEIGHT_DP = 8.dp

        /** Companion width floor for [MIN_TEXT_LINE_HEIGHT_DP]; see that probe for the measured box. */
        private val MIN_TEXT_LINE_WIDTH_DP = 24.dp

        /** `SettingsScreen`'s `TopAppBar` height: the card band starts below it, not at the window top. */
        private val TOP_BAR_HEIGHT_DP = 64.dp

        /** `SettingsScreen`'s inner padding around the card column. */
        private val SCREEN_PADDING_DP = 16.dp

        /** `SettingsScreen`'s `Arrangement.spacedBy(16.dp)` between cards. */
        private val CARD_SPACING_DP = 16.dp

        /** Flick size for the scroll loops, in dp of the runner's density. */
        private val SCROLL_STEP_DP = 48.dp

        /**
         * Cap on the flick loops: several times more than this card needs at any tested window size, so the
         * loops end on the axis stalling rather than on the cap — [scrollColumnToEnd] may spend its first step
         * running the wrong way while it learns the delta sign from the axis.
         */
        private const val MAX_SCROLL_STEPS = 160

        /**
         * How far in dp the tail loop still treats the column as "not at its end". The axis is compared against
         * this rather than zero, so the rounding of the last flick cannot spin the loop.
         */
        private const val SCROLL_END_TOLERANCE_DP = 1f

        /** `ComposeUiHarness`'s reserved window-frame tag; private there, so restated here. */
        private const val HARNESS_WINDOW_TAG = "columba-ui-harness-window"

        /** `PresetTheme.entries` as of this writing, counted literally so a preset cannot vanish unnoticed. */
        private const val BUILT_IN_CHIP_COUNT = 8

        /** `ThemeMode.entries`: System, Light, Dark. */
        private const val MODE_CHIP_COUNT = 3

        /** The custom row of the fullest state rendered by [renderFullestCard]. */
        private const val CUSTOM_CHIP_COUNT = 2

        /**
         * Two user-created themes with ids and text that appear nowhere in the app's resources, so a chip this
         * rig locates by name cannot silently be matching a built-in theme's label.
         */
        private val AURORA =
            CustomTheme(
                id = 41L,
                displayName = "Aurora Borealis",
                description = "Hand-picked green and violet from a night sky",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )

        private val SLATE =
            CustomTheme(
                id = 42L,
                displayName = "Slate Grey",
                description = "Flat grey tones for e-ink displays",
                lightColorScheme = lightColorScheme(),
                darkColorScheme = darkColorScheme(),
            )
    }
}
