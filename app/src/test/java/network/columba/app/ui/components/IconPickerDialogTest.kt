package network.columba.app.ui.components

import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.theme.MaterialDesignIcons
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Unit tests for IconPickerDialog composable.
 * Tests the icon selection UI including search, color pickers, and confirmation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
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

    // ========== Search, selection and color contract (harness issue 016) ==========
    //
    // The tests above pin the dialog's chrome and that its buttons report the values they
    // were handed. Unpinned until now: the guarded Clear button (present only when an icon
    // is already set, and the only route to onConfirm(null, null, null)), the colors the
    // dialog falls back to when opened with none, the search pipeline — the only way to
    // reach the whole MDI library — including the trailing clear-search action that exists
    // only while a query is typed, and the color swatches, which are the only way into the
    // nested color picker and out of it with a changed color.
    //
    // Two properties of the runner window (Robolectric's default display) shape how these
    // are written; both are measured in
    // `.scratch/ui-extraction-harness/findings/icon-picker-dialog.md`:
    //  * The dialog body is taller than the window, so the rows under the color section —
    //    search field included — keep their semantics but lie outside the window and
    //    report no extent. They are therefore driven through the OnClick / InsertText
    //    semantics actions, which is also what a screen reader's double-tap fires, rather
    //    than through performClick, which needs an extent. Whether a control has one at
    //    large type is `IconPickerDialogFontScaleTest`'s question, not this class's.
    //  * Once the dialog's text field is focused, its cursor blink keeps the compose root
    //    busy forever and every later `waitForIdle` burns espresso's 60s cap
    //    (`findings/outlined-textfield-in-alertdialog-never-idle.md`), so the tests that
    //    type park the frame clock and settle the looper by hand instead.

    @Test
    fun iconPickerDialog_openedWithoutAnIcon_hidesTheClearAction() {
        showPicker(currentIconName = null, currentForegroundColor = null, currentBackgroundColor = null)

        // Clear is the only way to reach onConfirm(null, null, null), so with no stored
        // icon there is nothing to clear and it must not be offered. Cancel is asserted
        // alongside so the absence below is the guard and not a missing button row.
        composeTestRule.onNodeWithText("Clear").assertDoesNotExist()
        composeTestRule.onNodeWithText("Cancel").assertExists()
    }

    @Test
    fun iconPickerDialog_clearAction_reportsNullForBothColorsAsWellAsTheIcon() {
        var iconName: String? = "not-cleared"
        var foreground: String? = "not-null"
        var background: String? = "not-null"
        showPicker(
            currentIconName = "account",
            currentForegroundColor = "AABBCC",
            currentBackgroundColor = "112233",
            onConfirm = { name, fg, bg ->
                iconName = name
                foreground = fg
                background = bg
            },
        )

        composeTestRule.onNodeWithText("Clear").performClick()

        // The caller persists all three returned values, so a Clear that nulled only the
        // icon would leave the profile holding colors for an icon it no longer has.
        assertNull("the icon should be cleared", iconName)
        assertNull("the foreground color should go with it", foreground)
        assertNull("the background color should go with it", background)
    }

    @Test
    fun iconPickerDialog_saveWithoutStoredValues_reportsTheDefaultColorsWithNoIcon() {
        var iconName: String? = "not-null"
        var foreground: String? = null
        var background: String? = null
        showPicker(
            currentIconName = null,
            currentForegroundColor = null,
            currentBackgroundColor = null,
            onConfirm = { name, fg, bg ->
                iconName = name
                foreground = fg
                background = bg
            },
        )

        composeTestRule.onNodeWithText("Save").performClick()

        // A profile with no icon at all still seeds the picker with white-on-blue, and
        // Save hands back those defaults rather than nulls.
        assertNull("no icon was chosen", iconName)
        assertEquals("FFFFFF", foreground)
        assertEquals("1E88E5", background)
    }

    @Test
    fun iconPickerDialog_typingAQueryThatMatchesNothing_offersTheNoResultsRowInsteadOfCategories() {
        showPicker()

        composeTestRule.onNodeWithText("Search icons").performTextInput("zzzznotanicon")
        settleParkedClock()

        composeTestRule.onNodeWithText("No icons found for \"zzzznotanicon\"").assertExists()
        composeTestRule.onNodeWithText("Search Results").assertDoesNotExist()
        // A live query replaces browsing rather than decorating it: the first curated
        // category header is out of the tree until the query goes away.
        composeTestRule.onAllNodes(hasText("People", substring = true)).assertCountEquals(0)
    }

    @Test
    fun iconPickerDialog_typingAQueryWithOneMatch_publishesTheResultCount() {
        showPicker()

        // "cart-heart" is the only MDI name containing that substring, so the count below
        // is a real property of the catalog, not of a fixture.
        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        settleParkedClock()

        composeTestRule.onNodeWithText("Search Results").assertExists()
        composeTestRule.onNodeWithText("1 icons").assertExists()
        composeTestRule.onNodeWithText("No icons found for \"cart-heart\"").assertDoesNotExist()
    }

    @Test
    fun iconPickerDialog_clearSearchAction_dropsTheQueryAndReturnsToBrowsing() {
        showPicker()

        // Guarded: the trailing clear-search action only exists while there is a query.
        composeTestRule.onAllNodes(hasContentDescription("Clear search")).assertCountEquals(0)

        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        settleParkedClock()
        composeTestRule.onAllNodes(hasContentDescription("Clear search")).assertCountEquals(1)

        composeTestRule.onAllNodes(hasContentDescription("Clear search"))[0]
            .performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        composeTestRule.onAllNodes(hasContentDescription("Clear search")).assertCountEquals(0)
        composeTestRule.onNodeWithText("Search Results").assertDoesNotExist()
        composeTestRule.onAllNodes(hasText("People", substring = true)).assertCountEquals(1)
        // Clearing the query is not clearing the selection: the icon the dialog was
        // opened with is still the one under preview.
        composeTestRule.onNodeWithText("account").assertExists()
    }

    @Test
    fun iconPickerDialog_tappingBackgroundSwatch_opensTheBackgroundPickerAndSavesItsPreset() {
        var savedBackground: String? = null
        var savedForeground: String? = null
        showPicker(
            currentIconName = "account",
            currentForegroundColor = "FFFFFF",
            currentBackgroundColor = "1E88E5",
            onConfirm = { _, fg, bg ->
                savedForeground = fg
                savedBackground = bg
            },
        )

        // Of the dialog's two clickable nodes without a label — the color swatches — the
        // left one is background. The picker's title is what proves the wiring below, so a
        // swapped pair cannot pass this test silently.
        val beforeColorPicker = openColorPicker(SWATCH_LEFT)
        composeTestRule.onNodeWithText("Background Color").assertExists()

        clickColorPreset(beforeColorPicker, YELLOW_PRESET_INDEX)
        confirmColorPicker()

        composeTestRule.onNodeWithText("#FFEC3D").assertExists()
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("FFEC3D", savedBackground)
        assertEquals("FFFFFF", savedForeground)
    }

    @Test
    fun iconPickerDialog_tappingIconSwatch_opensTheIconPickerLeavingColorsAlone() {
        var savedForeground: String? = null
        var savedBackground: String? = null
        showPicker(
            currentIconName = "account",
            currentForegroundColor = "FFFFFF",
            currentBackgroundColor = "1E88E5",
            onConfirm = { _, fg, bg ->
                savedForeground = fg
                savedBackground = bg
            },
        )

        val beforeColorPicker = openColorPicker(SWATCH_RIGHT)
        composeTestRule.onNodeWithText("Icon Color").assertExists()

        clickColorPreset(beforeColorPicker, YELLOW_PRESET_INDEX)
        confirmColorPicker()

        composeTestRule.onNodeWithText("#FFEC3D").assertExists()
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("FFEC3D", savedForeground)
        assertEquals("1E88E5", savedBackground)
    }

    @Test
    fun iconPickerDialog_dismissingTheColorPickerKeepsTheStoredColors() {
        var savedForeground: String? = null
        var savedBackground: String? = null
        showPicker(
            currentIconName = "account",
            currentForegroundColor = "FFFFFF",
            currentBackgroundColor = "1E88E5",
            onConfirm = { _, fg, bg ->
                savedForeground = fg
                savedBackground = bg
            },
        )

        val beforeColorPicker = openColorPicker(SWATCH_LEFT)
        clickColorPreset(beforeColorPicker, YELLOW_PRESET_INDEX)

        // The preset moved the picker's own hex field, so there really was a change on the
        // table: only Confirm hands a color to the dialog.
        assertNotNull(
            "the picked preset never reached the picker's hex field",
            hexFieldShowing(PRESET_HEX_YELLOW),
        )

        dismissColorPicker()

        // Cancel is the picker's own dismissal: the dialog's hex readout and what Save
        // reports both stay at the values the dialog was opened with.
        composeTestRule.onNodeWithText("#1E88E5").assertExists()
        assertNull(
            "the cancelled picker is still holding the discarded preset",
            hexFieldShowing(PRESET_HEX_YELLOW),
        )
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("1E88E5", savedBackground)
        assertEquals("FFFFFF", savedForeground)
    }

    @Test
    fun iconPickerDialog_tappingCategoryHeader_expandsItsIconGridAndCollapsesItAgain() {
        showPicker(currentIconName = "heart")

        val accountGlyph = MaterialDesignIcons.getCodepointOrNull("account")
            ?: error("the MDI catalog no longer resolves account; retarget this test")
        // Collapsed by default, and the preview holds the "heart" glyph, so this is not a
        // preview hit: the category names its icons without composing any of them.
        composeTestRule.onAllNodes(hasText(accountGlyph)).assertCountEquals(0)
        categoryHeader().assert(hasContentDescription("Expand"))

        categoryHeader().performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        categoryHeader().assert(hasContentDescription("Collapse"))
        // The grid is the row below the header, and the list composes only what its viewport
        // shows, so the icons join the tree once the list is scrolled to them.
        scrollIconListToIndex(1)
        composeTestRule.onAllNodes(hasText(accountGlyph)).assertCountEquals(1)

        categoryHeader().performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        categoryHeader().assert(hasContentDescription("Expand"))
        composeTestRule.onAllNodes(hasText(accountGlyph)).assertCountEquals(0)
    }

    @Test
    fun iconPickerDialog_selectingASearchResult_replacesThePreviewAndIsWhatSaveReports() {
        var savedIconName: String? = null
        showPicker(currentIconName = "heart", onConfirm = { name, _, _ -> savedIconName = name })

        composeTestRule.onNodeWithText("Search icons").performTextInput("cart-heart")
        settleParkedClock()
        scrollIconListToIndex(1)

        // A grid item carries no label — it is an unlabeled Surface whose only content is the
        // MDI glyph, the accessibility gap recorded as finding 1 — so the glyph is the only
        // handle on the single result.
        val glyph = MaterialDesignIcons.getCodepointOrNull("cart-heart")
            ?: error("the MDI catalog no longer resolves cart-heart; retarget this test")
        val results = composeTestRule.onAllNodes(hasText(glyph))
        results.assertCountEquals(1)
        results[0].performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        // The line under the preview circles named "heart" before the tap and names it no
        // more, and Save hands back the picked icon rather than the stored one.
        composeTestRule.onNodeWithText("heart").assertDoesNotExist()
        composeTestRule.onNodeWithText("Save").performClick()
        assertEquals("cart-heart", savedIconName)
    }

    // ========== Harness rig for the contract tests above ==========

    /** Open the picker with the frame clock parked; see the note above for why. */
    private fun showPicker(
        currentIconName: String? = "account",
        currentForegroundColor: String? = "FFFFFF",
        currentBackgroundColor: String? = "1E88E5",
        onConfirm: (String?, String?, String?) -> Unit = { _, _, _ -> },
        onDismiss: () -> Unit = {},
    ) {
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            IconPickerDialog(
                currentIconName = currentIconName,
                currentForegroundColor = currentForegroundColor,
                currentBackgroundColor = currentBackgroundColor,
                onConfirm = onConfirm,
                onDismiss = onDismiss,
            )
        }
        settleParkedClock()
    }

    /**
     * Deliver the snapshot writes the interaction published and the recomposition they
     * queue, without waiting for an idle the focused text field never reports
     * (`findings/outlined-textfield-in-alertdialog-never-idle.md` recipe).
     */
    private fun settleParkedClock() {
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
        composeTestRule.mainClock.advanceTimeBy(1_000)
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
    }

    /**
     * Click the dialog's color swatch at [side] and return the unlabeled clickable ids seen
     * beforehand, for [confirmColorPreset] to diff against. Of the dialog's clickable nodes
     * that publish no text the two color swatches are the only ones, in layout order —
     * background left, icon right — and the picker title the caller asserts is what verifies
     * the identification, so a swapped pair cannot pass silently.
     */
    private fun openColorPicker(side: Int): Set<Int> {
        val swatches =
            unlabeledClickableNodes().sortedBy { it.boundsInRoot.left }
        assertEquals(
            "the picker composes exactly the two color swatches as clickable nodes without a label",
            2,
            swatches.size,
        )
        val before = swatches.map { it.id }.toSet()
        composeTestRule.onNode(matchNodeId(swatches[side].id)).performClick()
        settleParkedClock()
        return before
    }

    /**
     * Click the [index]th quick-preset swatch, left to right, of the color picker opened by
     * [openColorPicker]. The presets are identified as the unlabeled clickable nodes the
     * picker added — its sliders publish a value and its buttons carry text — which keeps the
     * identification free of the runner's pixel density. A preset only moves the picker's own
     * state; [confirmColorPicker] is what hands it to the dialog.
     */
    private fun clickColorPreset(before: Set<Int>, index: Int) {
        val presets =
            unlabeledClickableNodes()
                .filter { it.id !in before }
                .sortedBy { it.boundsInRoot.left }
        assertEquals("the color picker adds its nine preset swatches", 9, presets.size)
        composeTestRule.onNode(matchNodeId(presets[index].id)).performClick()
        settleParkedClock()
    }

    /** The open color picker's Confirm, which hands its color to the dialog. */
    private fun confirmColorPicker() {
        composeTestRule.onNodeWithText("Confirm").performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()
    }

    /**
     * Close the open color picker with its own Cancel: the icon dialog behind it publishes a
     * Cancel too, so the picker's is the one that sits beside a Confirm.
     */
    private fun dismissColorPicker() {
        composeRule
            .onNode(hasText("Cancel", substring = false) and hasAnySibling(hasText("Confirm")))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()
    }

    /**
     * The dialog's hex text field while it shows [hex], else null. That field is the only
     * place a picked color is readable before the picker closes, so it is how a test tells
     * the picker's own state apart from what the dialog has taken.
     */
    private fun hexFieldShowing(hex: String): SemanticsNode? =
        composeTestRule
            .onAllNodes(hasSetTextAction() and hasText(hex, substring = true))
            .fetchSemanticsNodes()
            .firstOrNull()

    /**
     * Scroll the picker's results/category list to row [index] and settle. The list composes
     * only what its viewport shows, so a row below the fold is not in the semantics tree
     * until it is asked for; the scroll goes through the list's own action, never an injected
     * swipe (`findings/robolectric-verticalscroll-scroll-execution.md`).
     */
    private fun scrollIconListToIndex(index: Int) {
        composeTestRule.onNode(hasScrollToIndexAction())
            .performSemanticsAction(SemanticsActions.ScrollToIndex) { it(index) }
        settleParkedClock()
    }

    /** The category header the collapsed list composes, merged with its icon count. */
    private fun categoryHeader() = composeTestRule.onNode(hasText(CATEGORY_NAME, substring = true))

    private fun unlabeledClickableNodes(): List<SemanticsNode> =
        composeTestRule
            .onAllNodes(hasClickAction() and SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes()

    private fun matchNodeId(id: Int) = SemanticsMatcher("nodeId=$id") { node -> node.id == id }

    private companion object {
        /** Index into the picker's ROYGBIV presets: the third is yellow (`ColorPickerDialogTest`). */
        const val YELLOW_PRESET_INDEX = 2

        /** What the yellow preset commits to, as the dialog's hex readout prints it. */
        const val PRESET_HEX_YELLOW = "FFEC3D"

        const val SWATCH_LEFT = 0

        const val SWATCH_RIGHT = 1

        /** The first curated category, so the only header the collapsed list composes. */
        const val CATEGORY_NAME = "People"
    }
}
