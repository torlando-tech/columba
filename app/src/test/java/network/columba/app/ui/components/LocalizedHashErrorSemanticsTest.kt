package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.util.DestinationHashValidator.HashErrorReason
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
 * Layer A for `localizedHashErrorText`
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1). The helper returns a
 * localized String and has no node tree of its own (issue note), so it is
 * characterized through a test-file host that renders the resolved text into a
 * `Text`, and that node is recorded.
 *
 * What this pins for the `:ui` extraction: which `@StringRes` each
 * [HashErrorReason] resolves to AND where the validator's format args land —
 * the LENGTH golden carries both substituted numbers, so a dropped arg spread, a
 * swapped arg order or a remapped reason changes the recorded text.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them (omit the flag to compare — `-PrecordTexts=false`
 * still records, see `app/build.gradle.kts:409`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LocalizedHashErrorSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun lengthReason_matchesSemanticsSnapshot() {
        renderError(reason = HashErrorReason.LENGTH, args = listOf(HASH_LENGTH, ACTUAL_LENGTH))
        val tree = errorNodeTree()
        assertSnapshot(
            name = "LocalizedHashError-length",
            state =
                "LENGTH reason with args [16, 8] rendered through a Text host: both numbers " +
                    "substituted into the length-mismatch message",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Hash must be 16 characters (got 8)")
    }

    @Test
    fun emptyReason_matchesSemanticsSnapshot() {
        renderError(reason = HashErrorReason.EMPTY, args = emptyList())
        val tree = errorNodeTree()
        assertSnapshot(
            name = "LocalizedHashError-empty",
            state = "EMPTY reason with no format args rendered through a Text host",
            tree = tree,
        )
        assertSnapshotHasContent(tree, "Hash cannot be empty")
    }

    private fun renderError(
        reason: HashErrorReason,
        args: List<Any>,
    ) {
        composeRule.setContent {
            MaterialTheme {
                HashErrorHost(reason = reason, args = args)
            }
        }
        composeRule.waitForIdle()
    }

    private fun errorNodeTree(): String =
        composeRule
            .onNodeWithTag(HASH_ERROR_HOST_TAG)
            .snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong node: the tree must still
     * name the [expected] resolved text.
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
        const val HASH_LENGTH = 16

        const val ACTUAL_LENGTH = 8
    }
}

/**
 * Test-only host: `localizedHashErrorText` yields a plain String, so its output is
 * only observable once a render site puts it on screen.
 */
@Composable
private fun HashErrorHost(
    reason: HashErrorReason,
    args: List<Any>,
) {
    Text(
        text = localizedHashErrorText(reason = reason, args = args),
        modifier = Modifier.testTag(HASH_ERROR_HOST_TAG),
    )
}

private const val HASH_ERROR_HOST_TAG = "localized-hash-error-host"
