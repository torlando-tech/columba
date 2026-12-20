package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.AnnotatedString
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for ColorPickerDialog composable.
 * Tests the color picker functionality including HSL sliders, hex input,
 * and ROYGBIV preset colors.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ColorPickerDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Dialog Display Tests ==========

    @Test
    fun colorPickerDialog_displaysTitle() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                title = "Pick a Color",
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Pick a Color").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_displaysCustomTitle() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                title = "Choose Background Color",
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Choose Background Color").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_displaysHexInputField() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hex Color").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_displaysHueSliderLabel() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_displaysSaturationSliderLabel() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Saturation label should exist in the node tree (may not be visible due to scrolling)
        composeTestRule.onNodeWithText("Saturation").assertExists()
    }

    @Test
    fun colorPickerDialog_displaysLightnessSliderLabel() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Lightness label should exist in the node tree (may not be visible due to scrolling)
        composeTestRule.onNodeWithText("Lightness").assertExists()
    }

    // ========== Button Tests ==========

    @Test
    fun colorPickerDialog_displaysConfirmButton() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Confirm").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_displaysCancelButton() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_cancelButtonCallsOnDismiss() {
        var dismissCalled = false

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = {},
                onDismiss = { dismissCalled = true },
            )
        }

        composeTestRule.onNodeWithText("Cancel").performClick()
        assertTrue("onDismiss should be called when Cancel is clicked", dismissCalled)
    }

    @Test
    fun colorPickerDialog_confirmButtonCallsBothCallbacks() {
        var confirmCalled = false
        var dismissCalled = false

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = { confirmCalled = true },
                onDismiss = { dismissCalled = true },
            )
        }

        composeTestRule.onNodeWithText("Confirm").performClick()
        assertTrue("onConfirm should be called when Confirm is clicked", confirmCalled)
        assertTrue("onDismiss should be called when Confirm is clicked", dismissCalled)
    }

    // ========== Initial Color Tests ==========

    @Test
    fun colorPickerDialog_initializesWithProvidedColor() {
        // We can't easily test the visual color, but we can verify the dialog loads
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Red,
                onConfirm = {},
                onDismiss = {},
            )
        }

        // If no exception is thrown, the initial color was parsed successfully
        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_handlesWhiteColor() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.White,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_handlesBlackColor() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Black,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_handlesTransparentColor() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Transparent,
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    // ========== Color Confirmation Tests ==========

    @Test
    fun colorPickerDialog_confirmReturnsColor() {
        var confirmedColor: Color? = null

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color.Blue,
                onConfirm = { confirmedColor = it },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Confirm").performClick()
        assertTrue("Confirmed color should not be null", confirmedColor != null)
    }

    // ========== Preset & Hex Input State Contract Tests ==========
    //
    // The tests above pin that the dialog renders and that its buttons call
    // back. Nothing pinned the component's actual data flow: that a preset
    // swatch moves all three sliders and the preview hex, that a typed hex is
    // parsed into the color handed to onConfirm, and that the "do not rewrite
    // the field while the user types" guard holds.

    @Test
    fun colorPickerDialog_clickingYellowPreset_slidersHexAndConfirmFollowThePreset() {
        var confirmed: Color? = null

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFF2196F3),
                onConfirm = { confirmed = it },
                onDismiss = {},
            )
        }

        presetAt(YELLOW_PRESET).performClick()
        composeTestRule.waitForIdle()

        // The readouts are the preset's HSL constants verbatim (hue 54,
        // saturation 1.0, lightness 0.62); the preview hex is those constants
        // put back through ColorUtils, which lands on #FFEC3D rather than the
        // swatch's own #FFEB3B — the preset list stores approximations.
        composeTestRule.onNodeWithText("54°").assertExists()
        composeTestRule.onNodeWithText("100%").assertExists()
        composeTestRule.onNodeWithText("62%").assertExists()
        composeTestRule.onNode(editableValue("#FFEC3D")).assertExists()

        composeTestRule.onNodeWithText("Confirm").performClick()
        assertEquals(Color(0xFFFFEC3D), confirmed)
    }

    @Test
    fun colorPickerDialog_typingValidHex_keepsTypedTextAndConfirmsParsedColor() {
        var confirmed: Color? = null

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFF2196F3),
                onConfirm = { confirmed = it },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hex Color").performTextReplacement("#4caf50")
        composeTestRule.waitForIdle()

        // The readout proves the hex was parsed into the HSL state (green is
        // hue 122.4, truncated to 122 for display) ...
        composeTestRule.onNodeWithText("122°").assertExists()
        // ... and the field still holding exactly what was typed proves
        // isEditingHex suppresses the slider->hex sync effect while the user is
        // typing. The input is deliberately lowercase: the suppressed sync would
        // have written argbToHex's uppercase "#4CAF50", so an uppercase input
        // could not distinguish "kept my text" from "overwritten by the sync".
        composeTestRule.onNode(editableValue("#4caf50")).assertExists()

        composeTestRule.onNodeWithText("Confirm").performClick()
        assertEquals(Color(0xFF4CAF50), confirmed)
    }

    @Test
    fun colorPickerDialog_typingUnparsableHex_leavesConfirmedColorAtInitialValue() {
        var confirmed: Color? = null
        var dismissed = false

        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFF2196F3),
                onConfirm = { confirmed = it },
                onDismiss = { dismissed = true },
            )
        }

        composeTestRule.onNodeWithText("Hex Color").performTextReplacement("not-a-color")
        composeTestRule.waitForIdle()

        // ThemeColorGenerator.hexToArgb rejects the string, so the HSL state
        // must be untouched: still the initial blue's 206 degrees.
        composeTestRule.onNodeWithText("206°").assertExists()
        composeTestRule.onNode(editableValue("not-a-color")).assertExists()

        composeTestRule.onNodeWithText("Confirm").performClick()
        assertEquals(Color(0xFF2196F3), confirmed)
        assertTrue("Confirm must still dismiss after unparsable input", dismissed)
    }

    /**
     * The [index]th preset swatch. Presets are the dialog's only clickable nodes
     * that carry no text — the text field and both buttons do — and the row
     * composes them in ROYGBIV-plus-black/white order. Asserting the count first
     * means an index can never silently point at a different widget.
     */
    private fun presetAt(index: Int) =
        composeTestRule
            .onAllNodes(hasClickAction() and SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
            .assertCountEquals(PRESET_COUNT)[index]

    /** Matches a node whose editable value is exactly [value]. */
    private fun editableValue(value: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value))

    // ========== Preset Display Tests ==========
    // Note: We can't directly test preset colors visually in unit tests,
    // but we verify the dialog functions correctly with various initial colors

    @Test
    fun colorPickerDialog_rendersWithMaterialBlue() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFF2196F3),
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_rendersWithMaterialGreen() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFF4CAF50),
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    @Test
    fun colorPickerDialog_rendersWithMaterialRed() {
        composeTestRule.setContent {
            ColorPickerDialog(
                initialColor = Color(0xFFF44336),
                onConfirm = {},
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Hue").assertIsDisplayed()
    }

    private companion object {
        const val PRESET_COUNT = 9

        const val YELLOW_PRESET = 2
    }
}
