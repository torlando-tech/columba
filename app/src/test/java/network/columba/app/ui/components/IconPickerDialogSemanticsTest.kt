package network.columba.app.ui.components

import android.app.Application
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performSemanticsAction
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (harness plan §1) for [IconPickerDialog]: the accessibility tree of one
 * dialog state, committed as text under `app/src/test/resources/semantics/`.
 *
 * The captured state is the dialog's resting shape with an icon already chosen and
 * no search query, which is what a TalkBack user hears first: the title, the "Preview"
 * label, the three preview glyphs with the selected icon's name under them, both color
 * labels with their hex readouts (`#1E88E5`, `#FFFFFF`) and the "Tap a color to
 * customize" hint, the search field with its leading "Search" description, the result
 * list — a 14-row `CollectionInfo` with a scroll axis — publishing only the first
 * curated category ("People, 20 icons", described as "Expand"), and the Save / Clear /
 * Cancel actions. Rows below the fold are not composed at this window, so they are not
 * in the tree either; `IconPickerDialogFontScaleTest` pins what that costs at large
 * type and `.scratch/ui-extraction-harness/findings/icon-picker-dialog.md` has the fix.
 *
 * The grid items themselves carry no label at all — each is an unnamed `Surface`
 * whose only content is a private-use-area glyph from the MDI font — so the
 * glyph text is all the tree has to say about them, and the icon name line next to
 * the previews is the only thing naming the selection. That shape is pinned here
 * deliberately: adding `contentDescription`s to the grid, as
 * `.scratch/ui-extraction-harness/findings/icon-picker-dialog.md` suggests, shows
 * up as expected drift in this golden rather than passing unnoticed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class IconPickerDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun iconPickerDialog_heartSelectedWithoutQuery_matchesRecordedSemanticsTree() {
        composeRule.setContent {
            IconPickerDialog(
                currentIconName = SELECTED_ICON,
                currentForegroundColor = FOREGROUND_HEX,
                currentBackgroundColor = BACKGROUND_HEX,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }

        assertMatchesRecordedSnapshot(
            composeRule.snapshotAllWindows(),
            RESTING_SNAPSHOT_PATH,
            SNAPSHOT_HEADER,
        )
    }

    /**
     * The same dialog with the first curated category expanded and the list scrolled to its
     * grid, which is the only state in which the grid items exist in the tree at all. The
     * resting golden above cannot pin finding 1 — with every category collapsed it holds no
     * grid item — so this one carries the pin: 20 `Surface`s that publish a click action and
     * nothing but a private-use-area glyph, with no name anywhere. Adding the
     * `contentDescription`s the finding suggests moves this golden, which is the point.
     *
     * The frame clock is parked and advanced by hand (`IconPickerDialogTest`'s recipe)
     * because the dialog's `OutlinedTextField` never reaches idle on its own here, and the
     * list is driven by its own `ScrollToIndex` action rather than an injected swipe
     * (`findings/robolectric-verticalscroll-scroll-execution.md`).
     */
    @Test
    fun iconPickerDialog_firstCategoryExpandedAndScrolled_matchesRecordedSemanticsTree() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            IconPickerDialog(
                currentIconName = SELECTED_ICON,
                currentForegroundColor = FOREGROUND_HEX,
                currentBackgroundColor = BACKGROUND_HEX,
                onConfirm = { _, _, _ -> },
                onDismiss = {},
            )
        }
        settleParkedClock()

        composeRule
            .onNode(hasText(CATEGORY_NAME, substring = true))
            .performSemanticsAction(SemanticsActions.OnClick)
        settleParkedClock()

        composeRule.onNode(hasScrollToIndexAction())
            .performSemanticsAction(SemanticsActions.ScrollToIndex) { it(GRID_ROW_INDEX) }
        settleParkedClock()

        assertMatchesRecordedSnapshot(
            composeRule.snapshotAllWindows(),
            EXPANDED_SNAPSHOT_PATH,
            EXPANDED_SNAPSHOT_HEADER,
        )
    }

    /**
     * Compares [actual] with the golden at [resourcePath]. A missing golden is recorded and
     * the test fails, so a first run can never pass vacuously: the recorded tree has to be
     * reviewed and committed. Header lines — any line starting with `#` at column 0 —
     * document the captured state and are excluded from the comparison; no tree line starts
     * there.
     */
    private fun assertMatchesRecordedSnapshot(
        actual: String,
        resourcePath: String,
        header: String,
    ) {
        val file = snapshotFile(resourcePath)
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(header + actual, Charsets.UTF_8)
            fail("Recorded new semantics snapshot at ${file.path}. Review it, then re-run to compare.")
        }
        val recorded = file.readText(Charsets.UTF_8)
            .lines()
            .filterNot { it.startsWith(SNAPSHOT_COMMENT_PREFIX) }
            .joinToString("\n")
            .trim()
        assertEquals(
            "Semantics tree drifted from ${file.path}; re-record only if the change is intentional.",
            recorded,
            actual.trim(),
        )
    }

    /**
     * Advance the parked frame clock and the main looper until the composition has settled,
     * so the captured tree is the settled one rather than mid-animation.
     */
    private fun settleParkedClock() {
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
        composeRule.mainClock.advanceTimeBy(1_000)
        shadowOf(Looper.getMainLooper()).runToEndOfTasks()
    }

    private fun snapshotFile(resourcePath: String): File {
        val cwd = File("").absoluteFile
        if (File(cwd, "settings.gradle.kts").exists()) return File(cwd, "app/$resourcePath")
        if (File(cwd, "src/test/resources").isDirectory) return File(cwd, resourcePath)
        var dir: File = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/$resourcePath")
    }

    private companion object {
        const val SELECTED_ICON = "heart"

        const val FOREGROUND_HEX = "FFFFFF"

        const val BACKGROUND_HEX = "1E88E5"

        const val RESTING_SNAPSHOT_PATH = "src/test/resources/semantics/IconPickerDialog.txt"

        const val EXPANDED_SNAPSHOT_PATH = "src/test/resources/semantics/IconPickerDialog-expandedCategory.txt"

        /** The curated category expanded, and the grid row that follows its header. */
        const val CATEGORY_NAME = "People"

        const val GRID_ROW_INDEX = 1

        val EXPANDED_SNAPSHOT_HEADER =
            """
            # Layer A semantics snapshot for IconPickerDialog (harness issue 016), second state:
            #   the same dialog as IconPickerDialog.txt, but with the "People" category expanded
            #   (header clicked) and the result list driven to its row 1 by ScrollToIndex, so the
            #   category's icon grid is composed inside the tree.
            # Why: the resting golden holds no grid item, so only this one pins finding 1 — the
            #   grid items are unnamed clickable Surfaces whose only published content is an MDI
            #   glyph from the private use area.
            # Rendering: merged semantics tree of every window (AlertDialog is its own root);
            #   node ids and bounds stripped by snapshotTree(); object identities normalized.
            #
            """.trimIndent() + "\n"

        const val SNAPSHOT_COMMENT_PREFIX = "#"

        val SNAPSHOT_HEADER =
            """
            # Layer A semantics snapshot for IconPickerDialog (harness issue 016).
            # State: dialog freshly opened with currentIconName = "heart",
            #   currentForegroundColor = "FFFFFF", currentBackgroundColor = "1E88E5", empty search
            #   query (so the curated categories are shown, not search results), Clear visible
            #   because an icon is set, nothing clicked and no user interaction.
            # Rendering: merged semantics tree of every window (AlertDialog is its own root);
            #   node ids and bounds stripped by snapshotTree(); object identities normalized.
            #
            """.trimIndent() + "\n"
    }
}
