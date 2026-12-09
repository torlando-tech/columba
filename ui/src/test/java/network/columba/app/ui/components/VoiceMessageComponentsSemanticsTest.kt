package network.columba.app.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.audio.VoiceMessagePlayerState
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.torlando.lxst.recording.RecorderState
import java.io.File

/**
 * Layer A for the voice-message row components
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * trees of [VoiceRecordingControls], [VoiceDraftPreview] and [VoiceMessageBubble]
 * recorded as text, so a later extraction of `ui/components` into `:ui` can be
 * shown to expose the same nodes — the per-state labels, the announced play /
 * pause / start / stop / cancel contentDescriptions, and the waveform
 * ProgressBarRangeInfo that encodes playback position.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class VoiceMessageComponentsSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun readyControls_matchSemanticsSnapshot() {
        renderControls()
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-controlsReady",
            state = "Idle recorder, permission granted, supported: 'Ready to record a voice message', 'Start recording' and 'Cancel recording' actions",
            tree = tree,
        )
        assertTreeHasContent(tree, "Ready to record a voice message", "Start recording", "Cancel recording")
    }

    @Test
    fun recordingControls_matchSemanticsSnapshot() {
        renderControls(
            VoiceMessageRecordingState(recorderState = RecorderState.Recording(0L), elapsedMillis = 5_000L),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-controlsRecording",
            state = "RecorderState.Recording elapsed 5000ms: 'Recording' label, '0:05' timer, 'Stop recording' and 'Cancel recording' actions",
            tree = tree,
        )
        assertTreeHasContent(tree, "Recording", "0:05", "Stop recording", "Cancel recording")
    }

    @Test
    fun permissionControls_matchSemanticsSnapshot() {
        renderControls(hasPermission = false)
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-controlsPermission",
            state = "Permission missing, not permanently denied: explanatory text and the 'Grant microphone access' button (not 'Open settings')",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Microphone permission is required to record a voice message.",
            "Grant microphone access",
        )
        assertTreeLacksContent(tree, "Open settings")
    }

    @Test
    fun finalizingControls_matchSemanticsSnapshot() {
        renderControls(VoiceMessageRecordingState(recorderState = RecorderState.Finalizing, elapsedMillis = 12_000L))
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-controlsFinalizing",
            state = "RecorderState.Finalizing elapsed 12000ms: 'Finalizing' label, '0:12' timer, cancel action only — no start or stop",
            tree = tree,
        )
        assertTreeHasContent(tree, "Finalizing", "0:12", "Cancel recording")
        assertTreeLacksContent(tree, "Start recording", "Stop recording")
    }

    @Test
    fun draftPreview_matchesSemanticsSnapshot() {
        render {
            VoiceDraftPreview(
                durationMillis = 65_000L,
                state = VoiceMessagePlayerState(),
                onToggle = {},
                onRemove = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-draftPreview",
            state = "Draft of a 65s take, player idle: 'Voice message' title, '0:00 of 1:05' progress line, 'Play voice message' and 'Remove recording' actions",
            tree = tree,
        )
        assertTreeHasContent(tree, "Voice message", "0:00 of 1:05", "Play voice message", "Remove recording")
    }

    @Test
    fun draftPreviewPlaying_matchesSemanticsSnapshot() {
        render {
            VoiceDraftPreview(
                durationMillis = 65_000L,
                state = VoiceMessagePlayerState(playing = true, progressMs = 13_000, durationMs = 65_000),
                onToggle = {},
                onRemove = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-draftPreviewPlaying",
            state = "Draft playing at 13000ms of 65000ms: 'Pause voice message' action, '0:13 of 1:05' progress line, bar at 0.2",
            tree = tree,
        )
        assertTreeHasContent(tree, "Pause voice message", "0:13 of 1:05", "ProgressBarRangeInfo(current=0.2")
        assertTreeLacksContent(tree, "Play voice message")
    }

    @Test
    fun voiceBubble_matchesSemanticsSnapshot() {
        render {
            VoiceMessageBubble(
                title = "Voice message",
                state = VoiceMessagePlayerState(durationMs = 5_000),
                onToggle = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-bubble",
            state = "Received bubble with 5s audio probed, playback idle: title, 'Play voice message' action, '0:00 of 0:05' progress line, waveform range 0",
            tree = tree,
        )
        assertTreeHasContent(tree, "Voice message", "Play voice message", "0:00 of 0:05", "ProgressBarRangeInfo(current=0.0")
    }

    @Test
    fun voiceBubblePlaying_matchesSemanticsSnapshot() {
        render {
            VoiceMessageBubble(
                title = "Voice message",
                state = VoiceMessagePlayerState(playing = true, progressMs = 1_000, durationMs = 5_000),
                onToggle = {},
            )
        }
        val tree = rootTree()
        assertSnapshot(
            name = "VoiceMessageComponents-bubblePlaying",
            state = "Received bubble playing at 1000ms of 5000ms: 'Pause voice message' action, '0:01 of 0:05' progress line, waveform range 0.2",
            tree = tree,
        )
        assertTreeHasContent(tree, "Pause voice message", "0:01 of 0:05", "ProgressBarRangeInfo(current=0.2")
    }

    private fun renderControls(
        state: VoiceMessageRecordingState = VoiceMessageRecordingState(),
        hasPermission: Boolean = true,
    ) {
        render {
            VoiceRecordingControls(
                state = state,
                hasPermission = hasPermission,
                isSupported = true,
                onRequestPermission = {},
                onStart = {},
                onStop = {},
                onCancel = {},
            )
        }
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            content()
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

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

    /** Same record switch as [TextGoldens]: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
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
}
