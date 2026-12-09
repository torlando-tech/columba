package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.DpRect
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.CustomThemeData
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.test.WithFontScale
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.ThemeManagementViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The create-theme button floats over the theme list, so the list has to reserve the button's height
 * at the bottom of its content. With only a flat 16dp `contentPadding` it did not: the last row's
 * `More options` action — the only way to Apply, Edit or Delete a theme — came to rest underneath the
 * button, so tapping where that action is drawn opened the create-theme editor instead. Reported from
 * a real device, where the bottom row of the Custom Themes list showed no reachable overflow action.
 *
 * Both windows here are ones where the list genuinely overflows, because that is the only state in
 * which a user has scrolled the last row up against the button: 2x font in a 600dp-tall window, and
 * the short landscape window where the button claims the biggest share of what is visible.
 * `@GraphicsMode(NATIVE)` because the legacy Robolectric renderer stubs glyph widths, so enlarged
 * type would not exist at all.
 *
 * Bounds are compared unclipped: `SemanticsNode.boundsInRoot` is clipped at every ancestor clip
 * boundary, and the action's clip ancestor is the list viewport, so a clipped comparison against that
 * viewport holds by construction. Root coordinates are untransformed on Robolectric's default mdpi
 * display, so the numbers below are dp.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemeManagementScreenFabClearanceTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule: ComposeContentTestRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_lastRowMenuActionClearsTheCreateThemeButton() {
        renderThemes(fontScale = LARGE_FONT_SCALE, windowHeightDp = TALL_WINDOW_DP)
        assertLastRowAtRestClearsCreateButton()
    }

    /**
     * A 640x320dp window leaves the list about 256dp of its own height: the same straddle, with no
     * enlarged type involved, for every user who turns the phone sideways while managing themes.
     */
    @Test
    @Config(sdk = [34], qualifiers = "w640dp-h320dp", application = Application::class)
    fun shortLandscape_lastRowMenuActionClearsTheCreateThemeButton() {
        renderThemes(fontScale = 1f, windowHeightDp = SHORT_WINDOW_DP)
        assertLastRowAtRestClearsCreateButton()
    }

    /**
     * Lets the list come to rest at its end — the position a user who has reached the last theme is
     * actually in — and requires that row's overflow action and the floating create-theme button to
     * occupy disjoint rectangles.
     *
     * The scroll targets the last index rather than the node: for the final row that clamps at the
     * list's maximum offset, which is where the list rests and where the button covers the action.
     * `performScrollToNode` moves a row only the minimum distance into the viewport, and that minimum
     * ignores the list's content padding — measured here, it parked the same row at `y 234..274` under
     * a button at `y 224..280` both with and without the clearance, so it asserted a position the list
     * never settles at.
     *
     * Non-vacuity is the `maxValue > 0` check: if the list did not overflow the window, no scroll was
     * needed, the last row would clear the button wherever it landed, and this would assert nothing.
     */
    private fun assertLastRowAtRestClearsCreateButton() {
        val list = composeRule.onNode(hasScrollAction())
        val scrollRange =
            list.fetchSemanticsNode("the theme list").config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue(
            "the theme list does not overflow this window (ScrollAxisRange maxValue = ${scrollRange.maxValue()}), " +
                "so the last row never approaches the floating button and this assertion would test nothing",
            scrollRange.maxValue() > 0f,
        )

        list.performScrollToIndex(LAST_THEME_INDEX)
        composeRule.waitForIdle()

        val row = composeRule.onNodeWithText(LAST_THEME_NAME, substring = false)
        row.assertIsDisplayed()
        val rowBounds = row.getUnclippedBoundsInRoot()
        val actionBounds = lastRowMenuAction(rowBounds)
        val buttonBounds =
            composeRule.onNodeWithContentDescription(resText(R.string.theme_create_title)).getUnclippedBoundsInRoot()

        assertFalse(
            "at rest at the end of the list, the last row ($rowBounds) has its menu action at " +
                "$actionBounds, which lies under the create-theme button ($buttonBounds): the theme the user " +
                "has just reached cannot be applied, edited or deleted, because the button takes the tap. " +
                "The list must reserve the button's height in its bottom content padding.",
            overlaps(actionBounds, buttonBounds),
        )
    }

    /**
     * The overflow action that belongs to [rowBounds]. Rows are composed a little beyond what is
     * visible, so "the lowest action in the tree" can be a row below this one; the vertical span is
     * what attributes the button to the row.
     */
    private fun lastRowMenuAction(rowBounds: DpRect): DpRect {
        val actions = composeRule.onAllNodesWithContentDescription(resText(R.string.theme_more_options))
        val insideRow =
            actions.fetchSemanticsNodes().indices
                .map { actions[it].getUnclippedBoundsInRoot() }
                .filter { it.top >= rowBounds.top && it.bottom <= rowBounds.bottom }
        assertEquals(
            "expected exactly one overflow action inside the last row ($rowBounds)",
            1,
            insideRow.size,
        )
        return insideRow[0]
    }

    private fun renderThemes(
        fontScale: Float,
        windowHeightDp: Int,
    ) {
        val viewModel = mockk<ThemeManagementViewModel>()
        every { viewModel.themes } returns MutableStateFlow(themeRows())
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(windowHeightDp) {
                    WithFontScale(fontScale) {
                        ThemeManagementScreen(viewModel = viewModel)
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** Enough rows that the list overflows both windows, which is the shape the bug needs. */
    private fun themeRows(): List<CustomThemeData> =
        (1..ROW_COUNT).map { index ->
            TestFactories.createCustomTheme(
                id = index.toLong(),
                name = "Swatch Set $index",
                description = "Palette $index",
            )
        }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private fun overlaps(a: DpRect, b: DpRect): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    private companion object {
        /** Short enough, with rows enough, that the list cannot show all of them at once. */
        const val ROW_COUNT = 8

        const val LAST_THEME_NAME = "Swatch Set $ROW_COUNT"

        /** The frame the list is laid out in: tall enough for about five rows at 1x, not all eight. */
        const val TALL_WINDOW_DP = 600

        /** Matches the `h320dp` of the landscape qualifier, so frame and device report one window. */
        const val SHORT_WINDOW_DP = 320

        /** Android's non-linear table makes 2f an effective ~1.7x, which is the largest user setting. */
        const val LARGE_FONT_SCALE = 2f

        /** The row a user reaches by scrolling to the end of the list. */
        const val LAST_THEME_INDEX = ROW_COUNT - 1
    }
}
