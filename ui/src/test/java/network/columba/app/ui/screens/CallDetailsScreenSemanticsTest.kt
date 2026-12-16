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
 * Layer A of the UI extraction harness for [CallDetailsScreen] (`.scratch/ui-extraction-harness/plan-harness.md`
 * §1): the accessibility trees of the three confirmations the screen hosts over
 * [CallDetailsContent] in windows of their own — delete, block, unblock, the last two differing
 * by one guarded row.
 *
 * `CallDetailsContentTest` asserts individual nodes, never the tree those assertions sit in,
 * and `CallDetailsContentSemanticsTest` pins the content's branch switch. What the screen
 * contributes to a non-visual user beyond that is the dialogs: a refactor that renders the
 * blackhole choice in the unblock dialog, or drops the destructive choice's label from the
 * delete dialog, leaves every other assertion green.
 *
 * The record rows below the header belong to `CallDetailsRecord` (issue 071); they appear in
 * these trees as the screen's content, but the assertions here are on the dialogs only.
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
