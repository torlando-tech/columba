package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [AddContactConfirmationDialog] — `plan-harness.md` §3.
 *
 * Pins the accessibility tree of the dialog in the two states its own internal
 * `showFullHash` toggle reaches, so a modifier/semantics regression during the
 * `:ui` extraction shows up as a diff in the committed tree instead of as a
 * manual review item. The interaction contract lives in
 * [AddContactConfirmationDialogTest]; `DialogTextGoldenTest` pins strings only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AddContactConfirmationDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun collapsedHash_rendersRecordedSemanticsTree() {
        showDialog()

        assertSnapshotMatches(
            name = "AddContactConfirmationDialog",
            state =
                "AddContactConfirmationDialog(destinationHash = $DESTINATION_HASH): dialog " +
                    "expanded to the hash + nickname form, hash collapsed to first8...last8, " +
                    "nickname empty, toggle labelled 'Show full'",
            tree = windowRootHosting(DIALOG_TITLE).snapshotTree(),
        )
    }

    @Test
    fun expandedHash_rendersRecordedSemanticsTree() {
        showDialog()
        composeTestRule.onNodeWithText("Show full").performClick()
        composeRule.waitForIdle()

        assertSnapshotMatches(
            name = "AddContactConfirmationDialog_expandedHash",
            state =
                "same dialog after one tap on 'Show full': destination hash rendered in full, " +
                    "toggle relabelled 'Show less'",
            tree = windowRootHosting(DIALOG_TITLE).snapshotTree(),
        )
    }

    private fun showDialog() {
        composeRule.setContent {
            MaterialTheme {
                AddContactConfirmationDialog(
                    destinationHash = DESTINATION_HASH,
                    onDismiss = {},
                    onConfirm = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * The semantics root that hosts the dialog.
     *
     * Compose publishes one semantics root per window, so the dialog is a root
     * alongside the test activity's own (empty) content root and `onRoot()` is
     * not usable here. The root holding [text] is the dialog's, which stays
     * correct whichever window surfaces on top.
     */
    private fun windowRootHosting(text: String): SemanticsNodeInteraction {
        val roots = composeTestRule.onAllNodes(isRoot()).fetchSemanticsNodes()
        val index = roots.indexOfFirst { it.containsText(text) }
        assertTrue(
            "No semantics root renders '$text' (${roots.size} root(s) found); " +
                "the dialog under test is not in the tree.",
            index >= 0,
        )
        return composeTestRule.onAllNodes(isRoot())[index]
    }

    private fun SemanticsNode.containsText(text: String): Boolean =
        config.contains(SemanticsProperties.Text) &&
            config[SemanticsProperties.Text].any { value -> value.text.contains(text) } ||
            children.any { child -> child.containsText(text) }

    /**
     * Compare [tree] against `app/src/test/resources/semantics/<name>.txt`.
     *
     * The first run writes the file and fails, so a snapshot can never pass
     * without having been read and committed; every later run compares
     * byte-for-byte. Volatile node ids and bounds are stripped by
     * [snapshotTree], per-composition object hashes by [stabilizeObjectIds].
     */
    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# State: $state\n\n${stabilizeObjectIds(tree).trimEnd()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered, Charsets.UTF_8)
            throw AssertionError(
                "Semantics snapshot '$name' recorded at ${file.path} — review the captured " +
                    "tree, commit it, then re-run to assert against it.",
            )
        }
        assertEquals(
            "Semantics tree drifted from snapshot '$name' — the accessibility shape of the " +
                "dialog changed; re-record only when that change is intentional.",
            file.readText(Charsets.UTF_8),
            rendered,
        )
    }

    /**
     * Collapse the identity hash the nickname field publishes as
     * `FillableData`: a per-composition object reference, not a screen
     * property, so it would make every snapshot run drift.
     */
    private fun stabilizeObjectIds(tree: String): String = FILLABLE_DATA_VALUE.replace(tree, "FillableData = '<AndroidFillableData>'")

    /** `app/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "app/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }

    private companion object {
        const val DESTINATION_HASH = "a1b2c3d4e5f60718293a4b5c6d7e8f90"
        const val DIALOG_TITLE = "Add Contact?"
        val FILLABLE_DATA_VALUE = Regex("""FillableData = '[^']*'""")
    }
}
