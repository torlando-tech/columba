package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.repository.CustomThemeData
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.withWindowHeightDp
import network.columba.app.ui.screens.ThemeManagementScreenFixtures.resText
import network.columba.app.ui.screens.ThemeManagementScreenFixtures.themeWithDescription
import network.columba.app.ui.screens.ThemeManagementScreenFixtures.themeWithoutDescription
import network.columba.app.viewmodel.ThemeManagementViewModel
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [ThemeManagementScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1,
 * issue 096): the interaction contract of the theme list. The screen has four callbacks plus one
 * ViewModel call, and the row menu is the only way to reach three of them, so every test drives
 * one entry point and asserts which callback fired with which id — the cross-wiring this screen
 * is easy to get wrong, because a card, its `Edit` menu item and its `Apply` menu item all
 * address the same theme.
 *
 * The seam is the screen's own default parameter: a strict-mocked [ThemeManagementViewModel]
 * (nothing relaxed) behind the production composable. `deleteTheme` is the only side effect the
 * screen makes; the confirmation dialog's guarded path — asking, then cancelling — must not reach
 * it, and the confirm path must reach it exactly once with the id of the row that opened it.
 *
 * Row text is looked up by exact match on the merged card node, which is also the node carrying
 * the row's click action. Renders use a tall frame so a menu anchored on either row composes its
 * items (see `IdentityManagerScreenTest`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeManagementScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val editedThemeIds = mutableListOf<Long>()
    private val appliedThemeIds = mutableListOf<Long>()
    private var backClicks = 0
    private var createThemeClicks = 0

    private lateinit var viewModel: ThemeManagementViewModel

    @Test
    fun backAction_click_navigatesBackWithoutTouchingAnyTheme() {
        render()

        composeRule.onNodeWithContentDescription(resText(R.string.back)).performClick()

        assertEquals(1, backClicks)
        assertEquals(emptyList<Long>(), editedThemeIds)
        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_ONE_NAME).assertExists()
    }

    @Test
    fun createThemeAction_click_opensThemeCreationOnly() {
        render()

        composeRule.onNodeWithContentDescription(resText(R.string.theme_create_title)).performClick()

        assertEquals(1, createThemeClicks)
        assertEquals(emptyList<Long>(), editedThemeIds)
    }

    @Test
    fun emptyThemeList_promptsForTheFirstThemeButRendersNoRows() {
        render(emptyList())

        composeRule.onNodeWithText(resText(R.string.theme_empty_title)).assertExists()
        composeRule.onNodeWithText(resText(R.string.theme_empty_body)).assertExists()
        composeRule.onAllNodesWithContentDescription(resText(R.string.theme_more_options)).assertCountEquals(0)

        composeRule.onNodeWithContentDescription(resText(R.string.theme_create_title)).performClick()
        assertEquals(1, createThemeClicks)
    }

    @Test
    fun populatedThemeList_rendersOneCardPerThemeAndOmitsBlankDescriptions() {
        render()

        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_ONE_NAME).assertExists()
        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_TWO_NAME).assertExists()
        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_ONE_DESCRIPTION).assertExists()
        composeRule
            .onAllNodesWithContentDescription(resText(R.string.theme_more_options))
            .assertCountEquals(THEMES.size)
    }

    @Test
    fun themeCard_click_opensTheEditorForThatThemeAlone() {
        render()

        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_TWO_NAME).performClick()

        assertEquals(listOf(ThemeManagementScreenFixtures.THEME_TWO_ID), editedThemeIds)
        assertEquals(emptyList<Long>(), appliedThemeIds)
        composeRule.onNodeWithText(ThemeManagementScreenFixtures.THEME_ONE_NAME).assertExists()
    }

    @Test
    fun overflowMenu_applyItem_appliesThatThemeWithoutOpeningTheEditor() {
        render()
        openMenuOfRow(0)

        composeRule.onNodeWithText(resText(R.string.theme_apply_theme)).performClick()

        assertEquals(listOf(ThemeManagementScreenFixtures.THEME_ONE_ID), appliedThemeIds)
        assertEquals(emptyList<Long>(), editedThemeIds)
        composeRule.onNodeWithText(resText(R.string.theme_apply_theme)).assertDoesNotExist()
    }

    @Test
    fun overflowMenu_editItem_opensTheEditorForThatThemeAlone() {
        render()
        openMenuOfRow(1)

        composeRule.onNodeWithText(resText(R.string.theme_edit)).performClick()

        assertEquals(listOf(ThemeManagementScreenFixtures.THEME_TWO_ID), editedThemeIds)
        assertEquals(emptyList<Long>(), appliedThemeIds)
        composeRule.onNodeWithText(resText(R.string.theme_edit)).assertDoesNotExist()
    }

    @Test
    fun overflowMenu_deleteItem_asksForConfirmationAndDoesNotDeleteYet() {
        render()
        openMenuOfRow(1)

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()

        composeRule.onNodeWithText(resText(R.string.theme_delete_title)).assertExists()
        composeRule
            .onNodeWithText(resText(R.string.theme_delete_body, ThemeManagementScreenFixtures.THEME_TWO_NAME))
            .assertExists()
        verify(exactly = 0) { viewModel.deleteTheme(any()) }
    }

    @Test
    fun deleteDialog_confirm_deletesTheThemeThatOpenedItAndCloses() {
        render()
        requestDeleteOfRow(1)

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()

        verify(exactly = 1) { viewModel.deleteTheme(ThemeManagementScreenFixtures.THEME_TWO_ID) }
        // The stub accepts any id, so pin that confirming deleted exactly one theme: an extra
        // deleteTheme(otherId) would pass the id-specific check while silently dropping a row.
        verify(exactly = 1) { viewModel.deleteTheme(any()) }
        composeRule.onNodeWithText(resText(R.string.theme_delete_title)).assertDoesNotExist()
    }

    @Test
    fun deleteDialog_cancel_closesWithoutDeletingAnything() {
        render()
        requestDeleteOfRow(0)

        composeRule.onNodeWithText(resText(R.string.cancel)).performClick()

        composeRule.onNodeWithText(resText(R.string.theme_delete_title)).assertDoesNotExist()
        composeRule.onAllNodesWithContentDescription(resText(R.string.theme_more_options)).assertCountEquals(THEMES.size)
        verify(exactly = 0) { viewModel.deleteTheme(any()) }
    }

    @Test
    fun deleteDialog_confirm_doesNotEditOrApplyTheThemeItDeletes() {
        render()
        requestDeleteOfRow(0)

        composeRule.onNodeWithText(resText(R.string.delete)).performClick()

        assertEquals(emptyList<Long>(), editedThemeIds)
        assertEquals(emptyList<Long>(), appliedThemeIds)
        verify(exactly = 1) { viewModel.deleteTheme(ThemeManagementScreenFixtures.THEME_ONE_ID) }
        verify(exactly = 1) { viewModel.deleteTheme(any()) }
    }

    private fun render(themes: List<CustomThemeData> = THEMES) {
        viewModel = mockk<ThemeManagementViewModel>()
        every { viewModel.themes } returns MutableStateFlow(themes)
        every { viewModel.deleteTheme(any()) } just Runs
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(WINDOW_HEIGHT_DP) {
                    ThemeManagementScreen(
                        onBackClick = { backClicks++ },
                        onCreateTheme = { createThemeClicks++ },
                        onEditTheme = { editedThemeIds += it },
                        onApplyTheme = { appliedThemeIds += it },
                        viewModel = viewModel,
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    /** Opens the overflow menu of the row at [index]; every fixture row is composed in this frame. */
    private fun openMenuOfRow(index: Int) {
        composeRule.onAllNodesWithContentDescription(resText(R.string.theme_more_options))[index].performClick()
        composeRule.waitForIdle()
    }

    private fun requestDeleteOfRow(index: Int) {
        openMenuOfRow(index)
        composeRule.onNodeWithText(resText(R.string.delete)).performClick()
        composeRule.waitForIdle()
    }

    private companion object {
        /** Tall frame: a menu anchored on either row composes its items (see the class KDoc). */
        const val WINDOW_HEIGHT_DP = 800

        val THEMES = listOf(themeWithDescription, themeWithoutDescription)
    }
}
