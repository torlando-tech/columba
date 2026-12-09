package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) of the extraction-equivalence harness for
 * [PropagationNodeReorderList] — `plan-harness.md` §3.
 *
 * Pins the accessibility tree the priority list renders across its three
 * meaningful row states in one pass: the active relay (priority badge + name +
 * "Current relay" indicator, no "Set active now"), a failed relay (short-hash
 * line + the decoded failure warning "No path to relay (NO_PATH) · Just now"),
 * and a plain relay. Together these three rows also cover every
 * `networkRestrictionLabel` mapping ("Any", "Wi-Fi only", "Cellular only"). The
 * reorder/interaction contract is pinned in [PropagationNodeReorderListTest];
 * this file only fixes the *shape* of the rendered semantics so a
 * modifier/semantics regression shows up as a golden drift.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PropagationNodeReorderListSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun populatedList_rendersRecordedSemanticsTree() {
        val now = System.currentTimeMillis()
        val rows =
            listOf(
                PropagationNodeRow(
                    destinationHash = "relayactive01",
                    displayName = "Alpha",
                    networkRestriction = "ANY",
                    isActive = true,
                ),
                PropagationNodeRow(
                    destinationHash = "relayfailing02",
                    displayName = "Beta",
                    networkRestriction = "WIFI_ONLY",
                    failureReason = UiMessage.Raw("No path to relay"),
                    failureAtMs = now,
                    failureCode = 9,
                ),
                PropagationNodeRow(
                    destinationHash = "relayplain0003",
                    displayName = "Gamma",
                    networkRestriction = "CELLULAR_ONLY",
                ),
            )

        composeTestRule.setContent {
            PropagationNodeReorderList(
                items = rows,
                onReorder = {},
                onRestrictionChange = { _, _ -> },
                onRemove = {},
                onSetActiveNow = {},
            )
        }
        composeTestRule.waitForIdle()

        val tree = composeTestRule.onRoot().snapshotTree()

        assertSnapshotMatches(
            name = "PropagationNodeReorderList",
            state =
                "PropagationNodeReorderList(relayactive01/Alpha/ANY isActive, " +
                    "relayfailing02/Beta/WIFI_ONLY with failure 'No path to relay' code 9 at now, " +
                    "relayplain0003/Gamma/CELLULAR_ONLY): the active relay shows the 'Current relay' " +
                    "indicator and no 'Set active now'; the failed relay shows a short-hash line and the " +
                    "'No path to relay (NO_PATH) · Just now' warning; restriction chips read 'Any', " +
                    "'Wi-Fi only', 'Cellular only'",
            tree = tree,
        )
    }

    /**
     * Compare [tree] against `app/src/test/resources/semantics/<name>.txt`.
     *
     * The first run writes the file and fails, so a snapshot can never pass
     * without having been read and committed; every later run compares
     * byte-for-byte. Volatile node ids and bounds are already stripped by
     * [snapshotTree]; no per-test normalizer is added here so a golden that
     * drifts on a per-composition object hash surfaces instead of being masked
     * locally (see the pending central sanitizer, PR #1332).
     */
    private fun assertSnapshotMatches(
        name: String,
        state: String,
        tree: String,
    ) {
        val dir = semanticsDir()
        dir.mkdirs()
        val file = File(dir, "$name.txt")
        val expected = "# State: $state\n\n$tree\n"
        if (!file.exists() || file.readText() == "") {
            file.writeText(expected)
            fail(
                "Recorded a new semantics snapshot for '$name' at ${file.path}. " +
                    "Review the recorded tree for the meaningful nodes (texts, content " +
                    "descriptions, states), commit it, and re-run to assert stability.",
            )
        }
        val golden = file.readText()
        if (golden != expected) {
            fail(
                "Semantics snapshot for '$name' no longer matches the committed golden.\n" +
                    "--- committed ---\n$golden\n--- this run ---\n$expected",
            )
        }
    }

    /** `app/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun semanticsDir(): File {
        val cwd = File(System.getProperty("user.dir"))
        val moduleRelative = File(cwd, "src/test/resources/semantics")
        val repoRelative = File(cwd, "app/src/test/resources/semantics")
        return when {
            moduleRelative.isDirectory -> moduleRelative
            repoRelative.isDirectory -> repoRelative
            else -> moduleRelative
        }
    }
}
