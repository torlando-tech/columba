package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.model.FileAttachmentUi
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
 * Layer A for [FileAttachmentCard]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree recorded as text, so a later extraction of `ui/components` into `:ui` can
 * be shown to expose the same node — one clickable card carrying filename,
 * formatted size, and the MIME-typed icon description.
 *
 * The card merges its children into a single accessibility node, which is what
 * these snapshots pin: a modifier or semantics change that splits the card, drops
 * the click action, or reorders the texts drifts immediately.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FileAttachmentCardSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun knownFileType_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                FileAttachmentCard(
                    attachment =
                        FileAttachmentUi(
                            filename = "quarterly-report.pdf",
                            sizeBytes = 2_500_000,
                            mimeType = "application/pdf",
                            index = 0,
                        ),
                    onTap = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "FileAttachmentCard",
            state = "2.4 MB application/pdf attachment named quarterly-report.pdf",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            "quarterly-report.pdf",
            resText(R.string.file_attach_card_file_type, "application/pdf"),
        )
    }

    @Test
    fun unknownFileType_matchesSemanticsSnapshot() {
        composeTestRule.setContent {
            MaterialTheme {
                FileAttachmentCard(
                    attachment =
                        FileAttachmentUi(
                            filename = "payload.bin",
                            sizeBytes = 512,
                            mimeType = "application/octet-stream",
                            index = 0,
                        ),
                    onTap = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        val tree = renderedTree()
        assertSnapshot(
            name = "FileAttachmentCard-unknownType",
            state = "512 byte attachment with a MIME type the icon map does not know",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "payload.bin", "512 B")
    }

    /**
     * The composition root of the merged tree, which is what an accessibility
     * service walks. `ComposeTestRule.onRoot` is hidden in the Compose version
     * this repo pins, so take the single root node through the same matcher the
     * text-goldens harness uses ([TextGoldens.dumpTexts]).
     */
    private fun renderedTree(): String = composeTestRule.onAllNodes(isRoot())[0].snapshotTree().normalized()

    /**
     * Folds the `Object.toString()` identity hash a semantics property value can
     * carry (the scroll container of the sheet-style components reports one;
     * `RoundedCornerShape` prints its corners by value and so has none) to a
     * fixed placeholder: [snapshotTree] strips node ids and bounds, but a hash
     * left in a property value rewrites the golden on every fresh test JVM
     * without the screen having changed. The property and its class stay pinned.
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
     * name the visible [expected] strings of the composable under test, not just
     * an `Unmerged` scaffold.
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

    private fun resText(
        id: Int,
        arg: String,
    ): String = ApplicationProvider.getApplicationContext<Application>().getString(id, arg)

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
