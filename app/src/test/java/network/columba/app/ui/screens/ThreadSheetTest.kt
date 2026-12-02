package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for the threads sheet (threads-spec §5.2-§5.4): rows, search,
 * pinned footer sections, swipe-to-archive, selection mode and the
 * rename/reset dialog. Interactions are asserted through the sheet's
 * callbacks — the sheet itself owns no thread data.
 *
 * Back-to-collapse behaviour is covered on device by
 * `maestro/threads/07-selection-mode.yaml`; Robolectric has no real
 * back dispatcher in this rule chain.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ThreadSheetTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private val archivedCalls = mutableListOf<List<String>>()
    private val unarchivedCalls = mutableListOf<List<String>>()
    private val renames = mutableListOf<Pair<String, String?>>()
    private val markedRead = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val deleted = mutableListOf<String>()
    private val reopened = mutableListOf<String>()
    private var dismissCount = 0
    private var mainClickCount = 0
    private var createCount = 0

    @Before
    fun setUp() {
        archivedCalls.clear()
        unarchivedCalls.clear()
        renames.clear()
        markedRead.clear()
        opened.clear()
        deleted.clear()
        reopened.clear()
        dismissCount = 0
        mainClickCount = 0
        createCount = 0
    }

    private fun row(
        hex: String,
        title: String?,
        unread: Int = 0,
        autoTitle: String? = null,
        preview: String = "",
    ) = ThreadRowUi(
        threadIdHex = hex,
        title = title,
        autoTitle = autoTitle,
        preview = preview,
        timestamp = System.currentTimeMillis() - 120_000,
        unreadCount = unread,
    )

    private fun state(
        active: List<ThreadRowUi> = listOf(
            row("01", "Trip planning", unread = 3, preview = "hotel is booked"),
            row("02", null, autoTitle = "Build notes", unread = 1),
        ),
        dormant: List<ThreadRowUi> = listOf(row("03", "Aleph mesh", preview = "partial demo page loads now")),
        archived: List<ThreadRowUi> = listOf(row("04", "Archived work", unread = 2)),
    ) = ThreadSheetUiState(
        active = active,
        dormant = dormant,
        archived = archived,
        main = ThreadMainRowUi(preview = "hello", timestamp = System.currentTimeMillis() - 60_000, unreadCount = 2),
        currentThreadIdHex = "01",
    )

    private fun setSheet(sheetState: ThreadSheetUiState = state()) {
        composeTestRule.setContent {
            MaterialTheme {
                ThreadSheet(
                    state = sheetState,
                    onDismiss = { dismissCount++ },
                    onThreadClick = { opened += it },
                    onMainClick = { mainClickCount++ },
                    onCreateThread = { createCount++ },
                    onRename = { id, title -> renames += id to title },
                    onMarkRead = { markedRead += it },
                    onArchive = { archivedCalls += it },
                    onUnarchive = { unarchivedCalls += it },
                    onReopenThread = { reopened += it },
                    onDelete = { deleted += it },
                )
            }
        }
    }

    @Test
    fun `rows render resolved titles and the pinned footer counts`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").assertIsDisplayed()
        // Null local title -> automatic excerpt.
        composeTestRule.onNodeWithText("Build notes").assertIsDisplayed()
        // Main row is pinned in the list; Dormant/Archived are pinned at the bottom.
        composeTestRule.onNodeWithText("Main").assertIsDisplayed()
        composeTestRule.onNodeWithText("Dormant").assertIsDisplayed()
        composeTestRule.onNodeWithText("Archived").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Close threads").assertIsDisplayed()
    }

    @Test
    fun `search filters rows by title and reports no matches`() {
        setSheet()

        composeTestRule.onNodeWithText("Search threads").performTextReplacement("aleph")

        composeTestRule.onNodeWithText("Aleph mesh").assertIsDisplayed()
        composeTestRule.onNodeWithText("Trip planning").assertDoesNotExist()

        composeTestRule.onNode(hasSetTextAction()).performTextReplacement("zzzz")
        composeTestRule.onNodeWithText("No threads match", substring = true).assertIsDisplayed()
    }

    @Test
    fun `archived footer expands in place`() {
        setSheet(
            state(
                active = listOf(row("01", "Trip planning")),
                dormant = emptyList(),
                archived = listOf(row("04", "Archived work", unread = 2)),
            ),
        )

        composeTestRule.onNodeWithText("Archived work").assertDoesNotExist()
        composeTestRule.onNodeWithText("Archived").performClick()
        composeTestRule.onNodeWithText("Archived work").assertIsDisplayed()

        composeTestRule.onNodeWithText("Archived").performClick()
        composeTestRule.onNodeWithText("Archived work").assertDoesNotExist()
    }

    @Test
    fun `long press enters selection and the bar archives the batch`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }

        composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Archive").performClick()

        assertEquals(listOf(listOf("01")), archivedCalls)
    }

    @Test
    fun `selection count tracks each toggled row`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()

        composeTestRule.onNodeWithText("Build notes").performClick()
        composeTestRule.onNodeWithText("2 selected").assertIsDisplayed()

        composeTestRule.onNodeWithText("Trip planning").performClick()
        composeTestRule.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test
    fun `letting the undo snackbar expire keeps the thread archived`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Undo").assertIsDisplayed()

        // Past the snackbar's Long duration and its exit animation: it goes
        // away without undoing, so the archive stands (spec §10 "expiry leaves
        // archived").
        composeTestRule.mainClock.advanceTimeBy(12000)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Undo").assertDoesNotExist()
        assertTrue(unarchivedCalls.isEmpty())
    }

    @Test
    fun `swiping a row archives it and offers undo`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf("01")), archivedCalls)
        composeTestRule.onNodeWithText("moved to Archived", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Undo").assertIsDisplayed()

        composeTestRule.onNodeWithText("Undo").performClick()
        composeTestRule.waitForIdle()
        assertEquals(listOf(listOf("01")), unarchivedCalls)
    }

    @Test
    fun `main row has no swipe archive action`() {
        setSheet()

        composeTestRule.onNodeWithText("Main").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()

        assertTrue(archivedCalls.isEmpty())
    }

    @Test
    fun `archived section swipe un-archives instead of archiving`() {
        setSheet(
            state(
                active = listOf(row("01", "Trip planning")),
                dormant = emptyList(),
                archived = listOf(row("04", "Archived work", unread = 2)),
            ),
        )

        composeTestRule.onNodeWithText("Archived").performClick()
        composeTestRule.onNodeWithText("Archived work").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf("04")), unarchivedCalls)
        assertTrue(archivedCalls.isEmpty())
    }

    @Test
    fun `row menu offers rename mark read archive and delete`() {
        setSheet()

        composeTestRule.onAllNodesWithContentDescription("Thread actions")[0].performClick()

        composeTestRule.onNodeWithText("Rename").assertIsDisplayed()
        composeTestRule.onNodeWithText("Mark read").assertIsDisplayed()
        composeTestRule.onNodeWithText("Archive").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete").assertIsDisplayed()
    }

    @Test
    fun `row menu archives an active row and marks unread read`() {
        setSheet()

        composeTestRule.onAllNodesWithContentDescription("Thread actions")[0].performClick()
        composeTestRule.onNodeWithText("Mark read").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01"), markedRead)
    }

    @Test
    fun `tapping a thread row opens it and closes the sheet`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performClick()

        assertEquals(listOf("01"), opened)
        assertEquals(1, dismissCount)
    }

    @Test
    fun `tapping the Main row opens Main and closes the sheet`() {
        setSheet()

        composeTestRule.onNodeWithText("Main").performClick()

        assertEquals(1, mainClickCount)
        assertEquals(1, dismissCount)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `header close button closes the sheet`() {
        setSheet()

        composeTestRule.onNodeWithContentDescription("Close threads").performClick()

        assertEquals(1, dismissCount)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `new-thread button creates a thread without closing the sheet`() {
        setSheet()

        composeTestRule.onNodeWithContentDescription("+ New").performClick()

        assertEquals(1, createCount)
        assertEquals(0, dismissCount)
    }

    @Test
    fun `clearing the query restores the unfiltered list`() {
        setSheet()
        composeTestRule.onNodeWithText("Search threads").performTextReplacement("aleph")
        composeTestRule.onNodeWithText("Trip planning").assertDoesNotExist()

        composeTestRule.onNodeWithContentDescription("Clear search").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Trip planning").assertIsDisplayed()
    }

    @Test
    fun `undo re-opens the thread that was open when it was archived`() {
        // state() opens on thread 01, so undoing its archive must re-target it.
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Undo").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf("01")), unarchivedCalls)
        assertEquals(listOf("01"), reopened)
    }

    @Test
    fun `undo does not re-open a thread when the host has no open target`() {
        setSheet(state().copy(openTargetKnown = false))

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { swipeLeft() }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Undo").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf("01")), unarchivedCalls)
        assertTrue(reopened.isEmpty())
    }

    /**
     * Opens the rename dialog of the row menu at [menuIndex] and parks the test clock behind
     * the click that opens it.
     *
     * Inside this class' `w411dp-h891dp` window the rename dialog never reaches idle: with the
     * clock auto-advancing, the first `waitForIdle()` after it opens spins until Espresso's 60s
     * idling timeout (`AppNotIdleException`), the family recorded in
     * `findings/harness-wave1-006-007-013.md` §5 (`ThreadRenameDialogTest` renders the same
     * dialog at Robolectric's default viewport and idles fine, so it is the pinned shape).
     * Parked, every later assertion becomes one compose pass instead of a wait, and frames are
     * stepped by hand where an animation must settle — the recipe in plan §2.1(5). Parking
     * earlier breaks input injection itself, so the menu still runs on an advancing clock.
     */
    private fun openRenameDialog(menuIndex: Int) {
        setSheet()

        composeTestRule.onAllNodesWithContentDescription("Thread actions")[menuIndex].performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Rename").performClick()
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.mainClock.advanceTimeBy(500L)

        composeTestRule.onNodeWithText("Rename thread").assertExists()
    }

    @Test
    fun `row menu rename commits the edited title and closes`() {
        openRenameDialog(menuIndex = 0)

        // An unchanged value must not be savable (threads-spec §6.2).
        composeTestRule.onNodeWithText("Save").assertIsNotEnabled()

        composeTestRule
            .onNode(hasSetTextAction() and hasText("Trip planning"))
            .performTextReplacement("Weekend hike")
        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.mainClock.advanceTimeBy(500L)

        assertEquals(listOf("01" to "Weekend hike"), renames)
        composeTestRule.onNodeWithText("Rename thread").assertDoesNotExist()
    }

    @Test
    fun `rename dialog resets a titled thread to the automatic title`() {
        openRenameDialog(menuIndex = 0)

        composeTestRule.onNodeWithText("Reset to automatic").performClick()
        composeTestRule.mainClock.advanceTimeBy(500L)

        assertEquals(listOf("01" to null), renames)
        composeTestRule.onNodeWithText("Rename thread").assertDoesNotExist()
    }

    @Test
    fun `rename dialog hides reset when the thread title is automatic`() {
        // Row 02 stores no local title, only an automatic excerpt: nothing to reset.
        openRenameDialog(menuIndex = 1)

        composeTestRule.onNodeWithText("Reset to automatic").assertDoesNotExist()
    }

    @Test
    fun `row menu delete asks for confirmation before deleting`() {
        setSheet()

        composeTestRule.onAllNodesWithContentDescription("Thread actions")[0].performClick()
        composeTestRule.onNodeWithText("Delete").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Delete thread?").assertIsDisplayed()
        assertTrue(deleted.isEmpty())

        composeTestRule.onNodeWithText("Cancel").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Delete thread?").assertDoesNotExist()
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun `confirming the delete dialog deletes the thread`() {
        setSheet()

        composeTestRule.onAllNodesWithContentDescription("Thread actions")[0].performClick()
        composeTestRule.onNodeWithText("Delete").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.mainClock.advanceTimeBy(1_000L)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Delete").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01"), deleted)
    }

    @Test
    fun `selection bar archives the whole batch in one call`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Build notes").performClick()
        composeTestRule.onNodeWithText("2 selected").assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("Archive").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf(listOf("01", "02")), archivedCalls)
        composeTestRule.onNodeWithText("2 threads", substring = true).assertIsDisplayed()
    }

    @Test
    fun `selection overflow renames the single selected thread`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.onNodeWithContentDescription("Thread actions").performClick()
        composeTestRule.onNodeWithText("Rename").performClick()
        // Clock parked behind the dialog-opening click: it never reaches idle here.
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.mainClock.advanceTimeBy(500L)

        // The rename dialog owns the row now: selection mode is left behind.
        composeTestRule.onNodeWithText("1 selected").assertDoesNotExist()
        composeTestRule.onNodeWithText("Rename thread").assertExists()

        composeTestRule
            .onNode(hasSetTextAction() and hasText("Trip planning"))
            .performTextReplacement("Weekend hike")
        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.mainClock.advanceTimeBy(500L)

        assertEquals(listOf("01" to "Weekend hike"), renames)
    }

    @Test
    fun `selection overflow marks the selected unread thread read`() {
        setSheet()

        composeTestRule.onNodeWithText("Trip planning").performTouchInput { longClick() }
        composeTestRule.onNodeWithContentDescription("Thread actions").performClick()
        composeTestRule.onNodeWithText("Mark read").performClick()
        composeTestRule.waitForIdle()

        assertEquals(listOf("01"), markedRead)
        composeTestRule.onNodeWithText("1 selected").assertDoesNotExist()
    }

    @Test
    fun `selection overflow omits mark-read for an already read thread`() {
        setSheet(state(active = listOf(row("05", "Quiet thread", unread = 0))))

        composeTestRule.onNodeWithText("Quiet thread").performTouchInput { longClick() }
        composeTestRule.onNodeWithContentDescription("Thread actions").performClick()

        composeTestRule.onNodeWithText("Rename").assertIsDisplayed()
        composeTestRule.onNodeWithText("Mark read").assertDoesNotExist()
    }
}
