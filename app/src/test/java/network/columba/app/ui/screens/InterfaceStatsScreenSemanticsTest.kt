package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import network.columba.app.R
import network.columba.app.test.InterfaceStatsTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.InterfaceStatsState
import network.columba.app.viewmodel.UiMessage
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
 * Layer A for [InterfaceStatsScreen] (`.scratch/ui-extraction-harness/plan-harness.md` §2): the
 * semantics tree of the real screen over a ViewModel seam pinned to one [InterfaceStatsState] per
 * branch the screen can take — loading, the three error/absent cases, an online RNode (the fullest
 * render: battery, radio settings, traffic), a connecting TCP client, a disabled interface, the
 * USB-permission surface, and an interface type the screen refuses to offer an editor for.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceStatsScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun loading_matchesSemanticsSnapshot() {
        render(InterfaceStatsState(isLoading = true))
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-loading",
            state = "state not yet loaded: scaffold titled 'Interface Stats' with a centred progress " +
                "indicator and no content cards",
            tree = tree,
        )
        assertTreeHasContent(tree, "Interface Stats")
        assertTreeLacksContent(tree, "Status", "Traffic Statistics", "Go Back")
    }

    @Test
    fun notFound_matchesSemanticsSnapshot() {
        render(
            InterfaceStatsState(
                isLoading = false,
                errorMessage = UiMessage.Text(R.string.iface_stats_not_found),
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-notFound",
            state = "the requested interface does not exist: resolved error text plus the 'Go Back' " +
                "action, no status card",
            tree = tree,
        )
        assertTreeHasContent(tree, "Interface not found", "Go Back")
        assertTreeLacksContent(tree, "Traffic Statistics")
    }

    @Test
    fun rnodeOnline_matchesSemanticsSnapshot() {
        render(InterfaceStatsTestFixtures.rnodeState())
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-rnodeOnline",
            state = "live RNode: title is the interface name, ENABLED + ONLINE badges, battery " +
                "reading, connection card, radio settings card, traffic statistics and the edit action",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "RNode 1",
            "Status",
            "ENABLED",
            "ONLINE",
            "Radio Settings",
            "SF11",
            "4/8",
            "14 dBm",
            "Traffic Statistics",
            "Edit Configuration",
        )
        assertTreeLacksContent(tree, "DISABLED", "OFFLINE", "USB permission required")
    }

    @Test
    fun tcpConnecting_matchesSemanticsSnapshot() {
        render(InterfaceStatsTestFixtures.tcpState())
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-tcpConnecting",
            state = "TCP client mid-connection: ENABLED + CONNECTING badges with the spinner, " +
                "connection card naming host and port, no radio card, edit action present",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Hub Client",
            "CONNECTING",
            "Connection",
            "Host",
            "hub.example:4242",
            "Edit Configuration",
        )
        assertTreeLacksContent(tree, "Radio Settings", "ONLINE", "OFFLINE")
    }

    @Test
    fun disabledInterface_matchesSemanticsSnapshot() {
        render(InterfaceStatsTestFixtures.tcpState(enabled = false, isConnecting = false))
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-disabledInterface",
            state = "interface switched off: a single DISABLED badge — the online/connecting/offline " +
                "badge is not rendered at all while switched off",
            tree = tree,
        )
        assertTreeHasContent(tree, "DISABLED", "Status")
        assertTreeLacksContent(tree, "ENABLED", "ONLINE", "CONNECTING", "OFFLINE")
    }

    @Test
    fun usbPermissionRequired_matchesSemanticsSnapshot() {
        render(
            InterfaceStatsTestFixtures.tcpState(
                isOnline = false,
                isConnecting = false,
                needsUsbPermission = true,
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-usbPermissionRequired",
            state = "an enabled-but-offline interface whose USB device needs permission: the error-" +
                "container prompt with its hint and the 'Grant USB Permission' action, next to OFFLINE",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "USB permission required",
            "Grant USB Permission",
            "OFFLINE",
        )
    }

    @Test
    fun nonEditableType_matchesSemanticsSnapshot() {
        render(
            InterfaceStatsTestFixtures.tcpState(
                isOnline = true,
                isConnecting = false,
                type = InterfaceStatsTestFixtures.NON_EDITABLE_TYPE,
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "InterfaceStatsScreen-nonEditableType",
            state = "an interface type the app has no editor for: online status and traffic render, " +
                "but no 'Edit Configuration' action anywhere",
            tree = tree,
        )
        assertTreeHasContent(tree, "ONLINE", "Traffic Statistics")
        assertTreeLacksContent(tree, "Edit Configuration")
    }

    private fun render(state: InterfaceStatsState) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceStatsScreen(
                    onNavigateBack = {},
                    onNavigateToEdit = { _, _ -> },
                    viewModel = InterfaceStatsTestFixtures.viewModel(state),
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The merged tree of the single rendered composition root (this screen hosts no dialogs). */
    private fun rootTree(): String = composeRule.onAllNodes(isRoot())[0].snapshotTree()

    /**
     * Guards against a snapshot that captured the wrong root: the tree must still name the
     * [expected] strings the state is supposed to expose, not just an empty scaffold.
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
