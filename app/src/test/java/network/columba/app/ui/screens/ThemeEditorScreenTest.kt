package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_ID
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.TYPED_DESCRIPTION
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.TYPED_NAME
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.draftTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.resText
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.selectedColor
import network.columba.app.viewmodel.ColorRole
import network.columba.app.viewmodel.ThemeEditorState
import network.columba.app.viewmodel.ThemeEditorViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [ThemeEditorScreen] (issue 095): the screen is a pure render of `viewModel.state`
 * plus `getSelectedColor()`, and every control only *sends* intent - so the contract pinned here is
 * that each affordance reaches the ViewModel with the right argument, that the two save actions stay
 * gated on a non-blank name, and that a dismissed colour dialog is NOT a save.
 *
 * Covered: back (navigation icon) and cancel (close icon) each fire `onBackClick`; `Save` is
 * disabled and inert over [draftTheme] (blank name) but fires `saveTheme()` + `onSave()` over
 * [loadedTheme]; `Save & Apply` fires `saveAndApplyTheme()` + `onSave()`; the name and description
 * fields push their typed text to `updateThemeName` / `updateThemeDescription`; the harmonize switch
 * calls `toggleHarmonizedMode()` without flipping the hint optimistically (the label is a function of
 * the pinned state, which the mock never republishes); a palette swatch routes `selectColorRole` for
 * its own role only; and the colour dialog's confirm calls `updateSelectedColor` while its cancel
 * does not.
 *
 * The palette swatches expose no `testTag`, so [clickSwatch] locates a swatch as the sized clickable
 * node sitting directly above its role label and centred on it - the one geometry that separates a
 * swatch from the large colour box, the selected-role caption, and the preview tile that all carry
 * the same role word.
 *
 * The ViewModel is the screen's seam; only the methods it actually reaches are stubbed - no relaxed
 * mocks, so a call the screen has no business making fails the test that made it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeEditorScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun navigationIcon_click_firesOnBackClickOnce() {
        var backClicks = 0
        render(loadedTheme, onBackClick = { backClicks++ })

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertEquals(1, backClicks)
    }

    @Test
    fun closeIcon_click_firesOnBackClickOnce() {
        var backClicks = 0
        render(loadedTheme, onBackClick = { backClicks++ })

        composeRule.onNodeWithContentDescription(resText(R.string.cancel)).performClick()

        assertEquals(1, backClicks)
    }

    @Test
    fun saveButton_blankName_isDisabledAndFiresNothing() {
        var saves = 0
        val viewModel = render(draftTheme, onSave = { saves++ })

        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).performClick()

        verify(exactly = 0) { viewModel.saveTheme() }
        verify(exactly = 0) { viewModel.saveAndApplyTheme() }
        assertEquals(0, saves)
    }

    @Test
    fun saveButton_named_savesThenCloses() {
        var saves = 0
        val viewModel = render(loadedTheme, onSave = { saves++ })

        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).assertIsEnabled()
        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).performClick()

        verify(exactly = 1) { viewModel.saveTheme() }
        verify(exactly = 0) { viewModel.saveAndApplyTheme() }
        assertEquals(1, saves)
    }

    @Test
    fun saveAndApplyButton_named_appliesThenCloses() {
        var saves = 0
        val viewModel = render(loadedTheme, onSave = { saves++ })

        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save_apply))
            .assertIsEnabled()
            .performClick()

        verify(exactly = 1) { viewModel.saveAndApplyTheme() }
        verify(exactly = 0) { viewModel.saveTheme() }
        assertEquals(1, saves)
    }

    @Test
    fun themeNameField_input_updatesThemeName() {
        val viewModel = render(draftTheme)

        // The M3 outlined field merges its label into the editable node, so the label finds the input.
        composeRule.onNodeWithText(resText(R.string.theme_name_label)).performTextInput(TYPED_NAME)

        val typed = slot<String>()
        verify(exactly = 1) { viewModel.updateThemeName(capture(typed)) }
        assertEquals(TYPED_NAME, typed.captured)
    }

    @Test
    fun themeDescriptionField_input_updatesThemeDescription() {
        val viewModel = render(draftTheme)

        composeRule
            .onNodeWithText(resText(R.string.theme_description_label))
            .performTextInput(TYPED_DESCRIPTION)

        val typed = slot<String>()
        verify(exactly = 1) { viewModel.updateThemeDescription(capture(typed)) }
        assertEquals(TYPED_DESCRIPTION, typed.captured)
    }

    @Test
    fun harmonizeSwitch_click_togglesModeAndKeepsHintUnflipped() {
        val viewModel = render(draftTheme)

        composeRule.onNode(isToggleable()).performClick()

        verify(exactly = 1) { viewModel.toggleHarmonizedMode() }
        // No optimistic flip: the hint reflects the pinned state, which the mock never republishes.
        composeRule.onNodeWithText(resText(R.string.theme_harmonized_hint)).assertExists()
        composeRule.onNodeWithText(resText(R.string.theme_custom_hint)).assertDoesNotExist()
    }

    @Test
    fun secondarySwatch_click_selectsSecondaryRoleOnly() {
        val viewModel = render(draftTheme)

        clickSwatch(ColorRole.SECONDARY)

        val chosen = slot<ColorRole>()
        verify(exactly = 1) { viewModel.selectColorRole(capture(chosen)) }
        assertEquals(ColorRole.SECONDARY, chosen.captured)
        verify(exactly = 0) { viewModel.selectColorRole(ColorRole.PRIMARY) }
        verify(exactly = 0) { viewModel.selectColorRole(ColorRole.TERTIARY) }
    }

    @Test
    fun colorPicker_confirm_updatesSelectedColorAndCloses() {
        val viewModel = render(loadedTheme, themeId = THEME_ID)
        openColorPicker()

        composeRule.onNodeWithText(resText(R.string.color_picker_confirm)).performClick()

        verify(exactly = 1) { viewModel.updateSelectedColor(any()) }
        composeRule
            .onNodeWithText(resText(R.string.theme_pick_color, resText(R.string.theme_role_secondary)))
            .assertDoesNotExist()
    }

    @Test
    fun colorPicker_cancel_doesNotUpdateColorAndCloses() {
        val viewModel = render(loadedTheme, themeId = THEME_ID)
        openColorPicker()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()

        verify(exactly = 0) { viewModel.updateSelectedColor(any()) }
        composeRule
            .onNodeWithText(resText(R.string.theme_pick_color, resText(R.string.theme_role_secondary)))
            .assertDoesNotExist()
    }

    private fun openColorPicker() {
        // The proven opener for this dialog: a real touch on the text button leaves Compose
        // permanently non-idle under Robolectric, so the click is dispatched through semantics.
        composeRule
            .onNodeWithText(resText(R.string.theme_change_color), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /**
     * Clicks the palette swatch for [role]: the sized clickable node directly above that role's
     * label and horizontally centred on it - the one geometry that separates a swatch from the
     * large colour box, the selected-role caption, and the preview tile that carry the same word.
     *
     * Every node below the fold reports `Rect(0,0,0,0)` in this harness (see the layer-C note), so
     * each candidate label is scrolled into view before its geometry is read; without that, all
     * candidates - swatch included - are rejected on size alone.
     */
    private fun clickSwatch(role: ColorRole) {
        val label = resText(roleLabelRes(role))
        val labels = composeRule.onAllNodes(hasText(label, substring = false))
        val clickables = composeRule.onAllNodes(hasClickAction())
        val candidateCount = labels.fetchSemanticsNodes().size
        for (index in 0 until candidateCount) {
            labels[index].performScrollTo()
            composeRule.waitForIdle()
            val labelBounds = labels[index].fetchSemanticsNode("swatch label").boundsInRoot
            if (labelBounds.height == 0f) continue
            val match =
                (0 until clickables.fetchSemanticsNodes().size).firstOrNull { clickIndex ->
                    val b =
                        clickables[clickIndex].fetchSemanticsNode("clickable candidate").boundsInRoot
                    b.width > 20f &&
                        b.height > 20f &&
                        b.bottom <= labelBounds.top + GAP_PX &&
                        b.bottom >= labelBounds.top - GAP_PX &&
                        b.left <= labelBounds.center.x &&
                        b.right >= labelBounds.center.x
                }
            if (match != null) {
                clickables[match].performClick()
                composeRule.waitForIdle()
                return
            }
        }
        error(
            "No clickable swatch located directly above the '$label' label.\n" +
                "label bounds: ${labels.fetchSemanticsNodes().map { it.boundsInRoot }}\n" +
                "clickable bounds: " +
                (0 until clickables.fetchSemanticsNodes().size)
                    .map { clickables[it].fetchSemanticsNode("clickable candidate").boundsInRoot },
        )
    }

    private fun roleLabelRes(role: ColorRole): Int =
        when (role) {
            ColorRole.PRIMARY -> R.string.theme_role_primary
            ColorRole.SECONDARY -> R.string.theme_role_secondary
            ColorRole.TERTIARY -> R.string.theme_role_tertiary
        }

    private fun render(
        state: ThemeEditorState,
        themeId: Long? = null,
        onBackClick: () -> Unit = {},
        onSave: () -> Unit = {},
    ): ThemeEditorViewModel {
        val viewModel = mockk<ThemeEditorViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.getSelectedColor() } returns selectedColor
        every { viewModel.updateThemeName(any()) } just Runs
        every { viewModel.updateThemeDescription(any()) } just Runs
        every { viewModel.toggleHarmonizedMode() } just Runs
        every { viewModel.selectColorRole(any()) } just Runs
        every { viewModel.updateSelectedColor(any()) } just Runs
        every { viewModel.saveTheme() } just Runs
        every { viewModel.saveAndApplyTheme() } just Runs
        composeRule.setContent {
            MaterialTheme {
                ThemeEditorScreen(
                    themeId = themeId,
                    onBackClick = onBackClick,
                    onSave = onSave,
                    initialDarkTheme = false,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }

    private companion object {
        /** Tolerance (px) between a swatch's bottom edge and its label's top edge at the harness density. */
        const val GAP_PX = 24f
    }
}
