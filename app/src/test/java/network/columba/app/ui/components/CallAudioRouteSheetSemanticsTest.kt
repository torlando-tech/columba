package network.columba.app.ui.components

import android.app.Application
import android.media.AudioDeviceInfo
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.model.CallAudioRoute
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
import java.io.File

/**
 * Layer A for the in-call audio output picker
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [CallAudioRouteSheetContent] recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same nodes — row labels,
 * per-device test tags, and which row carries the selected state.
 *
 * Only [CallAudioRouteSheetContent] is captured: the modal wrapper
 * [CallAudioRouteSheet] lives in a dialog window that is not part of the Compose
 * test root under Robolectric (same limitation recorded in
 * [CallProfileSheetTest]), so the sheet chrome is not representable here.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallAudioRouteSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    private val earpiece =
        CallAudioRoute(
            deviceId = 1,
            type = AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
            name = "Earpiece",
            isActive = false,
        )
    private val speaker =
        CallAudioRoute(
            deviceId = 2,
            type = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            name = "Speaker",
            isActive = true,
        )
    private val headset =
        CallAudioRoute(
            deviceId = 42,
            type = AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            name = "Galaxy Buds Pro",
            isActive = false,
        )
    private val unnamedHeadset =
        CallAudioRoute(
            deviceId = 7,
            type = AudioDeviceInfo.TYPE_WIRED_HEADSET,
            name = "",
            isActive = false,
        )

    @Test
    fun threeRoutesWithActiveSpeaker_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                CallAudioRouteSheetContent(routes = listOf(earpiece, speaker, headset), onRouteSelected = {})
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "CallAudioRouteSheet",
            state = "three routes (earpiece 1, active builtin speaker 2, named Bluetooth SCO headset 42)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, resText(R.string.call_audio_title), "callAudioRoute-42")
    }

    @Test
    fun noRoutesAvailable_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                CallAudioRouteSheetContent(routes = emptyList(), onRouteSelected = {})
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "CallAudioRouteSheet-noRoutes",
            state = "empty route list (platform reported no output devices)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, resText(R.string.call_audio_title), resText(R.string.call_audio_subtitle))
    }

    @Test
    fun unnamedHeadset_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                CallAudioRouteSheetContent(routes = listOf(unnamedHeadset), onRouteSelected = {})
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "CallAudioRouteSheet-unnamedHeadset",
            state = "single wired headset with a blank product name (generic device label fallback)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, resText(R.string.call_audio_unknown_device), "callAudioRoute-7")
    }

    /**
     * The composition root of the merged tree, which is what an accessibility
     * service walks. `ComposeTestRule.onRoot` is hidden in the Compose version
     * this repo pins, so take the single root node through the same matcher the
     * text-goldens harness uses ([TextGoldens.dumpTexts]).
     */
    private fun renderedTree(): String = composeTestRule.onAllNodes(isRoot())[0].snapshotTree().normalized()

    /**
     * Folds the `Object.toString()` identity hash some semantics property values
     * carry (`Shape = '…VerticalScrollableClipShape@7052ae55'`) to a fixed
     * placeholder: [snapshotTree] strips node ids and bounds, but a hash left in
     * a property value rewrites the golden on every fresh test JVM without the
     * screen having changed. The property and its class stay pinned.
     */
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    /**
     * A `Class@hash` suffix printed by `Object.toString()`. Identity hashes are
     * 32-bit, so the hex run is one to eight digits wide, and the tail is
     * anchored to the closing quote of the property value so ordinary text that
     * merely contains an `@` (`Text = 'user@example'`) is never rewritten.
     */
    private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the localized [expected] strings and the row tag of the composable
     * under test, not just an `Unmerged` scaffold.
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

    private fun resText(id: Int): String =
        ApplicationProvider.getApplicationContext<Application>().getString(id)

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
