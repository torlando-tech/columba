package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.model.CallState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.CallInitiationFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A for [voiceCallStatusText]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The helper owns no layout of its own — it is a `@Composable` that returns a
 * `String` — so its observable surface is the text it hands to whatever
 * `Text(...)` renders it. Each snapshot therefore renders the helper's result in
 * a plain labelled host and records the merged semantics tree: the exact
 * resolved string, ellipsis character and all, for one representative state.
 *
 * The three states are the three distinct decisions the helper makes: which
 * state branch answers, whether an initiation failure overrides it, and what the
 * unhandled-state fallback yields. Every other branch is pinned by
 * [VoiceCallStatusTextTest]; goldens exist to catch the whole-tree changes a
 * resource or string-resolution swap would make, not to re-enumerate the table.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceCallStatusTextSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun activePttCallTransmitting_matchesSemanticsSnapshot() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            isPttMode = true,
            isPttActive = true,
        )
        assertTreeHasContent(tree(), resText(R.string.call_status_transmitting))
        assertTreeLacksContent(
            tree(),
            resText(R.string.call_status_listening),
            ACTIVE_DURATION,
        )
        assertSnapshot(
            name = "VoiceCallStatusText-pttTransmitting",
            state = "Active call, PTT mode, push-to-talk held: the transmit label, not the duration",
            tree = tree(),
        )
    }

    @Test
    fun initiationFailureOverridesActiveCall_matchesSemanticsSnapshot() {
        renderStatus(
            callState = CallState.Active(IDENTITY),
            initiationFailure = CallInitiationFailure.MICROPHONE_PERMISSION_DENIED,
            isPttMode = true,
            isPttActive = true,
        )
        assertTreeHasContent(tree(), resText(R.string.call_error_microphone_permission))
        assertTreeLacksContent(
            tree(),
            resText(R.string.call_status_transmitting),
            ACTIVE_DURATION,
        )
        assertSnapshot(
            name = "VoiceCallStatusText-initiationFailure",
            state = "Active call plus a microphone-permission initiation failure: the failure text wins",
            tree = tree(),
        )
    }

    @Test
    fun unhandledCallStateFallsBackToCalling_matchesSemanticsSnapshot() {
        renderStatus(callState = CallState.Incoming(IDENTITY))
        assertTreeHasContent(tree(), resText(R.string.call_status_calling))
        assertTreeLacksContent(
            tree(),
            resText(R.string.call_status_ringing),
            resText(R.string.call_status_connecting),
            resText(R.string.call_status_ended),
        )
        assertSnapshot(
            name = "VoiceCallStatusText-unhandledState",
            state = "Incoming call (no explicit branch): the calling fallback",
            tree = tree(),
        )
    }

    private fun tree(): String = composeRule.onRoot().snapshotTree()

    private fun renderStatus(
        callState: CallState,
        initiationFailure: CallInitiationFailure? = null,
        isPttMode: Boolean = false,
        isPttActive: Boolean = false,
        formattedDuration: String = ACTIVE_DURATION,
    ) {
        composeRule.setContent {
            MaterialTheme {
                Text(
                    voiceCallStatusText(
                        callState = callState,
                        initiationFailure = initiationFailure,
                        isPttMode = isPttMode,
                        isPttActive = isPttActive,
                        formattedDuration = formattedDuration,
                    ),
                )
            }
        }
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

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
        val found = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics snapshot carries $found, which this state must not show; the tree was:\n$tree",
            found.isEmpty(),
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
            "Semantics snapshot '$name' is blank; it characterizes nothing.",
            recorded.isNotBlank(),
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
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val IDENTITY = "a1b2c3d4"
        const val ACTIVE_DURATION = "01:23"
    }
}
