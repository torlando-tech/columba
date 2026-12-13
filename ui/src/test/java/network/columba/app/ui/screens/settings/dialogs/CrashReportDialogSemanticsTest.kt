package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.theme.ColumbaTheme
import network.columba.app.util.CrashReport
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
import java.util.Locale
import java.util.TimeZone

/**
 * Layer A (harness plan §1) for [CrashReportDialog] (issue 135): the merged accessibility tree of the
 * post-crash report prompt, recorded as text so the extraction of the settings dialogs into `:ui` can be
 * shown to expose the same nodes — the title, the apology line, the exception row (class name with the
 * package stripped, `CrashReportDialog.kt:47`), the crash message row, the crash-time row, the redaction
 * notice, and the two decisions (`Report Bug` / `Dismiss`). The two icons are `contentDescription = null`
 * on purpose (`:54`, `:115`), so they contribute no node and belong to no golden.
 *
 * Plan §8 triage first: the dialog body reads no `hiltViewModel()`, no `LocalCapabilities` and no navigation
 * host — its whole seam is the [CrashReport] parameter plus the two callbacks (`CrashReportDialog.kt:38-42`),
 * with `SettingsScreen` holding the state (`SettingsScreen.kt:778-782`) — so every golden is produced by
 * pinning parameters alone.
 *
 * Recorded states, chosen because each one selects *content* rather than decoration:
 * `message` decides whether the message row is composed at all (`:85`) and, once composed, whether it is
 * whole or cut at the 100-character limit (`:88-89`) — hence one state each for null, for exactly the limit
 * and for one character past it. `exceptionClass` decides the exception row's text; it varies in layer B
 * instead of here, because a state that only differs inside one row would produce four near-identical
 * goldens.
 *
 * The crash-time row is rendered through `SimpleDateFormat` against the JVM's default zone (`:43-44`), so
 * the zone and locale are pinned here (plan §2.1's determinism requirement): without it the same unmodified
 * dialog would record one golden in the local runner and another in a UTC CI container.
 *
 * `AlertDialog` hosts its content in a window of its own, so `onRoot()` cannot resolve the dialog; the
 * goldens go through the shared [snapshotAllWindows], which dumps every window in a stable order.
 * [assertSnapshotHasContent] still fails loudly if a captured tree has lost the dialog's strings, and the
 * per-state structural guards below keep a golden that has silently lost an entire row from passing as a
 * diff nobody reads.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/` instead of asserting; compare runs must omit the flag
 * entirely (plan §7.0, vacuous-compare hazard).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportDialogSemanticsTest {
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
    fun crashReportWithMessage_matchesSemanticsSnapshot() {
        render(TEST_CRASH_REPORT)

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "CrashReportDialog-withMessage",
            state = "Post-crash prompt over the reference report: title 'App Crashed', apology line, " +
                "'Exception: NullPointerException' (package stripped), the crash message verbatim, " +
                "'Time: 2024-01-18 15:32:15' (zone pinned to UTC), the redaction notice, and the " +
                "Report Bug / Dismiss actions",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            EXCEPTION_LINE,
            TIME_LINE,
            REDACTION_NOTE,
            REPORT_LABEL,
            DISMISS_LABEL,
        )
        assertDialogShape(REFERENCE_MESSAGE, 1)
    }

    @Test
    fun crashReportWithoutMessage_matchesSemanticsSnapshot() {
        render(TEST_CRASH_REPORT.copy(message = null))

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "CrashReportDialog-nullMessage",
            state = "Same prompt for a crash with no message: the guarded message row " +
                "(CrashReportDialog.kt:85) is absent, so the body runs apology -> exception -> time -> " +
                "redaction notice",
            tree = tree,
        )
        assertSnapshotHasContent(tree, TITLE, APOLOGY, "Exception: NullPointerException", REPORT_LABEL, DISMISS_LABEL)
        assertDialogShape(REFERENCE_MESSAGE, 0)
    }

    @Test
    fun crashReportAtTheTruncationLimit_matchesSemanticsSnapshot() {
        val atLimit = "A".repeat(TRUNCATION_LIMIT)
        render(TEST_CRASH_REPORT.copy(message = atLimit))

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "CrashReportDialog-atTruncationLimit",
            state = "A crash message exactly ${TRUNCATION_LIMIT} characters long: rendered whole, with no " +
                "ellipsis, because the cut at CrashReportDialog.kt:89 triggers above the limit",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Exception: NullPointerException", atLimit)
        assertTrue(
            "the golden must not carry an ellipsis for a message exactly at the limit; the recorded tree " +
                "was:\n$tree",
            !tree.contains("A".repeat(TRUNCATION_LIMIT) + "..."),
        )
        assertDialogShape(atLimit, 1)
    }

    @Test
    fun crashReportBeyondTheTruncationLimit_matchesSemanticsSnapshot() {
        val pastLimit = "B".repeat(TRUNCATION_LIMIT + 1)
        render(TEST_CRASH_REPORT.copy(message = pastLimit))

        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "CrashReportDialog-beyondTruncationLimit",
            state = "A crash message ${TRUNCATION_LIMIT + 1} characters long: the dialog renders the first " +
                "${TRUNCATION_LIMIT} characters plus '…' (three ASCII dots), which is the whole contract of " +
                "CrashReportDialog.kt:88-89",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "B".repeat(TRUNCATION_LIMIT) + "...")
        assertTrue(
            "the dialog must not render the untruncated message; the recorded tree was:\n$tree",
            !tree.contains(pastLimit),
        )
        assertDialogShape("B".repeat(TRUNCATION_LIMIT) + "...", 1)
    }

    private fun render(crashReport: CrashReport) {
        composeRule.setContent {
            ColumbaTheme {
                CrashReportDialog(
                    crashReport = crashReport,
                    onDismiss = {},
                    onReportBug = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the [expected]
     * strings the dialog is supposed to expose.
     */
    private fun assertSnapshotHasContent(
        tree: String,
        vararg expected: String,
    ) {
        val missing = expected.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics snapshot is missing $missing; the captured tree was:\n$tree",
            missing.isEmpty(),
        )
    }

    /**
     * The dialog's skeleton, counted rather than read off the golden: exactly one exception row and one
     * crash-time row, exactly one pressable per decision, and [messageRowsRendered] row(s) carrying
     * [messageText]. A body that had dropped a row would still satisfy every `contains` above only because
     * this file names the row it kept, and a dialog that composed the message row twice (or after the guard
     * that is supposed to skip it) would otherwise pass as "the message is there".
     */
    private fun assertDialogShape(
        messageText: String,
        messageRowsRendered: Int,
    ) {
        assertExactlyOne(hasText(EXCEPTION_LINE, substring = false), "exception row")
        assertExactlyOne(hasText(TIME_LINE, substring = false), "crash-time row")
        assertEquals(
            "the dialog must offer exactly one pressable 'Report Bug' action",
            1,
            composeRule
                .onAllNodes(hasClickAction() and hasText(REPORT_LABEL, substring = false))
                .fetchSemanticsNodes()
                .size,
        )
        assertEquals(
            "the dialog must offer exactly one pressable 'Dismiss' action",
            1,
            composeRule
                .onAllNodes(hasClickAction() and hasText(DISMISS_LABEL, substring = false))
                .fetchSemanticsNodes()
                .size,
        )
        assertEquals(
            "the dialog must carry $messageText in exactly $messageRowsRendered row(s)",
            messageRowsRendered,
            composeRule.onAllNodes(hasText(messageText, substring = false)).fetchSemanticsNodes().size,
        )
    }

    private fun assertExactlyOne(
        matcher: SemanticsMatcher,
        what: String,
    ) = assertEquals("the dialog must show exactly one $what", 1, composeRule.onAllNodes(matcher).fetchSemanticsNodes().size)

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
            "Semantics snapshot '${file.path}' must start with the '# <state>' header line that says " +
                "what state it characterizes; it starts with: ${recorded.lineSequence().firstOrNull()}",
            recorded.startsWith("# $state\n"),
        )
        assertEquals(
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional)",
            recorded.trim(),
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        val TEST_CRASH_REPORT =
            CrashReport(
                timestamp = 1705591935000L,
                exceptionClass = "java.lang.NullPointerException",
                message = REFERENCE_MESSAGE,
                stackTrace = "java.lang.NullPointerException\n\tat Test.method(Test.kt:42)",
                logsAtCrash = null,
            )

        const val TITLE = "App Crashed"

        const val APOLOGY = "The app crashed unexpectedly. Would you like to report this issue?"

        const val REPORT_LABEL = "Report Bug"

        const val DISMISS_LABEL = "Dismiss"

        const val TRUNCATION_LIMIT = 100

        const val REFERENCE_MESSAGE = "Attempt to invoke method on null object"

        const val REDACTION_NOTE =
            "Your bug report will include system info and recent logs. Sensitive data like identity " +
                "hashes and IP addresses are automatically redacted."

        /** The exception row of the reference report: package stripped at `CrashReportDialog.kt:47`. */
        const val EXCEPTION_LINE = "Exception: NullPointerException"

        /** The crash-time row of the reference timestamp, with the zone pinned to UTC above. */
        const val TIME_LINE = "Time: 2024-01-18 15:32:15"
    }
}
