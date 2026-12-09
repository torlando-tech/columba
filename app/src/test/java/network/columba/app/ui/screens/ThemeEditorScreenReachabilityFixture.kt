package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.assertWithinWindow
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.resText
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.selectedColor
import network.columba.app.viewmodel.ThemeEditorViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain

/**
 * Shared wiring for the layer-C variants of [ThemeEditorScreen] (issue 095).
 *
 * The screen pins its chrome - the top bar's back, cancel, save and save-and-apply actions - in the
 * `Scaffold` top bar, while everything below the name field lives in one `verticalScroll` column: two
 * text fields, the colour card, and a preview card whose tile ends with the surface-variant swatch.
 * At an enlarged font, or in a short landscape window, that column overflows the fold, so two
 * contracts are worth pinning: the pinned chrome stays inside the window (a top bar that grew or
 * moved would strand every save action), and the last content row - the surface-variant swatch at the
 * bottom of the preview - is reachable by scrolling, and the chrome survives the scroll.
 *
 * The render is the shared [loadedTheme] (named, so both save actions are enabled and are the ones a
 * user must reach). Reachability contract: back, save and save-and-apply sit inside the harness
 * window unscrolled; the body reports a real scroll range (so these assertions are not vacuous);
 * after scrolling the surface-variant swatch into view that row sits inside the window, the save
 * action is still inside it, and at most [maxTailBelowLastRowDp] separates the swatch's own bottom
 * edge from the end of the scrolling body - card inset and body padding, which is all the last row of
 * a screen owes its container. That distance is measured from the row, not from the bottom of the
 * viewport: the leftover scroll range alone reads `0` the moment the reveal clamps at the end of the
 * range, so bounding it - the one-screenful form this fixture carried until the tail-bound sweep
 * (issue 147) - stays green with a screenful of rows appended under the tail.
 *
 * The runners live in `ThemeEditorScreenFontScaleTest` / `ThemeEditorScreenLandscapeTest` - one class
 * per file so CI's filename-based test-shard discovery selects them.
 */
