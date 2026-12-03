package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Layer B (interaction contract) for the row composables of `ThreadSheetRows.kt`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1, issue 098).
 *
 * `ThreadSheetTest` (issue 097) drives these rows *through the sheet*, which is where the
 * sheet's own state machine — selection counting, search, the undo snackbar, section
 * expansion — belongs. This class pins the rows' own seams instead: every callback a row owns
 * fires on its own trigger and exactly once, the guarded paths hold (selection mode disables
 * the swipe gesture and the `⋮` menu, an empty action list removes the button, a row with no
 * title falls back to the resource default, a blank preview to the timestamp, a zero Main
 * timestamp to nothing), and `relativeThreadTime`'s bucketing table is fixed.
 *
 * No mocks: the rows take callbacks, so every collaborator is a recording lambda, which is
 * what makes "fired once, with the row's own id" observable rather than assumed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class ThreadSheetRowsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val opens = mutableListOf<String>()
    private val toggles = mutableListOf<String>()
    private val swipes = mutableListOf<String>()
    private val menuFires = mutableListOf<String>()

    @Before
    fun setUp() {
        opens.clear()
        toggles.clear()
        swipes.clear()
        menuFires.clear()
    }

    @Test
    fun tapOutsideSelectionModeOpensTheThread() {
        setRow(fixtureThreadRow())

        composeRule.onNodeWithText(ROW_TITLE).performClick()

        assertEquals(listOf("01"), opens)
        assertTrue("a plain tap must not enter selection: $toggles", toggles.isEmpty())
    }

    @Test
    fun tapWhileSelectingTogglesSelectionInsteadOfOpening() {
        setRow(fixtureThreadRow(), selectionMode = true)

        composeRule.onNodeWithText(ROW_TITLE).performClick()

        assertEquals(listOf("01"), toggles)
        assertTrue("a tap in selection mode must not open the thread: $opens", opens.isEmpty())
    }

    @Test
    fun longPressTogglesSelectionWithoutOpening() {
        setRow(fixtureThreadRow())

        composeRule.onNodeWithText(ROW_TITLE).performTouchInput { longClick() }

        assertEquals(listOf("01"), toggles)
        assertTrue("a long press must not open the thread: $opens", opens.isEmpty())
    }

    @Test
    fun swipeFiresArchiveOnceAndLeavesTheRowInPlace() {
        setRow(fixtureThreadRow())

        composeRule.onNodeWithText(ROW_TITLE).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        // `confirmValueChange` is consulted for every target change of the settle animation, so
        // an unguarded row reports the same gesture several times: one gesture, one archive.
        assertEquals(listOf("01"), swipes)
        // The callback is ignored by the row itself, so the row must snap back rather than stay
        // dismissed in front of a host that has not removed it yet.
        composeRule.onNodeWithText(ROW_TITLE).assertIsDisplayed()
    }

    @Test
    fun swipeWhileSelectingNeverArchives() {
        setRow(fixtureThreadRow(), selectionMode = true)

        composeRule.onNodeWithText(ROW_TITLE).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()

        assertTrue("a swipe during selection is accidental by spec §5.3 and must not archive: $swipes", swipes.isEmpty())
    }

    @Test
    fun archiveSwipeRearmsWhenTheRowFlipsToArchived() {
        val archived = mutableStateOf(false)
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetRow(
                    row = fixtureThreadRow(),
                    isCurrent = false,
                    selectionMode = false,
                    checked = false,
                    archived = archived.value,
                    archiveLabel = rigText(R.string.thread_action_archive),
                    archiveIcon = ThreadArchiveIcon,
                    menuActions = fixtureThreadMenu { },
                    onOpen = {},
                    onToggleSelection = {},
                    onArchiveSwipe = { swipes += "01" },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ROW_TITLE).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(listOf("01"), swipes)

        // A row that survives the action (a search result, or the Archived section) must be
        // swipeable again once its archive state flips — the guard is keyed to that state.
        composeRule.runOnUiThread { archived.value = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(ROW_TITLE).performTouchInput { swipeLeft() }
        composeRule.waitForIdle()
        assertEquals(listOf("01", "01"), swipes)
    }

    @Test
    fun rowSpellsItsSwipeAsAnAccessibilityAction() {
        setRow(fixtureThreadRow())

        val actions = composeRule.runOnIdle { customActionsOfRow() }
        // The swipe label doubles as the TalkBack action, so the two affordances cannot diverge.
        assertEquals(listOf(rigText(R.string.thread_action_archive)), actions.map { it.label })

        composeRule.runOnIdle { actions.first().action.invoke() }
        assertEquals(listOf("01"), swipes)
    }

    @Test
    fun selectionModeRowPublishesNoSwipeAccessibilityAction() {
        setRow(fixtureThreadRow(), selectionMode = true)

        assertTrue(
            "a selected row must not offer the archive action at all: ${customActionsOfRow().map { it.label }}",
            customActionsOfRow().isEmpty(),
        )
    }

    @Test
    fun checkboxShowsTheCheckedStateAndTapsToggleSelection() {
        val checked = mutableStateOf(false)
        setRow(fixtureThreadRow(), selectionMode = true, checkedState = checked)

        assertEquals(ToggleableState.Off, checkboxState())
        composeRule.onNode(hasRole(Role.Checkbox)).performClick()
        assertEquals(listOf("01"), toggles)

        composeRule.runOnUiThread { checked.value = true }
        composeRule.waitForIdle()
        assertEquals(ToggleableState.On, checkboxState())
    }

    @Test
    fun emptyMenuListRemovesTheOverflowButton() {
        setRow(fixtureThreadRow(), menuActions = emptyList())

        composeRule
            .onNodeWithContentDescription(rigText(R.string.thread_more_actions))
            .assertDoesNotExist()
    }

    @Test
    fun overflowMenuItemFiresOnlyItsOwnActionAndCloses() {
        setRow(fixtureThreadRow())

        composeRule.onNodeWithContentDescription(rigText(R.string.thread_more_actions)).performClick()
        composeRule.onNodeWithText(rigText(R.string.thread_action_delete)).performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("delete"), menuFires)
        // The row owns the expansion, so choosing an item has to collapse it again.
        composeRule.onNodeWithText(rigText(R.string.thread_action_rename)).assertDoesNotExist()
    }

    @Test
    fun rowWithoutAnyTitleShowsTheDefaultThreadTitle() {
        setRow(fixtureThreadRow(title = null, autoTitle = null, preview = "first message"))

        composeRule.onNodeWithText(rigText(R.string.thread_untitled)).assertIsDisplayed()
    }

    @Test
    fun automaticTitleIsUsedWhenTheThreadHasNoLocalTitle() {
        setRow(fixtureThreadRow(title = null, autoTitle = "Build notes"))

        composeRule.onNodeWithText("Build notes").assertIsDisplayed()
        composeRule.onNodeWithText(rigText(R.string.thread_untitled)).assertDoesNotExist()
    }

    @Test
    fun unreadRowCountsUnreadAndAgesItOnTheSecondaryLine() {
        setRow(fixtureThreadRow(unreadCount = 3, preview = "hotel is booked"))

        // Unread wins over the preview: the line becomes count · time, matching the mockups.
        composeRule.onNodeWithText("3 unread · 7m").assertIsDisplayed()
        composeRule.onNodeWithText("hotel is booked").assertDoesNotExist()
    }

    @Test
    fun readRowShowsTheLastMessagePreviewOnTheSecondaryLine() {
        setRow(fixtureThreadRow(unreadCount = 0, preview = "hotel is booked"))

        composeRule.onNodeWithText("hotel is booked").assertIsDisplayed()
    }

    @Test
    fun readRowWithoutPreviewFallsBackToTheTimestamp() {
        setRow(fixtureThreadRow(unreadCount = 0, preview = ""))

        // The secondary line and the trailing timestamp now print the same bucket, so the
        // fallback is observable as a second copy rather than as an ambiguous single match.
        composeRule.onAllNodesWithText("7m").assertCountEquals(2)
    }

    @Test
    fun onlyTheCurrentRowShowsThePinIndicator() {
        val isCurrent = mutableStateOf(false)
        setRow(fixtureThreadRow(), isCurrentState = isCurrent)

        composeRule
            .onNodeWithContentDescription(rigText(R.string.thread_current_indicator))
            .assertDoesNotExist()

        composeRule.runOnUiThread { isCurrent.value = true }
        composeRule.waitForIdle()
        composeRule
            .onNodeWithContentDescription(rigText(R.string.thread_current_indicator))
            .assertIsDisplayed()
    }

    @Test
    fun tappingTheMainRowOpensMain() {
        var opensMain = 0
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetMainRow(
                    main = ThreadMainRowUi(preview = "hello from main"),
                    isCurrent = false,
                    onOpen = { opensMain++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(rigText(R.string.thread_chip_main)).performClick()

        assertEquals(1, opensMain)
    }

    @Test
    fun mainRowShowsPreviewAndTimeWhenPresent() {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetMainRow(
                    main =
                        ThreadMainRowUi(
                            preview = "hello from main",
                            timestamp = System.currentTimeMillis() - 2 * MINUTE_MILLIS,
                            unreadCount = 0,
                        ),
                    isCurrent = false,
                    onOpen = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("hello from main").assertIsDisplayed()
        composeRule.onNodeWithText("2m").assertIsDisplayed()
    }

    @Test
    fun mainRowOmitsEmptyPreviewAndZeroTimestampFromItsText() {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetMainRow(main = ThreadMainRowUi(), isCurrent = false, onOpen = {})
            }
        }
        composeRule.waitForIdle()

        // A blank preview must not render an empty line, and `relativeThreadTime(0)` is "" —
        // the row's own text list may hold nothing but the label.
        assertEquals(
            listOf(rigText(R.string.thread_chip_main)),
            composeRule.runOnIdle { mergedTextsOf(rigText(R.string.thread_chip_main)) },
        )
    }

    @Test
    fun mainRowAnnouncesItsUnreadCount() {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetMainRow(
                    main = ThreadMainRowUi(preview = "", timestamp = 0L, unreadCount = 2),
                    isCurrent = false,
                    onOpen = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Main has no secondary line to state the count, so the badge carries the announcement.
        composeRule.onNodeWithContentDescription(rigQuantity(R.plurals.thread_unread_count, 2)).assertIsDisplayed()
    }

    @Test
    fun tappingTheFooterRowFiresOnceAndShowsTheCount() {
        var clicks = 0
        val title = rigText(R.string.thread_sheet_section_dormant)
        composeRule.setContent {
            MaterialTheme {
                ThreadSectionFooterRow(title = title, count = 3, expanded = false, onClick = { clicks++ })
            }
        }
        composeRule.waitForIdle()

        assertEquals(listOf(title, "3"), composeRule.runOnIdle { mergedTextsOf(title) })

        composeRule.onNodeWithText(title).performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun unreadBadgeDigitsCapAtNinetyNinePlus() {
        val count = mutableStateOf(120)
        composeRule.setContent {
            MaterialTheme {
                UnreadBadge(count = count.value)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("99+").assertIsDisplayed()

        composeRule.runOnUiThread { count.value = 5 }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("5").assertIsDisplayed()
        composeRule.onNodeWithText("99+").assertDoesNotExist()
    }

    @Test
    fun unreadBadgeStaysSilentUnlessItIsTheOnlyCount() {
        composeRule.setContent {
            MaterialTheme {
                UnreadBadge(count = 2, announce = false)
            }
        }
        composeRule.waitForIdle()

        // A row's own secondary line already states the count; an announced badge would read it
        // twice, so the digits-only badge exposes nothing.
        composeRule.onNodeWithText("2").assertIsDisplayed()
        composeRule
            .onNodeWithContentDescription(rigQuantity(R.plurals.thread_unread_count, 2))
            .assertDoesNotExist()
    }

    @Test
    fun relativeThreadTimeBucketsAgeIntoTheCompactForm() {
        val now = System.currentTimeMillis()
        val weekday = now - 3 * DAY_MILLIS
        val dated = now - 30 * DAY_MILLIS
        val expectedWeekday = SimpleDateFormat("EEE", Locale.getDefault()).format(Date(weekday))
        val expectedDated = SimpleDateFormat("MMM dd", Locale.getDefault()).format(Date(dated))
        val weekdayAsDate = SimpleDateFormat("MMM dd", Locale.getDefault()).format(Date(weekday))

        composeRule.setContent {
            MaterialTheme {
                Column {
                    Text(relativeThreadTime(now - 30 * MINUTE_MILLIS))
                    Text(relativeThreadTime(now - 7 * MINUTE_MILLIS))
                    Text(relativeThreadTime(now - 3 * HOUR_MILLIS))
                    Text(relativeThreadTime(weekday))
                    Text(relativeThreadTime(dated))
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("now").assertIsDisplayed()
        composeRule.onNodeWithText("7m").assertIsDisplayed()
        composeRule.onNodeWithText("3h").assertIsDisplayed()
        composeRule.onNodeWithText(expectedWeekday).assertIsDisplayed()
        composeRule.onNodeWithText(expectedDated).assertIsDisplayed()
        // The buckets must not leak: nothing prints a raw day count, and the weekday case is
        // not rendered as a dated stamp.
        composeRule.onNodeWithText("3d").assertDoesNotExist()
        composeRule.onNodeWithText(weekdayAsDate).assertDoesNotExist()
    }

    private fun setRow(
        row: ThreadRowUi,
        isCurrent: Boolean = false,
        isCurrentState: MutableState<Boolean>? = null,
        selectionMode: Boolean = false,
        checked: Boolean = false,
        checkedState: MutableState<Boolean>? = null,
        archived: Boolean = false,
        archiveLabel: String = rigText(R.string.thread_action_archive),
        archiveIcon: ImageVector = ThreadArchiveIcon,
        menuActions: List<ThreadRowMenuAction> = fixtureThreadMenu { menuFires += it },
    ) {
        composeRule.setContent {
            MaterialTheme {
                ThreadSheetRow(
                    row = row,
                    isCurrent = isCurrentState?.value ?: isCurrent,
                    selectionMode = selectionMode,
                    checked = checkedState?.value ?: checked,
                    archived = archived,
                    archiveLabel = archiveLabel,
                    archiveIcon = archiveIcon,
                    menuActions = menuActions,
                    onOpen = { opens += row.threadIdHex },
                    onToggleSelection = { toggles += row.threadIdHex },
                    onArchiveSwipe = { swipes += row.threadIdHex },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The accessibility actions the row published. Compose exposes `customActions` only as a
     * write-side property of the semantics receiver, so the published list is read back out of
     * the node's own configuration — nothing else in a thread row's configuration holds
     * [CustomAccessibilityAction] values.
     */
    private fun customActionsOfRow(): List<CustomAccessibilityAction> =
        composeRule
            .onNode(hasText(ROW_TITLE))
            .fetchSemanticsNode("thread row")
            .config
            .flatMap { entry -> (entry.value as? List<*>).orEmpty().filterIsInstance<CustomAccessibilityAction>() }

    /** `hasRole` is not part of this Compose version's test matchers; the fixture idiom is a key/value matcher. */
    private fun hasRole(role: Role): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun checkboxState(): ToggleableState? {
        val config = composeRule.onNode(hasRole(Role.Checkbox)).fetchSemanticsNode("row checkbox").config
        if (!config.contains(SemanticsProperties.ToggleableState)) return null
        return config[SemanticsProperties.ToggleableState]
    }

    /** The merged text the node labelled [label] publishes, as plain strings. */
    private fun mergedTextsOf(label: String): List<String> {
        val config =
            composeRule
                .onNode(hasText(label))
                .fetchSemanticsNode("row labelled $label")
                .config
        return config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
    }

    private companion object {
        const val ROW_TITLE = "Trip planning"
    }
}
