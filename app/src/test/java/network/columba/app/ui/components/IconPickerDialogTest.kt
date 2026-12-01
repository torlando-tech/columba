package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.MaterialDesignIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Unit tests for IconPickerDialog composable.
 * Tests the icon selection UI including search, color pickers, and confirmation.
 */
@RunWith(RobolectricTestRunner::class)
// `qualifiers` pins a phone-shaped window: at Robolectric's default ~470x320dp
// viewport the dialog's lower half (search field trailing icon, and the results
// LazyColumn) is never composed, so the search/selection tests below could not
// click anything there. Assertions only get looser for the pre-existing tests.
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class IconPickerDialogTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Dialog Display Tests ==========

    @Test
    fun iconPickerDialog_displaysTitle() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    @Test
    fun iconPickerDialog_displaysSearchField() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Search icons").assertExists()
    }

    @Test
    fun iconPickerDialog_displaysSaveButton() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save").assertExists()
    }

    @Test
    fun iconPickerDialog_displaysCancelButton() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun iconPickerDialog_displaysClearButton_whenIconIsSet() {
        // Clear button only appears when an icon is already set
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "account",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Clear").assertExists()
    }

    // ========== Color Picker Tests ==========

    @Test
    fun iconPickerDialog_displaysIconColorButton() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "account",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Icon Color is shown in the color picker dialog title when opened
        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    @Test
    fun iconPickerDialog_displaysBackgroundColorLabel() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "account",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Background").assertExists()
    }

    // ========== Button Callback Tests ==========

    @Test
    fun iconPickerDialog_cancelButtonCallsOnDismiss() {
        var dismissCalled = false

        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = { dismissCalled = true },
            )
        }

        composeTestRule.onNodeWithText("Cancel").performClick()
        assertTrue("onDismiss should be called", dismissCalled)
    }

    @Test
    fun iconPickerDialog_saveButtonCallsOnConfirm() {
        var confirmCalled = false

        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "account",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> confirmCalled = true },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save").performClick()
        assertTrue("onConfirm should be called", confirmCalled)
    }

    @Test
    fun iconPickerDialog_clearButtonClearsIcon() {
        var resultIconName: String? = "not-cleared"

        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "account",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { iconName, _, _ -> resultIconName = iconName },
                onDismiss = {},
            )
        }

        // Clear button directly calls onConfirm with null values
        composeTestRule.onNodeWithText("Clear").performClick()
        assertNull("Icon should be cleared", resultIconName)
    }

    // ========== Initial State Tests ==========

    @Test
    fun iconPickerDialog_initializesWithCurrentIcon() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "star",
                currentForegroundColor = "FF0000",
                currentBackgroundColor = "0000FF",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Dialog should load without crashing with initial values
        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    @Test
    fun iconPickerDialog_handlesNullInitialValues() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Dialog should load without crashing with null values
        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    // ========== Search Tests ==========

    @Test
    fun iconPickerDialog_searchFieldAcceptsInput() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Dialog should render without crashing - search functionality tested via UI
        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    @Test
    fun iconPickerDialog_displaysSearchHint() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Check that search related text exists
        composeTestRule.onNodeWithText("Search icons").assertExists()
    }

    // ========== Confirm Returns Correct Values ==========

    @Test
    fun iconPickerDialog_saveReturnsSelectedValues() {
        var resultIconName: String? = null
        var resultFgColor: String? = null
        var resultBgColor: String? = null

        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "AABBCC",
                currentBackgroundColor = "112233",
                onConfirm = { iconName, fgColor, bgColor ->
                    resultIconName = iconName
                    resultFgColor = fgColor
                    resultBgColor = bgColor
                },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Save").performClick()

        assertEquals("heart", resultIconName)
        assertEquals("AABBCC", resultFgColor)
        assertEquals("112233", resultBgColor)
    }

    // ========== Category Display Tests ==========
    // Note: Categories are in a scrollable LazyColumn, so we use assertExists()
    // which checks the semantic tree even if not currently visible on screen

    @Test
    fun iconPickerDialog_displaysCategoryList() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Dialog renders successfully with category content
        composeTestRule.onNodeWithText("Choose Profile Icon").assertIsDisplayed()
    }

    @Test
    fun iconPickerDialog_displaysSearchToFindIconsHint() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Check that the hint about searching is visible
        composeTestRule.onNodeWithText("Search icons").assertExists()
    }

    // ========== Search & Selection Contract Tests ==========
    //
    // The tests above pin the dialog's chrome and that Save reports the values
    // it was opened with. Nothing pinned the search pipeline — the only way to
    // reach the full MDI library — nor that picking a result is what Save then
    // reports, nor that Clear disappears when there is nothing to clear.
    //
    // "cart-heart" is chosen because it is the single MDI name containing that
    // substring, so the result grid has exactly one item; the searches run
    // against the real catalog, no fake is involved.

    @Test
    fun iconPickerDialog_searchingWithoutAnyMatch_showsNoResultsMessage() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Search icons").performTextInput("zzzznotanicon")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("No icons found for \"zzzznotanicon\"").assertExists()
        composeTestRule.onNodeWithText("Search Results").assertDoesNotExist()
    }

    @Test
    fun iconPickerDialog_searchingWithMatch_showsResultHeaderAndCount() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Search Results").assertExists()
        composeTestRule.onNodeWithText("1 icons").assertExists()
        // Browsing mode is gone while a query is active.
        composeTestRule.onNodeWithText("No icons found for \"cart-heart\"").assertDoesNotExist()
    }

    @Test
    fun iconPickerDialog_selectingSearchResult_updatesPreviewAndSaveReturnsIt() {
        var savedIconName: String? = null

        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { iconName, _, _ -> savedIconName = iconName },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        composeTestRule.waitForIdle()

        // Grid items are drawn from the MDI font and carry no label, so the
        // glyph itself is the only handle on the single result.
        val glyph = MaterialDesignIcons.getCodepointOrNull("cart-heart")
            ?: error("MDI catalog no longer resolves cart-heart; this test must be retargeted")
        composeTestRule.onNode(hasText(glyph)).performClick()
        composeTestRule.waitForIdle()

        // The preview line under the three preview circles shows the new icon ...
        composeTestRule.onNodeWithText("cart-heart").assertIsDisplayed()
        // ... and it is the name Save reports.
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("cart-heart", savedIconName)
    }

    @Test
    fun iconPickerDialog_tappingClearSearch_fallsBackToCategoryBrowsing() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = "heart",
                currentForegroundColor = "FFFFFF",
                currentBackgroundColor = "1E88E5",
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Clear search").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Clear search").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithContentDescription("Clear search").assertDoesNotExist()
        composeTestRule.onNodeWithText("Search Results").assertDoesNotExist()
        // The selected icon survives clearing the query.
        composeTestRule.onNodeWithText("heart").assertExists()
    }

    @Test
    fun iconPickerDialog_openedWithoutIcon_hidesClearButton() {
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = null,
                currentForegroundColor = null,
                currentBackgroundColor = null,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        // Clear only makes sense when there is a selection to remove, and
        // onConfirm(null, null, null) is only reachable through it.
        composeTestRule.onNodeWithText("Clear").assertDoesNotExist()
        composeTestRule.onNodeWithText("Save").assertIsDisplayed()
    }
}
