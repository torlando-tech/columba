package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import network.columba.app.service.ConversationLinkManager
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
 * Layer A for [QualitySelectionDialog]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * trees of the three shapes of the dialog's scrollable option list — plain
 * options with a recommended + experimental chip row, the probing path-info card,
 * and an active link's metrics line — recorded under
 * `app/src/test/resources/semantics/`.
 *
 * `AlertDialog` composes into its own window, so every dump walks all roots
 * (`onRoot()` resolves exactly one) and joins them sorted; the golden does not
 * depend on window registration order.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class QualitySelectionDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun optionsDialog_matchesSemanticsSnapshot() {
        renderDialog(
            subtitle = "Choose the recording format",
            options = TEST_OPTIONS,
            initialSelection = "high",
            recommendedOption = "high",
            transferTimeEstimates = mapOf("high" to "12s", "medium" to "6s"),
        )
        val tree = allRootsTree()
        assertSnapshot(
            name = "QualitySelectionDialog-options",
            state = "subtitle, three options (high selected + recommended, experimental passthrough), transfer times, Confirm/Cancel",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Quality",
            "Choose the recording format",
            "High",
            "Medium",
            "Passthrough",
            "Recommended",
            "Experimental",
            "12s",
            "6s",
            "Confirm",
            "Cancel",
            "Selected = 'true'",
        )
        assertEquals("exactly one selected row", 1, countOccurrences(tree, "Selected = 'true'"))
        assertTreeLacksContent(tree, "Probing link...", "No active link")
    }

    @Test
    fun probingDialog_matchesSemanticsSnapshot() {
        renderDialog(
            subtitle = null,
            options = TEST_OPTIONS,
            initialSelection = "medium",
            recommendedOption = "high",
            isProbing = true,
        )
        val tree = allRootsTree()
        assertSnapshot(
            name = "QualitySelectionDialog-probing",
            state = "isProbing = true with no link state: spinner + 'Probing link...' card above the options",
            tree = tree,
        )
        assertTreeHasContent(tree, "Probing link...", "ProgressBarRangeInfo", "Confirm")
        assertTreeLacksContent(tree, "Choose the recording format", "12s", "2 hops")
    }

    @Test
    fun activeLinkDialog_matchesSemanticsSnapshot() {
        renderDialog(
            subtitle = null,
            options = TEST_OPTIONS,
            initialSelection = "high",
            recommendedOption = "high",
            linkState =
                ConversationLinkManager.LinkState(
                    isActive = true,
                    hops = 2,
                    linkMtu = 250,
                    nextHopBitrateBps = 115200L,
                ),
        )
        val tree = allRootsTree()
        assertSnapshot(
            name = "QualitySelectionDialog-activeLink",
            state = "active link with 2 hops, 115200 bps next hop, MTU 250: metrics line in the path-info card",
            tree = tree,
        )
        assertTreeHasContent(tree, "2 hops", "MTU", "Confirm")
        assertTreeLacksContent(tree, "Probing link...", "Connecting...")
    }

    private fun renderDialog(
        subtitle: String?,
        options: List<QualityOption<String>>,
        initialSelection: String,
        recommendedOption: String,
        isProbing: Boolean = false,
        linkState: ConversationLinkManager.LinkState? = null,
        transferTimeEstimates: Map<String, String?>? = null,
    ) {
        composeRule.setContent {
            QualitySelectionDialog(
                title = "Quality",
                subtitle = subtitle,
                options = options,
                initialSelection = initialSelection,
                recommendedOption = recommendedOption,
                linkState = linkState,
                isProbing = isProbing,
                transferTimeEstimates = transferTimeEstimates,
                onConfirm = {},
                onDismiss = {},
            )
        }
        composeRule.waitForIdle()
    }

    /** Merged tree of every window (activity root + the dialog window), sorted for stability. */
    private fun allRootsTree(): String {
        val roots = composeRule.onAllNodes(isRoot())
        val windowCount = roots.fetchSemanticsNodes().size
        return (0 until windowCount)
            .map { roots[it].snapshotTree().normalized() }
            .sorted()
            .joinToString("\n\n")
    }

    // REMOVE-AFTER-#1332: snapshotTree() prints scrollable-container shapes via
    // Object.toString(), so `…Shape@<hex>` drifts per JVM; fold the hash to a fixed
    // token until snapshotTree itself sanitizes it (findings/harness-wave1-006-007-013.md §1).
    private fun String.normalized(): String = replace(IDENTITY_HASH) { "${it.groupValues[1]}@<id>" }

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

    /** Number of non-overlapping occurrences of [needle] in [tree]. */
    private fun countOccurrences(
        tree: String,
        needle: String,
    ): Int {
        var count = 0
        var index = tree.indexOf(needle)
        while (index >= 0) {
            count++
            index = tree.indexOf(needle, index + needle.length)
        }
        return count
    }

    private companion object {
        // Identity hashes are ints printed as 1-8 hex digits; anchoring on the
        // closing quote keeps text that merely contains '@' untouched.
        val IDENTITY_HASH = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")

        val TEST_OPTIONS =
            listOf(
                QualityOption(value = "high", displayName = "High", description = "Sharpest detail"),
                QualityOption(value = "medium", displayName = "Medium", description = "Balanced size"),
                QualityOption(
                    value = "passthrough",
                    displayName = "Passthrough",
                    description = "No re-encoding",
                    isExperimental = true,
                ),
            )
    }
}
