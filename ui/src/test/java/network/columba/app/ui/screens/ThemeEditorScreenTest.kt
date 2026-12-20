package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_ID
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.TYPED_DESCRIPTION
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.TYPED_NAME
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.draftTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.resText
import network.columba.app.viewmodel.ColorRole
import network.columba.app.viewmodel.ThemeEditorState
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.ThemeEditorRecorder
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.renderEditor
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
 * its own role only; and the colour dialog's confirm calls `updateSelectedColor` with the color the
 * user typed into the dialog - never the one the ViewModel handed it - while its cancel does not.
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
        val recorder = render(draftTheme, onSave = { saves++ })

        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).performClick()

        assertEquals(0, recorder.saveCalls)
        assertEquals(0, recorder.applyCalls)
        assertEquals(0, saves)
    }

    @Test
    fun saveButton_named_savesThenCloses() {
        var saves = 0
        val recorder = render(loadedTheme, onSave = { saves++ })

        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).assertIsEnabled()
        composeRule.onNodeWithContentDescription(resText(R.string.theme_save)).performClick()

        assertEquals(1, recorder.saveCalls)
        assertEquals(0, recorder.applyCalls)
        assertEquals(1, saves)
    }

    @Test
    fun saveAndApplyButton_named_appliesThenCloses() {
        var saves = 0
        val recorder = render(loadedTheme, onSave = { saves++ })

        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save_apply))
            .assertIsEnabled()
            .performClick()

        assertEquals(1, recorder.applyCalls)
        assertEquals(0, recorder.saveCalls)
        assertEquals(1, saves)
    }

    @Test
    fun themeNameField_input_updatesThemeName() {
        val recorder = render(draftTheme)

        // The M3 outlined field merges its label into the editable node, so the label finds the input.
        composeRule.onNodeWithText(resText(R.string.theme_name_label)).performTextInput(TYPED_NAME)

        assertEquals(listOf(TYPED_NAME), recorder.names)
    }

    @Test
    fun themeDescriptionField_input_updatesThemeDescription() {
        val recorder = render(draftTheme)

        composeRule
            .onNodeWithText(resText(R.string.theme_description_label))
            .performTextInput(TYPED_DESCRIPTION)

        assertEquals(listOf(TYPED_DESCRIPTION), recorder.descriptions)
    }

    @Test
    fun harmonizeSwitch_click_togglesModeAndKeepsHintUnflipped() {
        val recorder = render(draftTheme)

        composeRule.onNode(isToggleable()).performClick()

        assertEquals(1, recorder.harmonizeToggles)
        // No optimistic flip: the hint reflects the pinned state, which the mock never republishes.
        composeRule.onNodeWithText(resText(R.string.theme_harmonized_hint)).assertExists()
        composeRule.onNodeWithText(resText(R.string.theme_custom_hint)).assertDoesNotExist()
    }

    @Test
    fun secondarySwatch_click_selectsSecondaryRoleOnly() {
        val recorder = render(draftTheme)

        clickSwatch(ColorRole.SECONDARY)

        assertEquals(listOf(ColorRole.SECONDARY), recorder.roleSelections)
    }

    @Test
    fun colorPicker_confirm_updatesSelectedColorAndCloses() {
        val recorder = render(loadedTheme, themeId = THEME_ID)
        openColorPicker()

        // The picker opens on the rendered [selectedColor], so confirming the dialog untouched would
        // also accept a screen that echoes the fixture back instead of the user's choice. Retyping
        // the hex field with a color no fixture of this screen contains forces the argument to come
        // out of the dialog's state.
        composeRule
            .onNodeWithText(resText(R.string.color_picker_hex_color), substring = false)
            .performTextReplacement(TYPED_PICKER_HEX)
        composeRule.waitForIdle()

        assertEquals(
            "opening the dialog and typing into it must not send a color by itself",
            emptyList<Color>(),
            recorder.colorUpdates,
        )

        composeRule.onNodeWithText(resText(R.string.color_picker_confirm)).performClick()

        // Exactly one color left the dialog, and it is the one typed into it.
        assertEquals(
            "the color handed to the screen must be the one typed into the dialog",
            listOf(PICKER_CHOSEN_COLOR),
            recorder.colorUpdates,
        )
        composeRule
            .onNodeWithText(resText(R.string.theme_pick_color, resText(R.string.theme_role_secondary)))
            .assertDoesNotExist()
    }

    @Test
    fun colorPicker_cancel_doesNotUpdateColorAndCloses() {
        val recorder = render(loadedTheme, themeId = THEME_ID)
        openColorPicker()

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()

        assertEquals(emptyList<Color>(), recorder.colorUpdates)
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
    ): ThemeEditorRecorder =
        ThemeEditorScreenFixtures.renderEditor(
            composeRule = composeRule,
            state = state,
            themeId = themeId,
            onBackClick = onBackClick,
            onSave = onSave,
        )

    private companion object {
        /** Tolerance (px) between a swatch's bottom edge and its label's top edge at the harness density. */
        const val GAP_PX = 24f

        /**
         * Hex typed into the picker before confirming, and the color the dialog has to hand back for
         * it: the picker's HSL round trip returns this input verbatim, the pairing already pinned by
         * `ColorPickerDialogTest`. Chosen because it is not `selectedColor` (`#2196F3`), so a screen
         * that ignores the dialog and re-sends the ViewModel's color cannot satisfy it.
         */
        const val TYPED_PICKER_HEX = "#4caf50"

        val PICKER_CHOSEN_COLOR: Color = Color(0xFF4CAF50)
    }
}
