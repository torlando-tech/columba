package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import network.columba.app.test.CallDetailsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.ui.model.CodecProfile
import network.columba.app.viewmodel.BlockLookupState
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
 * Layer A of the UI extraction harness for [CallDetailsScreen] / [CallDetailsContent]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of a single
 * call attempt's detail screen, one golden per branch of the screen plus the confirmations it
 * hosts in windows of their own.
 *
 * `CallDetailsScreenTest` asserts individual nodes ("Call again is disabled", "View peer
 * details is absent"), never the tree those assertions sit in, and it never renders the
 * screen's own dialogs at all. What this screen contributes to a non-visual user comes from
 * four places: the `CallDetailsContent` branch switch (loading / error / missing record /
 * record), the top bar — whose only two actions are back and a **conditionally offered**
 * delete — and the three confirmations in `CallDetailsScreen` (delete, block, unblock), the
 * last two differing by one guarded row. A refactor that drops the delete action from the bar,
 * renders the blackhole choice in the unblock dialog, or collapses the loading branch into the
 * not-found branch leaves every existing assertion green.
 *
 * The record rows below the header belong to `CallDetailsRecord` (issue 071); they appear in
 * these trees as the screen's content, but the assertions here are on the screen's own
 * responsibilities: which branch rendered, and which actions the bar and the dialogs offer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallDetailsScreenSemanticsTest {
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
    fun callDetailsScreen_finishedAttempt_recordsTreeWithBothBarActions() {
        renderContent(CallDetailsTestFixtures.state())

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-record",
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
            tree.contains(DELETE_ACTION),
        )
    }

    @Test
    fun callDetailsScreen_loading_recordsTreeWithoutActions() {
        renderContent(CallDetailsTestFixtures.state(record = null, isLoading = true))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-loading",
            state = "record still loading, nothing resolved yet",
            tree = tree,
        )
        assertTrue("the loading branch must say so:\n$tree", tree.contains("Loading call history"))
        assertTrue("no call action may exist while loading:\n$tree", !tree.contains("Call again"))
    }

    @Test
    fun callDetailsScreen_error_recordsErrorTree() {
        renderContent(CallDetailsTestFixtures.state(hasError = true))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-error",
            state = "projection failed for a record that is still held",
            tree = tree,
        )
        assertTrue("the failure must be stated:\n$tree", tree.contains("Couldn’t load call details"))
        assertTrue("a failed projection must not keep stale actions:\n$tree", !tree.contains("Call again"))
    }

    @Test
    fun callDetailsScreen_missingRecord_recordsNotFoundTree() {
        renderContent(CallDetailsTestFixtures.state(record = null))

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-notFound",
            state = "lookup resolved with no record",
            tree = tree,
        )
        assertTrue("a missing record must be stated:\n$tree", tree.contains("Call record not found"))
    }

    @Test
    fun callDetailsScreen_deleteConfirmation_recordsDialogOverScreen() {
        renderScreen(CallDetailsTestFixtures.state())
        composeRule.onNodeWithContentDescription(DELETE_ACTION).performClick()

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-deleteDialog",
            state = "delete confirmation for a finished attempt with a named peer",
            tree = tree,
        )
        assertTrue("the dialog must name the peer it deletes:\n$tree", tree.contains("Alice"))
        assertTrue("the destructive choice must be labelled:\n$tree", tree.contains("Delete"))
        assertTrue("and so must the way out:\n$tree", tree.contains("Cancel"))
    }

    @Test
    fun callDetailsScreen_blockConfirmation_recordsDialogWithBlackholeChoice() {
        renderScreen(CallDetailsTestFixtures.state())
        scrollToAction(BLOCK_ACTION)
        composeRule.onNodeWithText(BLOCK_ACTION).performClick()

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-blockDialog",
            state = "block confirmation for an unblocked identity — carries the blackhole choice",
            tree = tree,
        )
        assertTrue("the dialog must name the peer it blocks:\n$tree", tree.contains("Alice"))
        assertTrue(
            "blocking can also blackhole the identity, and that choice is spoken:\n$tree",
            tree.contains("Also blackhole this identity"),
        )
    }

    @Test
    fun callDetailsScreen_unblockConfirmation_recordsDialogWithoutBlackholeChoice() {
        renderScreen(
            CallDetailsTestFixtures.state(
                blockState = BlockLookupState.BLOCKED,
                canStartCall = false,
            ),
        )
        scrollToAction(UNBLOCK_ACTION)
        composeRule.onNodeWithText(UNBLOCK_ACTION).performClick()

        val tree = composeRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "CallDetailsScreen-unblockDialog",
            state = "unblock confirmation for a blocked identity — the guarded shape",
            tree = tree,
        )
        assertTrue("the dialog must be an unblock, not a block:\n$tree", tree.contains("Unblock this identity?"))
        assertTrue(
            "blackholing is a blocking-only choice; the unblock dialog must not offer it:\n$tree",
            !tree.contains("Also blackhole this identity"),
        )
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

    private fun renderScreen(state: CallDetailsState) {
        composeRule.setContent {
            CallDetailsScreen(
                state = state,
                callAgainFailureName = null,
                onBack = {},
                onCallAgain = { _, _, _ -> },
                onViewPeer = {},
                onToggleBlocked = {},
                onDelete = {},
                onConsumeCallAgainFailure = {},
                onResolveCurrentPeerDestination = {},
                onGetRecommendedCodecProfile = { CodecProfile.DEFAULT },
            )
        }
        composeRule.waitForIdle()
    }

    private fun scrollToAction(label: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(label))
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

    private companion object {
        const val DELETE_ACTION = "Delete call record"
        const val BLOCK_ACTION = "Block peer"
        const val UNBLOCK_ACTION = "Unblock peer"
    }
}
