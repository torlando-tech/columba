package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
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
 * Layer A for the crash-reporting onboarding page
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the consent screen's merged
 * accessibility tree recorded once per consent state, so a later extraction of the
 * onboarding pages into `:ui` can be shown to expose the same nodes — the consent copy,
 * the card's toggle, and both navigation actions — and to keep reporting the switch's
 * state, which is the only thing distinguishing the two.
 *
 * The card's border color (`primary` when enabled, `outline` when not) is drawn, not
 * announced, so it is out of reach here; the toggle state is the semantics-visible half
 * of the same branch, and it is what [consentOn_matchesSemanticsSnapshot] pins.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them (omit the flag to compare — `-PrecordTexts=false`
 * recording anyway was fixed in #1375).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CrashReportingPageSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun consentOff_matchesSemanticsSnapshot() {
        renderPage(crashReportingEnabled = false)

        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "CrashReportingPage-consentOff",
            state =
                "CrashReportingPage(crashReportingEnabled = false): consent copy, the 'Crash " +
                    "Reports' card with its switch off, and the Back/Continue actions",
            tree = tree,
        )
        assertSnapshotHasContent(tree, TITLE, CARD_TITLE, TOGGLE_HELPER, BACK, CONTINUE)
        composeRule.onAllNodes(isToggleable()).onFirst().assertIsOff()
    }

    @Test
    fun consentOn_matchesSemanticsSnapshot() {
        renderPage(crashReportingEnabled = true)

        val tree = composeRule.onRoot().snapshotTree()
        assertSnapshot(
            name = "CrashReportingPage-consentOn",
            state =
                "CrashReportingPage(crashReportingEnabled = true): the same tree as consent off " +
                    "with the card's switch reporting On",
            tree = tree,
        )
        assertSnapshotHasContent(tree, TITLE, CARD_TITLE, TOGGLE_HELPER, BACK, CONTINUE)
        composeRule.onAllNodes(isToggleable()).onFirst().assertIsOn()
    }

    private fun renderPage(crashReportingEnabled: Boolean) {
        composeRule.setContent {
            MaterialTheme {
                CrashReportingPage(
                    crashReportingEnabled = crashReportingEnabled,
                    onCrashReportingToggle = {},
                    onBack = {},
                    onContinue = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Guards against a snapshot of the wrong node: the tree must still name [expected]. */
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
        const val TITLE = "Help Us Improve"

        const val CARD_TITLE = "Crash Reports"

        const val TOGGLE_HELPER = "You can change this anytime in Settings → Advanced"

        const val BACK = "Back"

        const val CONTINUE = "Continue"
    }
}
