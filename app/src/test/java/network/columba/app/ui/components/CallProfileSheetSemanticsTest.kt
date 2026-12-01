package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.CodecProfile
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
 * Layer A for the in-call LXST profile picker
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree of [CallProfileSheetContent] recorded as text, so a later extraction of
 * `ui/components` into `:ui` can be shown to expose the same rows — every
 * profile's label, description, experimental overline, per-profile test tag, and
 * which single row carries the selected state.
 *
 * Only [CallProfileSheetContent] is captured: the modal wrapper [CallProfileSheet]
 * lives in a dialog window that is not part of the Compose test root under
 * Robolectric (same limitation recorded in [CallProfileSheetTest]).
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CallProfileSheetSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun activeQualityProfile_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                CallProfileSheetContent(
                    activeProfileCode = CodecProfile.QUALITY_MEDIUM.code,
                    onProfileSelected = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "CallProfileSheet",
            state = "backend reports the medium-quality profile (0x40) as active",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            resText(R.string.call_profile_title),
            "profileOption_MQ",
            "profileOption_ULL",
            resText(R.string.call_profile_experimental),
        )
    }

    @Test
    fun noActiveProfile_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                CallProfileSheetContent(activeProfileCode = null, onProfileSelected = {})
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "CallProfileSheet-noActiveProfile",
            state = "backend has not reported a profile yet (activeProfileCode = null)",
            tree = tree,
        )
        assertSnapshotHasContent(tree, resText(R.string.call_profile_title), "profileOption_ULBW")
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
     * name the localized [expected] strings and tags of the composable under
     * test, not just an `Unmerged` scaffold.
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
