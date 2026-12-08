package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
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
 * Layer A for [CompletePage] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree of the real page in its two key states — the empty
 * finish (`selectedInterfaces.isEmpty()`: anonymous identity, "None selected",
 * disabled QR button) and the populated finish (named identity, joined interface
 * list, enabled QR button). The `isEnabled` tri-state of [SummaryRow] flips across
 * the two states so both the check-icon branch and the plain-value branch land in
 * a golden.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CompletePageSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun defaults_matchesSemanticsSnapshot() {
        render()
        val tree = rootTree()
        assertSnapshot(
            name = "CompletePage-defaults",
            state = "empty finish: anonymous identity, no networks, notifications enabled (check icon), battery restricted, QR button disabled, 'Start Messaging'",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "You're all set!",
            "Anonymous Peer",
            "None selected",
            "Enabled",
            "Restricted",
            "Show QR Code",
            "Start Messaging",
        )
    }

    @Test
    fun populated_matchesSemanticsSnapshot() {
        render(
            displayName = "Alice",
            selectedInterfaces = setOf(OnboardingInterfaceType.RNODE, OnboardingInterfaceType.TCP),
            notificationsEnabled = false,
            batteryOptimizationExempt = true,
            qrCodeData = "lxst://alice-identity-hash",
        )
        val tree = rootTree()
        assertSnapshot(
            name = "CompletePage-populated",
            state = "named identity 'Alice', LoRa + TCP networks joined (drives the 'Configure LoRa Radio' primary label), notifications disabled, battery unrestricted, QR button enabled",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Alice",
            "LoRa Radio, Internet (TCP)",
            "Disabled",
            "Unrestricted",
            "Configure LoRa Radio",
        )
        assertTreeLacksContent(tree, "Start Messaging", "Anonymous Peer")
    }

    private fun render(
        displayName: String = "",
        selectedInterfaces: Set<OnboardingInterfaceType> = emptySet(),
        notificationsEnabled: Boolean = true,
        batteryOptimizationExempt: Boolean = false,
        qrCodeData: String? = null,
    ) {
        composeRule.setContent {
            MaterialTheme {
                CompletePage(
                    displayName = displayName,
                    selectedInterfaces = selectedInterfaces,
                    notificationsEnabled = notificationsEnabled,
                    batteryOptimizationExempt = batteryOptimizationExempt,
                    isSaving = false,
                    onStartMessaging = {},
                    qrCodeData = qrCodeData,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still
     * name the expected strings the state is supposed to expose, not just an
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
}
