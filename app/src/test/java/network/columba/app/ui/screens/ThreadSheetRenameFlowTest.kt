package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B, the rename-dialog paths of [ThreadSheet] (issue 097): `onRename` with the edited
 * title, `onRename(id, null)` from `Reset to automatic`, the saveability guard for an
 * unchanged value, and the guard that offers no reset when the thread has only an automatic
 * excerpt — reached through both of the dialog's entry points, the row's `⋮` menu and the
 * selection bar's overflow.
 *
 * These live in their own class, on Robolectric's DEFAULT device shape, because the rename
 * dialog never reaches idle inside a pinned phone window: with `@Config(qualifiers =
 * "w411dp-h891dp")` (what `ThreadSheetTest` pins so its whole sheet fits) the first
 * `waitForIdle()` after the dialog opens spins until Espresso's 60s idling timeout, and with
 * the test clock parked the dialog never composes at all. The same dialog at this shape is
 * idle-safe (`ThreadRenameDialogTest`), and the sheet's other `AlertDialog` — the delete
 * confirmation, which has no focused field — idles at either shape, so it is this dialog's
 * focused `OutlinedTextField` under a pinned shape. Filed as
 * `findings/thread-rename-dialog-never-idles-under-pinned-phone-viewport.md`.
 *
 * Each test carries only the rows it needs, and dormant/archived stay empty: at ~470x320dp the
 * sheet's list is short, and a fixture row below the fold is not composed at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ThreadSheetRenameFlowTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    private val renames = mutableListOf<Pair<String, String?>>()

    @Before
    fun setUp() {
        renames.clear()
    }

    private fun row(
        hex: String,
        title: String?,
        unread: Int = 0,
        autoTitle: String? = null,
    ) = ThreadRowUi(
        threadIdHex = hex,
        title = title,
        autoTitle = autoTitle,
        preview = "hotel is booked",
        timestamp = System.currentTimeMillis() - 30_000,
        unreadCount = unread,
    )

    private fun setSheet(vararg active: ThreadRowUi) {
        val state =
            ThreadSheetUiState(
                active = active.toList(),
                main = ThreadMainRowUi(preview = "hello", timestamp = System.currentTimeMillis() - 30_000),
                currentThreadIdHex = active.firstOrNull()?.threadIdHex,
            )
        composeTestRule.setContent {
            MaterialTheme {
                ThreadSheet(
                    state = state,
                    onDismiss = {},
                    onThreadClick = {},
                    onMainClick = {},
                    onCreateThread = {},
                    onRename = { id, title -> renames += id to title },
                    onMarkRead = {},
                    onArchive = {},
                    onUnarchive = {},
                    onReopenThread = {},
                    onDelete = {},
                )
            }
        }
        composeTestRule.waitForIdle()
    }

    /** Opens the rename dialog of the row menu at [menuIndex] and pins that it is up. */
    private fun openRenameDialog(menuIndex: Int = 0) {
        composeTestRule.onAllNodesWithContentDescription("Thread actions")[menuIndex].performClick()
        composeTestRule.onNodeWithText("Rename").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Rename thread").assertIsDisplayed()
    }

    @Test
    fun rowMenuRename_commitsEditedTitleAndCloses() {
        setSheet(row("01", "Trip planning", unread = 3))

        openRenameDialog()

        // An unchanged value must not be savable (threads-spec §6.2).
        composeTestRule.onNodeWithText("Save").assertIsNotEnabled()

        composeTestRule
            .onNode(hasSetTextAction() and hasText("Trip planning"))
            .performTextReplacement("Weekend hike")
        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01" to "Weekend hike"), renames)
        composeTestRule.onNodeWithText("Rename thread").assertDoesNotExist()
    }

    @Test
    fun rowMenuRename_resetWritesNullTitle() {
        setSheet(row("01", "Trip planning"))

        openRenameDialog()

        composeTestRule.onNodeWithText("Reset to automatic").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01" to null), renames)
        composeTestRule.onNodeWithText("Rename thread").assertDoesNotExist()
    }

    @Test
    fun rowMenuRename_hidesResetWhenTitleIsAutomatic() {
        // No stored title, only an automatic excerpt: there is nothing to reset.
        setSheet(row("02", null, autoTitle = "Build notes"))

        openRenameDialog()

        composeTestRule.onNodeWithText("Reset to automatic").assertDoesNotExist()
    }

    @Test
    fun selectionOverflowRename_opensDialogForSelectedRowAndCommits() {
        setSheet(row("01", "Trip planning", unread = 3))

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.onNodeWithContentDescription("Thread actions").performClick()
        composeTestRule.onNodeWithText("Rename").performClick()
        composeTestRule.waitForIdle()

        // The rename dialog owns the row now: selection mode is left behind.
        composeTestRule.onNodeWithText("1 selected").assertDoesNotExist()
        composeTestRule.onNodeWithText("Rename thread").assertIsDisplayed()

        composeTestRule
            .onNode(hasSetTextAction() and hasText("Trip planning"))
            .performTextReplacement("Weekend hike")
        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01" to "Weekend hike"), renames)
    }
}
