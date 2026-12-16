package network.columba.app.ui.screens.settings.dialogs

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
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
 * Layer A (harness plan §1) for [CrashReportingOptInDialog]: the merged
 * accessibility tree of the one-time crash-reporting consent dialog recorded as
 * text, so a later extraction of the settings dialogs into `:ui` can be shown
 * to expose the same nodes unchanged — the consent title, the full privacy
 * description (what is and is not sent to Sentry), and the Enable / Not now
 * actions (the leading bug icon is `contentDescription = null` on purpose).
 *
 * `AlertDialog` composes into its own window; the golden is taken through the
 * shared `snapshotAllWindows()` helper, which dumps every window
 * deterministically. [assertSnapshotHasContent] still fails the test loudly if
 * the captured tree lacks the dialog's strings.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the file under `app/src/test/resources/semantics/`
 * instead of asserting against it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingOptInDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaultDialog_matchesSemanticsSnapshot() {
        composeRule.setContent {
            CrashReportingOptInDialog(
                onEnable = {},
                onDismiss = {},
            )
        }
        composeRule.waitForIdle()
        val tree = composeRule.snapshotAllWindows()
        assertSnapshot(
            name = "CrashReportingOptInDialog-default",
            state = "One-time consent prompt: title 'Help improve Columba?', full Sentry privacy " +
                "description, Enable and Not now text buttons",
            tree = tree,
        )
        assertSnapshotHasContent(
            tree,
            TITLE,
            BODY_FRAGMENT,
            ENABLE_LABEL,
            NOT_NOW_LABEL,
        )
    }

    /**
     * Guards against a snapshot that captured the wrong root: the tree must
     * still name the [expected] strings the dialog is supposed to expose.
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
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private companion object {
        const val TITLE = "Help improve Columba?"
        const val BODY_FRAGMENT = "Message contents, contacts, keys and peer identifiers are excluded"
        const val ENABLE_LABEL = "Enable"
        const val NOT_NOW_LABEL = "Not now"
    }
}