abstract class ThemeEditorScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /**
     * How far this variant's window may separate the last preview row from the end of the scrolling
     * body: what [assertRestsAtTheEndOfTheContent] measures there on unmutated code — 60.0dp, the
     * preview card's inner padding plus the body's own bottom padding — plus 8dp of slack. Both windows
     * measure the same 60.0dp, yet each variant declares its own, the way the merged settings-card
     * fixtures do: the distance is made of that window's insets, so one shared constant would report a
     * layout change in one window as unexplained slack in the other's bound.
     */
    protected abstract val maxTailBelowLastRowDp: Dp

    protected fun pinnedEditorViewModel(): ThemeEditorViewModel {
        val viewModel = mockk<ThemeEditorViewModel>()
        every { viewModel.state } returns MutableStateFlow(loadedTheme)
        every { viewModel.getSelectedColor() } returns selectedColor
        return viewModel
    }

    protected fun assertScreenReachable() {
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.back)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.theme_save)))
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.theme_save_apply)))

        val scroller = composeRule.onNode(hasScrollAction())
        val beforeScroll = scroller.fetchSemanticsNode("editor body scroller").scrollRange()
        assertTrue(
            "The editor body reports scroll range $beforeScroll; the two fields plus the colour and " +
                "preview cards must overflow the harness window, otherwise the reachability " +
                "assertions below are vacuous.",
            beforeScroll != null && beforeScroll.second > 0f,
        )

        val label = resText(R.string.theme_role_surface_variant)
        // The row is the 32dp surface-variant swatch, not the word drawn inside it: measuring the
        // `Text` would let the box itself hang half below the viewport and still pass. `clip()`
        // publishes a `Shape` semantics node for that `Box`, so the container is addressable as the
        // node whose child carries the word, and every geometric check below runs on it.
        val lastRow = composeRule.onNode(hasAnyChild(hasText(label, substring = false)))
        lastRow.performScrollTo()

        lastRow.fetchSemanticsNode("last row exists after scroll")
        assertWithinWindow(lastRow)
        assertFullyInsideScrollViewport(lastRow)
        // The word itself is asserted separately: it is what identifies the row, not what is
        // measured for containment.
        composeRule.onNodeWithText(label, substring = false).assertExists()
        assertWithinWindow(composeRule.onNodeWithContentDescription(resText(R.string.theme_save)))

        assertRestsAtTheEndOfTheContent(
            scroller,
            lastRow,
            "the surface-variant preview swatch",
            maxTailBelowLastRowDp,
        )
    }

    /**
     * How far [control]'s own bottom edge sits from the end of [scroller]'s content, which no
     * containment check at wherever the scroll happened to stop can see: the part of the body's
     * visible foot still under the control, plus the part of the content the published axis reports as
     * still unscrolled. The sum is the same wherever the reveal stopped (finding
     * `tail-check-must-measure-from-control-edge-not-viewport.md`), and that is what makes it a bound
     * on what lies *under the control*. The axis term alone — which is what this fixture bounded, by
     * one viewport height, until the tail-bound sweep (issue 147, Group B: the widest holes in the
     * audit, ~750dp portrait) — reads `0` as soon as the last flick clamps at the end of the range,
     * so a row under the tail was invisible there.
     *
     * Both terms print separately, because which of them carries the distance says where the reveal
     * stopped. `performScrollTo` leaves the control's bottom edge on the foot of the viewport, so a
     * measured run prints `0` in-band and carries the whole distance in the **axis** term — content
     * under the control that the reveal has not scrolled through, which is exactly what the
     * one-viewport bound discarded. Where the range clamps at its end the roles swap: the axis term
     * goes to `0` and the **in-band** term carries it, as empty band between the control and the foot.
     * The sum is the same distance at either stop, so one bound covers both, and a red run reads off
     * the pair.
     *
     * The precondition is the axis's extent (`maxValue > 0`), never its mere presence: a body whose
     * content fits its viewport publishes an axis with zero extent (finding
     * `settings-card-may-fit-its-band-so-no-scroll-axis-is-published.md`, 130 datum), and measuring to
     * the viewport foot there counts empty band and reddens correct code.
     * [assertScreenReachable] requires a real scroll range in this same test before scrolling, so this
     * states that requirement at the measurement rather than assuming it.
     */
    private fun assertRestsAtTheEndOfTheContent(
        scroller: SemanticsNodeInteraction,
        control: SemanticsNodeInteraction,
        label: String,
        maxBelowDp: Dp,
    ) {
        val container = scroller.fetchSemanticsNode("$label: editor body scroll container")
        val axis =
            requireNotNull(container.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)) {
                "$label: the editor body publishes no vertical scroll axis, so there is no scroll end " +
                    "to measure this tail claim at"
            }
        val offset = axis.value()
        val max = axis.maxValue()
        assertTrue(
            "$label: the editor body's axis reads max=$max px at offset $offset. With zero extent the " +
                "viewport foot is all empty band and a control-edge measurement against it reddens " +
                "correct code (130 datum), so this claim needs the scroll range that " +
                "assertScreenReachable requires before scrolling",
            max > 0f,
        )
        val viewportBottom = (container.boundsInRoot.bottom / density()).dp
        val controlBottom = control.getUnclippedBoundsInRoot().bottom
        val inBandBelow = viewportBottom - controlBottom
        val hiddenBelow = ((max - offset) / density()).dp
        assertTrue(
            "$label ends at y=${controlBottom.value} while the body's visible foot is " +
                "y=${viewportBottom.value} and its axis reads $offset of $max px: ${inBandBelow.value}dp " +
                "of the foot and ${hiddenBelow.value}dp of still-unscrolled content lie below it, where " +
                "at most $maxBelowDp of preview card inset and body padding may separate the last row " +
                "from the end of the scrolling body in this window",
            inBandBelow + hiddenBelow <= maxBelowDp,
        )
    }

    /** Screen density: the axis and the clipped container rect are px, the bounds helper returns dp. */
    private fun density(): Float =
        ApplicationProvider
            .getApplicationContext<Application>()
            .resources.displayMetrics.density

    /** The scroll container's `(offset, max)` in px, or null when it exposes no scroll range. */
    private fun SemanticsNode.scrollRange(): Pair<Float, Float>? {
        val range = config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) ?: return null
        return range.value() to range.maxValue()
    }

    /**
     * The row must fit the viewport **at its full measured size**. `SemanticsNode.boundsInRoot` is
     * clipped at ancestor clip boundaries, so a row taller than the viewport reports exactly the
     * visible band and a row still half-cut at the bottom edge reports a rect inside the viewport —
     * both pass a containment test on clipped bounds. `getUnclippedBoundsInRoot` collapses "scrolled
     * away", "straddling the edge" and "too tall to fit" into one geometric statement.
     */
    private fun assertFullyInsideScrollViewport(target: SemanticsNodeInteraction) {
        val viewport = composeRule.onNode(hasScrollAction()).getUnclippedBoundsInRoot()
        val bounds = target.getUnclippedBoundsInRoot()
        assertTrue(
            "the last preview row spans y=${bounds.top.value}..${bounds.bottom.value} " +
                "(height ${bounds.bottom.value - bounds.top.value}) but the body's viewport is " +
                "y=${viewport.top.value}..${viewport.bottom.value}: it cannot be brought fully into " +
                "view, so part of its touch target stays unreachable",
            bounds.top.value >= viewport.top.value - VIEWPORT_EDGE_TOLERANCE_DP &&
                bounds.bottom.value <= viewport.bottom.value + VIEWPORT_EDGE_TOLERANCE_DP,
        )
    }

    private companion object {
        /** Rounding allowance for a row aligned exactly with the viewport edge. */
        const val VIEWPORT_EDGE_TOLERANCE_DP = 1f
    }
}
