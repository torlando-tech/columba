package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.CallViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [VoiceCallScreenBinding] (`.scratch/ui-extraction-harness/plan-harness.md`
 * §1): the merged accessibility tree of the binding — which is [VoiceCallScreen] fed
 * from a mocked [CallViewModel] seam — pinned to the active full-duplex state.
 *
 * The view model is a strict mock with an explicit answer for every flow the binding
 * collects (see [VoiceCallScreenBindingTest] for the interaction layer over the same
 * seam).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallScreenBindingSemanticsTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun activeFullDuplex_matchesSemanticsSnapshot() {
        val viewModel = mockk<CallViewModel>().apply {
            every { callState } returns MutableStateFlow(CallState.Active(DESTINATION_HASH))
            every { isMuted } returns MutableStateFlow(false)
            every { audioRoutes } returns MutableStateFlow(emptyList())
            every { isPttActive } returns MutableStateFlow(false)
            every { callDuration } returns MutableStateFlow(0L)
            every { peerName } returns MutableStateFlow(PEER_NAME)
            every { activeProfileCode } returns MutableStateFlow(null)
            every { callMode } returns MutableStateFlow("FDX")
            every { formatDuration(any()) } returns "0:00"
        }

        composeRule.setContent {
            VoiceCallScreenBinding(
                destinationHash = DESTINATION_HASH,
                onEndCall = {},
                viewModel = viewModel,
            )
        }
        composeRule.waitForIdle()

        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertSnapshot(
            name = "VoiceCallScreenBinding-activeFullDuplex",
            state =
                "active full-duplex call: peer name '$PEER_NAME', unmuted, no audio " +
                    "routes, call duration 0:00",
            tree = tree,
        )
        assertTreeHasContent(tree, PEER_NAME, resText(R.string.call_end_call_content_description))
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the [expected] strings the state is supposed to expose, not just an
     * empty scaffold.
     */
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
            "Semantics tree differs from snapshot '$name' " +
                "(re-record with -PrecordTexts if the change is intentional):\n" +
                differenceReport(recorded, contents),
            recorded.trim() == contents.trim(),
        )
    }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** First differing line pair, so a drift failure points at the node that moved. */
    private fun differenceReport(
        recorded: String,
        actual: String,
    ): String {
        val recordedLines = recorded.trim().lines()
        val actualLines = actual.trim().lines()
        val index =
            (0 until maxOf(recordedLines.size, actualLines.size))
                .firstOrNull { i -> recordedLines.getOrNull(i) != actualLines.getOrNull(i) }
                ?: return "<files equal after trim>"
        return "first difference at line ${index + 1}:\n" +
            "  recorded: ${recordedLines.getOrNull(index) ?: "<eof>"}\n" +
            "  actual:   ${actualLines.getOrNull(index) ?: "<eof>"}"
    }

    /** Resolves the snapshot dir from the repo root, whatever the test task's working dir is. */
    private fun snapshotFile(name: String): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    private companion object {
        const val DESTINATION_HASH = "ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12ab12"
        const val PEER_NAME = "Test Peer"
    }
}
