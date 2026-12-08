package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_ID
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.THEME_NAME
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.draftTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.loadedTheme
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.resText
import network.columba.app.ui.screens.ThemeEditorScreenFixtures.selectedColor
import network.columba.app.viewmodel.ThemeEditorState
import network.columba.app.viewmodel.ThemeEditorViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [ThemeEditorScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 095):
 * the accessibility tree of the real screen over a strict-mocked [ThemeEditorViewModel] — the
 * screen's only seam, reached through its default `hiltViewModel()` parameter, so the production
 * composable is rendered untouched.
 *
 * Four states, one per thing the editor can put on screen that nothing else characterizes:
 *  - create: `themeId = null` gives the "Create Theme" title (the parameter's ONLY visible effect —
 *    the loaded theme's own id is never rendered), a blank name field, and both save actions
 *    present-but-disabled because `state.themeName` is blank;
 *  - edit: the "Edit Theme" title over a named, described, non-harmonized theme, with the role
 *    readout naming the secondary role and the hex line showing the ViewModel's selected color;
 *  - the dark preview: `initialDarkTheme = true` starts the preview's tab row on Dark, which is the
 *    only way the caller's theme mode reaches this screen;
 *  - the color picker: the dialog's window, whose title names the selected role while its hex field
 *    is seeded from `getSelectedColor()` — two wirings that are easy to cross and invisible to the
 *    screen's own tree.
 *
 * Recorded at the plain host viewport, not inside `withWindowHeightDp`: the editor's body is one
 * non-lazy `verticalScroll` column, so unlike the `LazyColumn` case of plan §2.1(4) every row is
 * composed regardless of the frame, and the recorded tree already reports the true
 * `VerticalScrollAxisRange`. Trees come from [snapshotAllWindows] because the picker is a separate
 * compose window that a single-root interaction cannot see at all.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting; compare
 * runs must omit the flag entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThemeEditorScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun createMode_recordsEmptyEditorWithBothSaveActionsDisabled() {
        render(state = draftTheme)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeEditorScreen-createMode",
            state =
                "new theme (themeId null): 'Create Theme' title with Back / Cancel / Save / " +
                    "'Save & Apply' actions, empty 'Theme Name' and 'Description (Optional)' " +
                    "fields, harmonized hint with the switch on, three role swatches, and the " +
                    "preview card with Light Mode selected",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.theme_create_title),
            resText(R.string.back),
            resText(R.string.cancel),
            resText(R.string.theme_save),
            resText(R.string.theme_save_apply),
            resText(R.string.theme_name_label),
            resText(R.string.theme_description_label),
            resText(R.string.theme_colors_title),
            resText(R.string.theme_harmonized_hint),
            resText(R.string.theme_auto_harmonize),
            resText(R.string.theme_color_palette),
            resText(R.string.theme_change_color),
            resText(R.string.theme_preview_title),
            resText(R.string.theme_light_mode),
            resText(R.string.theme_dark_mode),
            resText(R.string.theme_preview_top_bar),
            resText(R.string.theme_role_surface_variant),
            ThemeEditorScreenFixtures.SECONDARY_SEED_HEX,
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.theme_edit_title),
            resText(R.string.theme_custom_hint),
            ThemeEditorScreenFixtures.PRIMARY_SEED_HEX,
            resText(R.string.color_picker_confirm),
        )
        // The scroll range is what makes the lower half of this screen reachable at all; a layout
        // that drops the scroll modifier strands the preview card below the window.
        assertTrue("the editor column must publish a scroll range:\n$tree", tree.contains("ScrollAxisRange"))
        // The guard itself, not only the tree that shows it: an unnamed theme must not be savable.
        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save), substring = false)
            .assertIsNotEnabled()
        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save_apply), substring = false)
            .assertIsNotEnabled()
    }

    @Test
    fun editMode_recordsLoadedThemeWithCustomColorsAndSecondaryRole() {
        render(state = loadedTheme, themeId = THEME_ID)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeEditorScreen-editMode",
            state =
                "existing theme (themeId 42) loaded as 'Ember Ash' with a description, custom " +
                    "(non-harmonized) colors and the secondary role selected: the title is 'Edit " +
                    "Theme', the harmonized switch is off with the custom hint, and the hex readout " +
                    "shows the secondary seed rather than the primary one",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.theme_edit_title),
            THEME_NAME,
            ThemeEditorScreenFixtures.THEME_DESCRIPTION,
            ThemeEditorScreenFixtures.SECONDARY_SEED_HEX,
            resText(R.string.theme_custom_hint),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.theme_create_title),
            resText(R.string.theme_harmonized_hint),
            ThemeEditorScreenFixtures.PRIMARY_SEED_HEX,
        )
        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save), substring = false)
            .assertIsEnabled()
        composeRule
            .onNodeWithContentDescription(resText(R.string.theme_save_apply), substring = false)
            .assertIsEnabled()
    }

    @Test
    fun darkPreviewMode_recordsPreviewTabsOnDarkTab() {
        render(state = draftTheme, initialDarkTheme = true)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeEditorScreen-darkPreviewMode",
            state =
                "new theme rendered for a dark app theme (initialDarkTheme true): the preview " +
                    "card's tab row starts on 'Dark Mode', which is the only visible effect of " +
                    "that parameter",
            tree = tree,
        )
        assertTreeHasContent(tree, resText(R.string.theme_light_mode), resText(R.string.theme_dark_mode))
        assertTrue(
            "exactly one node may report itself selected in this state:\n$tree",
            countOccurrences(tree, "Selected = 'true'") == 1,
        )
        composeRule
            .onAllNodes(hasText(resText(R.string.theme_dark_mode), substring = false) and selected())
            .assertCountEquals(1)
        composeRule
            .onAllNodes(hasText(resText(R.string.theme_light_mode), substring = false) and selected())
            .assertCountEquals(0)
    }

    @Test
    fun colorPickerOpen_recordsDialogSeededWithTheSelectedRoleAndColor() {
        render(state = loadedTheme, themeId = THEME_ID)
        composeRule
            .onNodeWithText(resText(R.string.theme_change_color), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "ThemeEditorScreen-colorPicker",
            state =
                "color picker opened from the 'Change Color' button of the loaded theme: the " +
                    "dialog title names the selected role ('Pick Secondary Color') while the hex " +
                    "field holds the ViewModel's selected color, plus the three slider labels and " +
                    "both answers",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            resText(R.string.theme_pick_color, resText(R.string.theme_role_secondary)),
            resText(R.string.color_picker_hex_color),
            resText(R.string.color_picker_hue),
            resText(R.string.color_picker_saturation),
            resText(R.string.color_picker_lightness),
            resText(R.string.color_picker_confirm),
            ThemeEditorScreenFixtures.SECONDARY_SEED_HEX,
        )
        assertTreeLacksContent(tree, ThemeEditorScreenFixtures.PRIMARY_SEED_HEX)
    }

    private fun render(
        state: ThemeEditorState,
        themeId: Long? = null,
        initialDarkTheme: Boolean = false,
    ) {
        val viewModel = mockk<ThemeEditorViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.getSelectedColor() } returns selectedColor
        composeRule.setContent {
            MaterialTheme {
                ThemeEditorScreen(
                    themeId = themeId,
                    onBackClick = {},
                    onSave = {},
                    initialDarkTheme = initialDarkTheme,
                    viewModel = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
     */
    private fun assertTreeHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    private fun assertTreeLacksContent(
        tree: String,
        vararg forbidden: String,
    ) {
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot must not contain $present; the captured tree was:\n$tree",
            present.isEmpty(),
        )
    }

    private fun countOccurrences(
        haystack: String,
        needle: String,
    ): Int = haystack.split(needle).size - 1

    private fun assertSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = snapshotFile(name)
        val contents = "# $state\n${tree.trimEnd()}\n"
        if (recordRequested()) {
            file.parentFile?.mkdirs()
            file.writeText(contents, Charsets.UTF_8)
            return
        }
        assertTrue(
            "Semantics snapshot '${file.path}' is missing. Re-run with -PrecordTexts to record it.",
            file.exists(),
        )
        val recorded = file.readText(Charsets.UTF_8)
        assertTrue(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    /** Matches a node that reports itself selected, as the preview's tab row does. */
    private fun selected() = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
}
