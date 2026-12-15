package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.CallDetailsState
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
 * Layer A of the UI extraction harness for [CallDetailsContent] (`.scratch/ui-extraction-harness/plan-harness.md`
 * §1): the accessibility tree of the content's branch switch, one golden per branch — record,
 * loading, error, missing record.
 *
 * `CallDetailsContentTest` asserts individual nodes ("Call again is disabled", "View peer
 * details is absent"), never the tree those assertions sit in. The confirmations the screen
 * hosts over this content — delete, block, unblock — and the top bar's actions are pinned by
 * [CallDetailsScreenSemanticsTest]. A refactor that collapses the loading branch into the
 * not-found branch, or drops the back action from the bar, leaves every existing assertion green
 * — which is what this file exists to catch.
 *
 * The record rows below the header belong to `CallDetailsRecord` (issue 071); they appear in
 * these trees as the content's body, but the assertions here are on the content's own
 * responsibility: which branch rendered.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsContentSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var defaultTimeZone: TimeZone? = null
    private var defaultLocale: Locale? = null

    /**
     * The detail rows format fixed epoch values with the default locale and time zone, so the
     * goldens would otherwise record different text per machine. Both are pinned here and put
     * back afterwards, because this JVM is shared with the rest of the module's tests.
     */
    @Before
    fun pinFormattingEnvironment() {
        defaultTimeZone = TimeZone.getDefault()
        defaultLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun restoreFormattingEnvironment() {
        defaultTimeZone?.let(TimeZone::setDefault)
        defaultLocale?.let(Locale::setDefault)
    }

    @Test
    fun callDetailsContent_finishedAttempt_recordsTreeWithBothBarActions() {
        renderContent(CallDetailsTestFixtures.state())

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsContent-record",
            state = "finished connected attempt, unblocked, identity matched, callable",
            tree = tree,
        )
        assertTrue("the screen title must stay spoken:\n$tree", tree.contains("Call details"))
        assertTrue(
            "back is the only way out of this screen, so it must be a named action:\n$tree",
            tree.contains("Navigate up"),
        )
        assertTrue(
            "a finished attempt offers deletion from the bar:\n$tree",
            tree.contains("Delete call record"),
        )
    }

    @Test
    fun callDetailsContent_loading_recordsTreeWithoutActions() {
        renderContent(CallDetailsTestFixtures.state(record = null, isLoading = true))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsContent-loading",
            state = "record still loading, nothing resolved yet",
            tree = tree,
        )
        assertTrue("the loading branch must say so:\n$tree", tree.contains("Loading call history"))
        assertTrue("no call action may exist while loading:\n$tree", !tree.contains("Call again"))
    }

    @Test
    fun callDetailsContent_error_recordsErrorTree() {
        renderContent(CallDetailsTestFixtures.state(hasError = true))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsContent-error",
            state = "projection failed for a record that is still held",
            tree = tree,
        )
        assertTrue("the failure must be stated:\n$tree", tree.contains("Couldn’t load call details"))
        assertTrue("a failed projection must not keep stale actions:\n$tree", !tree.contains("Call again"))
    }

    @Test
    fun callDetailsContent_missingRecord_recordsNotFoundTree() {
        renderContent(CallDetailsTestFixtures.state(record = null))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsContent-notFound",
            state = "lookup resolved with no record",
            tree = tree,
        )
        assertTrue("a missing record must be stated:\n$tree", tree.contains("Call record not found"))
    }

    private fun renderContent(state: CallDetailsState) {
        composeRule.setContent {
            CallDetailsContent(
                state = state,
                onBack = {},
                onCallAgain = { _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
            )
        }
        composeRule.waitForIdle()
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }
}
