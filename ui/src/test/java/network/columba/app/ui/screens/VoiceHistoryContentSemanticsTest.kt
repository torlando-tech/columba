package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.ChatsSegment
import network.columba.app.viewmodel.VoiceHistoryState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.TimeZone

/**
 * Layer A of the UI extraction harness for [VoiceHistoryContent] and its sibling
 * [ChatsSegmentSelector] (`.scratch/ui-extraction-harness/plan-harness.md` §1): the
 * accessibility tree of the real composables as committed text.
 *
 * Layer B ([VoiceHistoryContentTest]) proves taps reach the right callbacks, and layer C
 * proves reachability under font scale and a short window. Neither sees a semantics
 * regression: a card that keeps firing `onRecordClick` while its `contentDescription`
 * drops the call outcome, a day group that stops naming itself, or an error banner that
 * loses its Retry label all stay green there. The snapshots below pin what a screen reader
 * hears in every state [VoiceHistoryContent] can render - loading, empty, error (with and
 * without retained records), no-search-results, populated - plus the two-segment selector.
 *
 * Every golden is rendered inside [withWindowHeightDp] at a tall frame so the `LazyColumn`
 * composes its whole body rather than a viewport prefix (plan §2.1 note 4): a captured tree
 * that silently omitted the lower rows would characterize the wrong thing. The graphics mode
 * is left at Robolectric's legacy default on purpose - real glyph measurement belongs to layer
 * C; here it would make the `ScrollAxisRange` pixel values depend on host fonts.
 *
 * Locale and default time zone are pinned for the duration of the test so the day label and
 * the per-card timestamp render the same on the recording machine and on CI; every record is
 * stamped on a fixed past day, so the group never resolves to "Today"/"Yesterday".
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `ui/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceHistoryContentSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private lateinit var savedLocale: Locale
    private lateinit var savedTimeZone: TimeZone

    @Before
    fun pinLocaleAndZone() {
        savedLocale = Locale.getDefault()
        savedTimeZone = TimeZone.getDefault()
        Locale.setDefault(Locale.US)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreLocaleAndZone() {
        Locale.setDefault(savedLocale)
        TimeZone.setDefault(savedTimeZone)
    }

    @Test
    fun loading_rendersProgressTitleWithoutCards() {
        renderContent(VoiceHistoryState(isLoading = true))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, resText(R.string.call_history_loading))
        assertTreeLacksContent(tree, resText(R.string.call_history_empty_title))
        assertSnapshot(
            "VoiceHistoryContent-loading",
            "isLoading with no records: the centered loading title, no history rows",
            tree,
        )
    }

    @Test
    fun empty_rendersTitleAndExplanation() {
        renderContent(VoiceHistoryState(records = emptyList(), isLoading = false))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_history_empty_title),
            resText(R.string.call_history_empty_body),
        )
        assertSnapshot(
            "VoiceHistoryContent-empty",
            "no records, no search: the 'no calls yet' empty state title and body",
            tree,
        )
    }

    @Test
    fun errorNoRecords_rendersTitleBodyAndRetry() {
        renderContent(VoiceHistoryState(records = emptyList(), isLoading = false, hasError = true))

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_history_error_title),
            resText(R.string.call_history_error_body),
            resText(R.string.call_history_retry),
        )
        assertSnapshot(
            "VoiceHistoryContent-errorNoRecords",
            "error with no records: full-screen error message plus the retry button",
            tree,
        )
    }

    @Test
    fun searchNoResults_quotesQueryAndOffersClear() {
        renderContent(
            VoiceHistoryState(records = emptyList(), isLoading = false),
            searchQuery = QUERY,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.search_no_results_title_calls, QUERY),
            resText(R.string.search_no_results_hint),
            resText(R.string.search_no_results_clear),
        )
        assertSnapshot(
            "VoiceHistoryContent-searchNoResults",
            "records filtered to nothing by a query: quoted title, hint and clear-search action",
            tree,
        )
    }

    @Test
    fun populated_groupsByDayAndNamesEveryCard() {
        renderContent(
            VoiceHistoryState(
                records =
                    listOf(
                        historyRecord(1, "Alice"),
                        historyRecord(2, "Bob"),
                        historyRecord(3, "Zoe"),
                    ),
                isLoading = false,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            DAY_LABEL,
            "Alice",
            "Bob",
            "Zoe",
            resText(R.string.call_outcome_connected_ended),
            "duration",
        )
        // The cards are one merged announcement each; their inner peer/time text must not
        // leak a second copy of the peer name into the accessibility tree.
        assertEquals(
            "each card is one merged announcement, so the peer name appears once per card:\n$tree",
            1,
            occurrences(tree, "Alice"),
        )
        assertSnapshot(
            "VoiceHistoryContent-populated",
            "three CONNECTED_ENDED records on one day: day label then one merged card each",
            tree,
        )
    }

    @Test
    fun errorWithRecords_prependsRetryBannerToTheList() {
        renderContent(
            VoiceHistoryState(
                records = listOf(historyRecord(1, "Alice"), historyRecord(2, "Zoe")),
                isLoading = false,
                hasError = true,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.call_history_error_body),
            resText(R.string.call_history_retry),
            "Alice",
            "Zoe",
        )
        // A background refresh failure must not be announced with the full-screen error:
        // the records are still shown, only a banner is added on top.
        assertTreeLacksContent(tree, resText(R.string.call_history_error_title))
        assertSnapshot(
            "VoiceHistoryContent-errorWithRecords",
            "refresh failed but records retained: inline retry banner above the day-grouped cards",
            tree,
        )
    }

    @Test
    fun chatsSegmentSelector_showsBothSegmentsWithExclusiveSelection() {
        composeRule.setContent {
            MaterialTheme {
                ChatsSegmentSelector(selected = ChatsSegment.TEXT, onSelected = {})
            }
        }
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.chats_segment_text),
            resText(R.string.chats_segment_voice),
        )
        // Exactly one segment lit: the row is single-choice, and the selected state is what a
        // screen reader uses to say which tab you are on.
        assertEquals(
            "exactly one segment is selected:\n$tree",
            1,
            occurrences(tree, SELECTED_TRUE),
        )
        assertEquals(
            "the unselected segment is exposed as not selected:\n$tree",
            1,
            occurrences(tree, SELECTED_FALSE),
        )
        assertSnapshot(
            "VoiceHistoryContent-chatsSegmentSelector",
            "chats segment selector with TEXT selected and VOICE unselected",
            tree,
        )
    }

    private fun renderContent(
        state: VoiceHistoryState,
        searchQuery: String = "",
    ) {
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    VoiceHistoryContent(
                        state = state,
                        onRecordClick = {},
                        onRetry = {},
                        searchQuery = searchQuery,
                        onClearSearch = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun historyRecord(
        index: Int,
        name: String,
    ): CallHistoryRecord {
        val started = DAY_START + index * 60_000L
        return CallHistoryRecord(
            callAttemptId = "golden-attempt-$index",
            localIdentityHash = "local",
            remoteIdentityHash = "remoteidentity$index",
            direction = if (index % 2 == 0) "INCOMING" else "OUTGOING",
            peerDisplayNameSnapshot = null,
            codecProfileCode = 2,
            attemptedAt = started,
            ringingAt = null,
            connectedAt = started,
            endedAt = started + 65_000L,
            outcome = "CONNECTED_ENDED",
            inferredEnding = false,
            failureReason = null,
            displayName = name,
            currentDestinationHash = null,
        )
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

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
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            file.readText(Charsets.UTF_8).trim(),
            contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private fun occurrences(
        haystack: String,
        needle: String,
    ): Int {
        var count = 0
        var index = haystack.indexOf(needle)
        while (index >= 0) {
            count++
            index = haystack.indexOf(needle, index + needle.length)
        }
        return count
    }

    private companion object {
        /** A device-query string no other text on the screen contains. */
        const val QUERY = "qqzz"

        /** Tall enough that the whole list composes, so the golden is not a viewport prefix. */
        const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        /** A fixed past day, so the group never renders as "Today"/"Yesterday". */
        val DAY_START: Long = Instant.parse("2026-01-02T12:30:00Z").toEpochMilli()

        /** How a fixed past day renders under the pinned en-US/UTC configuration. */
        const val DAY_LABEL = "Jan 2, 2026"

        const val SELECTED_TRUE = "Selected = 'true'"

        const val SELECTED_FALSE = "Selected = 'false'"
    }
}
