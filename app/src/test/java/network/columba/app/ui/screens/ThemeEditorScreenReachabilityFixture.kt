package network.columba.app.ui.screens

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyChild
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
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
 * action is still inside it, and the scroll offset ends within one viewport of the maximum - so the
 * check really looked at the tail of the scrollable body rather than its top.
 *
 * The runners live in `ThemeEditorScreenFontScaleTest` / `ThemeEditorScreenLandscapeTest` - one class
 * per file so CI's filename-based test-shard discovery selects them.
 */
abstract class ThemeEditorScreenReachabilityFixture {
    protected val registerActivityRule = RegisterComponentActivityRule()
    protected val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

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

        val afterScroll = scroller.fetchSemanticsNode("editor body scroller").scrollRange()
        val viewportHeight = scroller.fetchSemanticsNode("editor body scroller").boundsInRoot.height
        assertTrue(
            "After scrolling to the last preview row the body reports offset=${afterScroll?.first} " +
                "of max=${afterScroll?.second} with a ${viewportHeight}px viewport; the scroll must " +
                "finish within one screenful of the end, so this really is the tail of the list.",
            afterScroll != null &&
                afterScroll.first > 0f &&
                afterScroll.second - afterScroll.first <= viewportHeight,
        )
    }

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
