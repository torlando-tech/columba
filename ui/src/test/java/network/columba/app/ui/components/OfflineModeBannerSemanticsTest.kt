package network.columba.app.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.rns.api.model.NetworkStatus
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
 * Layer A for [OfflineModeBanner]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the merged accessibility
 * tree recorded as text for the three visible states — SHUTDOWN copy with the
 * Reconnect button, ERROR copy with the Reconnect button, and the restarting
 * state that swaps the button for a spinner carrying its own content description
 * — so a later extraction of `ui/components` into `:ui` can be shown to expose the
 * same nodes per state.
 *
 * Record mode follows the text-goldens convention ([TextGoldens]): run the
 * unit-test task with `-PrecordTexts` to rewrite the files under
 * `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class OfflineModeBannerSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shutdownBanner_matchesSemanticsSnapshot() {
        renderBanner(networkStatus = NetworkStatus.SHUTDOWN, isRestarting = false)
        val tree = rootTree()
        assertSnapshot(
            name = "OfflineModeBanner-shutdown",
            state = "SHUTDOWN, not restarting: 'Columba is offline' copy plus the Reconnect button",
            tree = tree,
        )
        assertTreeHasContent(tree, "Columba is offline", "Reconnect", "Role = 'Button'")
        assertTreeLacksContent(tree, "Reconnecting", "Connection error")
    }

    @Test
    fun errorBanner_matchesSemanticsSnapshot() {
        renderBanner(networkStatus = NetworkStatus.ERROR(message = "interface down"), isRestarting = false)
        val tree = rootTree()
        assertSnapshot(
            name = "OfflineModeBanner-error",
            state = "ERROR, not restarting: 'Connection error' copy plus the Reconnect button",
            tree = tree,
        )
        assertTreeHasContent(tree, "Connection error", "Reconnect", "Role = 'Button'")
        assertTreeLacksContent(tree, "Columba is offline", "Reconnecting in progress")
    }

    @Test
    fun restartingBanner_matchesSemanticsSnapshot() {
        renderBanner(networkStatus = NetworkStatus.SHUTDOWN, isRestarting = true)
        val tree = rootTree()
        assertSnapshot(
            name = "OfflineModeBanner-restarting",
            state = "isRestarting = true: 'Reconnecting…' copy, spinner with 'Reconnecting in progress' description, no Reconnect button",
            tree = tree,
        )
        assertTreeHasContent(tree, "Reconnecting…", "Reconnecting in progress", "ProgressBarRangeInfo")
        assertTreeLacksContent(tree, "Role = 'Button'", "Columba is offline")
    }

    private fun renderBanner(
        networkStatus: NetworkStatus,
        isRestarting: Boolean,
    ) {
        render {
            OfflineModeBanner(
                networkStatus = networkStatus,
                isRestarting = isRestarting,
                onReconnect = {},
            )
        }
    }

    private fun render(content: @Composable () -> Unit) {
        composeRule.setContent {
            content()
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root. */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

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
        return File(
            if (File("src/test/resources/semantics").isDirectory()) {
                "src/test/resources/semantics"
            } else {
                "app/src/test/resources/semantics"
            },
            "$name.txt",
        )
    }
}
