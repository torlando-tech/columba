package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.ui.model.ThreadRowUi

// Shared fixtures for the `ThreadSheetRows.kt` harness (issue 098): the row projection the
// sheet hands a row, the trailing-menu action list `ThreadSheetRowItem` builds, and the
// resource strings both are fed. Test-only — nothing here may be referenced from
// `app/src/main`.
//
// The file deliberately does not end in `Test.kt`: CI shard membership is derived from
// filenames (plan §0.11), so a rig with that suffix would be picked up as a test class.

/** One minute of epoch time, for fixtures that age a row or a message. */
const val MINUTE_MILLIS: Long = 60_000L

/** One hour of epoch time. */
const val HOUR_MILLIS: Long = 60 * MINUTE_MILLIS

/** One day of epoch time. */
const val DAY_MILLIS: Long = 24 * HOUR_MILLIS

/** One week of epoch time — the boundary past which `relativeThreadTime` prints a date. */
const val WEEK_MILLIS: Long = 7 * DAY_MILLIS

/** Resolves a string exactly as the sheet's `stringResource(...)` call would. */
internal fun rigText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

/** Resolves the plural form the row's `pluralStringResource(...)` call would pick. */
internal fun rigQuantity(
    id: Int,
    count: Int,
): String =
    ApplicationProvider
        .getApplicationContext<Application>()
        .resources
        .getQuantityString(id, count, count)

/**
 * One thread row, aged [ageMillis] from now, in the shape the sheet's active list renders.
 *
 * The timestamp is derived at call time because `relativeThreadTime` reads
 * `System.currentTimeMillis()`: a fixed epoch would age out of its bucket and make the
 * goldens drift.
 */
internal fun fixtureThreadRow(
    threadIdHex: String = "01",
    title: String? = "Trip planning",
    autoTitle: String? = null,
    preview: String = "hotel is booked",
    ageMillis: Long = 7 * MINUTE_MILLIS,
    unreadCount: Int = 0,
): ThreadRowUi =
    ThreadRowUi(
        threadIdHex = threadIdHex,
        title = title,
        autoTitle = autoTitle,
        preview = preview,
        timestamp = System.currentTimeMillis() - ageMillis,
        unreadCount = unreadCount,
    )

/**
 * The four-action menu of an unarchived row, with every action recording which one fired
 * into [fire] (the sheet builds this list at `ThreadSheet.kt:468-480`).
 */
internal fun fixtureThreadMenu(fire: (String) -> Unit): List<ThreadRowMenuAction> =
    listOf(
        ThreadRowMenuAction(rigText(R.string.thread_action_rename), ThreadRenameIcon) { fire("rename") },
        ThreadRowMenuAction(rigText(R.string.thread_action_mark_read), ThreadMarkReadIcon) { fire("markRead") },
        ThreadRowMenuAction(rigText(R.string.thread_action_archive), ThreadArchiveIcon) { fire("archive") },
        ThreadRowMenuAction(
            rigText(R.string.thread_action_delete),
            ThreadDeleteIcon,
            destructive = true,
        ) { fire("delete") },
    )

/** The menu of a row rendered inside the Archived section: un-archive replaces archive. */
internal fun fixtureArchivedThreadMenu(fire: (String) -> Unit): List<ThreadRowMenuAction> =
    listOf(
        ThreadRowMenuAction(rigText(R.string.thread_action_rename), ThreadRenameIcon) { fire("rename") },
        ThreadRowMenuAction(rigText(R.string.thread_action_unarchive), ThreadUnarchiveIcon) { fire("unarchive") },
        ThreadRowMenuAction(
            rigText(R.string.thread_action_delete),
            ThreadDeleteIcon,
            destructive = true,
        ) { fire("delete") },
    )

/**
 * The `(label, icon, menu)` triple `ThreadSheetRowItem` derives from the section a row sits in
 * (`ThreadSheet.kt:482-495`): the Archived section swaps the archive label and icon for the
 * un-archive pair and replaces the menu's archive item.
 */
internal data class RowAffordances(
    val archiveLabel: String,
    val archiveIcon: ImageVector,
    val menuActions: List<ThreadRowMenuAction>,
)

/** Active-list affordances: the archive label/icon plus the four-action menu. */
internal fun activeRowAffordances(fire: (String) -> Unit = { }): RowAffordances =
    RowAffordances(
        rigText(R.string.thread_action_archive),
        ThreadArchiveIcon,
        fixtureThreadMenu(fire),
    )

/** Archived-section affordances: the un-archive label/icon plus the menu without the archive item. */
internal fun archivedRowAffordances(fire: (String) -> Unit = { }): RowAffordances =
    RowAffordances(
        rigText(R.string.thread_action_unarchive),
        ThreadUnarchiveIcon,
        fixtureArchivedThreadMenu(fire),
    )

/** The active-list affordances with no trailing `⋮`, for the row's `menuActions.isEmpty()` guard. */
internal fun menulessRowAffordances(): RowAffordances = RowAffordances(rigText(R.string.thread_action_archive), ThreadArchiveIcon, emptyList())
