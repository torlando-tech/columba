package network.columba.app.ui.components

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.InterfaceConfigState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * Layer A (semantics snapshot) for [InterfaceConfigDialog].
 *
 * The dialog's contract is *dispatch*: one `InterfaceConfigState` decides which of the
 * ten public composables render, in which state, and the advanced section sits behind
 * internal `showAdvanced` state. The existing text goldens
 * (`InterfaceConfigTextGoldenTest`) record the visible strings; these snapshots add what
 * strings cannot carry - selected/toggleable state, disabled controls, containers, shapes
 * and the action lists - so the `:ui` extraction can be proven equivalent rather than
 * merely re-worded.
 *
 * Every state below reaches the advanced section by tapping "Advanced Options", because
 * that is where the type-specific fields, the network-restriction selector and the mode
 * selector live. The restriction selector is the file's sharpest guarded path (it renders
 * for IP transports, never for AndroidBLE, and for RNode only in TCP connection mode), so
 * it is pinned in both directions.
 *
 * Re-record with `-PrecordTexts` (see `.scratch/ui-extraction-harness/plan-harness.md`
 * §2.3), review the diff, then re-run without the flag.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceConfigDialogSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun snapshot_addAutoInterfaceExpanded() {
        showAdvanced(InterfaceConfigState(), isEditing = false)

        val tree = dialogTree()
        expects(
            tree,
            "Add Interface",
            "Interface Name",
            "Interface Type",
            "Auto Discovery Configuration",
            "Discovery Scope",
            "Active On Network",
            "Wi-Fi only",
            "Interface Mode",
        )
        assertGolden("InterfaceConfigDialog-addAutoExpanded", tree)
    }

    @Test
    fun snapshot_editTcpClientExpanded() {
        showAdvanced(
            InterfaceConfigState(
                name = "home-relay",
                type = "TCPClient",
                targetHost = "relay.example",
            ),
            isEditing = true,
        )

        val tree = dialogTree()
        expects(
            tree,
            "Edit Interface",
            "Target Host *",
            "TCP Client Configuration",
            "IFAC (Network Access)",
            "SOCKS5 Proxy",
            "Update",
        )
        assertGolden("InterfaceConfigDialog-editTcpClientExpanded", tree)
    }

    @Test
    fun snapshot_tcpClientProxyExpanded() {
        showAdvanced(
            InterfaceConfigState(
                type = "TCPClient",
                targetHost = "relay.example",
                socksProxyEnabled = true,
            ),
            isEditing = false,
        )

        val tree = dialogTree()
        expects(
            tree,
            "SOCKS5 Proxy",
            "Proxy Host",
            "Proxy Port",
            "Orbot default: 9050.",
        )
        assertGolden("InterfaceConfigDialog-tcpClientProxyExpanded", tree)
    }

    @Test
    fun snapshot_addTcpServerExpanded() {
        showAdvanced(InterfaceConfigState(type = "TCPServer"), isEditing = false)

        val tree = dialogTree()
        expects(
            tree,
            "TCP Server Configuration",
            "Listen IP",
            "Listen Port",
            "Active On Network",
            "Any",
        )
        assertGolden("InterfaceConfigDialog-addTcpServerExpanded", tree)
    }

    @Test
    fun snapshot_addAndroidBleExpanded() {
        showAdvanced(InterfaceConfigState(type = "AndroidBLE"), isEditing = false)

        val tree = dialogTree()
        expects(tree, "Bluetooth LE Configuration", "Power Profile", "Interface Mode")
        assertTrue(
            "AndroidBLE is an out-of-band transport, so the IP restriction selector " +
                "must not render: ${restrictionLines(tree)}",
            restrictionLines(tree).isEmpty(),
        )
        assertGolden("InterfaceConfigDialog-addAndroidBleExpanded", tree)
    }

    @Test
    fun snapshot_addRNodeClassicExpanded() {
        showAdvanced(
            InterfaceConfigState(type = "RNode", connectionMode = "classic"),
            isEditing = false,
        )

        val tree = dialogTree()
        expects(
            tree,
            "Leave blank unless the RNode network requires an IFAC network name",
            "Interface Mode",
        )
        assertTrue(
            "a classic-mode RNode rides no IP transport, so the restriction selector " +
                "must not render: ${restrictionLines(tree)}",
            restrictionLines(tree).isEmpty(),
        )
        assertGolden("InterfaceConfigDialog-addRNodeClassicExpanded", tree)
    }

    @Test
    fun snapshot_addRNodeTcpExpanded() {
        showAdvanced(
            InterfaceConfigState(type = "RNode", connectionMode = "tcp"),
            isEditing = false,
        )

        val tree = dialogTree()
        expects(
            tree,
            "Leave blank unless the RNode network requires an IFAC network name",
            "Active On Network",
        )
        assertGolden("InterfaceConfigDialog-addRNodeTcpExpanded", tree)
    }

    private fun showAdvanced(
        configState: InterfaceConfigState,
        isEditing: Boolean,
    ) {
        composeRule.setContent {
            InterfaceConfigDialog(
                configState = configState,
                isEditing = isEditing,
                onDismiss = {},
                onSave = {},
                onConfigUpdate = {},
            )
        }
        composeRule.waitForIdle()
        // The dialog content scrolls, and on the taller types "Advanced Options" starts
        // below the fold: without scrolling first the tap lands outside the window and
        // the type-specific section never expands.
        composeRule.onNodeWithText("Advanced Options").performScrollTo().performClick()
        composeRule.waitForIdle()
    }

    /**
     * `AlertDialog` content lives in its own window, so the compose test root may be a
     * separate, empty tree. Pick the root that actually hosts the dialog.
     */
    private fun dialogTree(): String {
        val roots = composeRule.onAllNodes(isRoot())
        val trees = roots.fetchSemanticsNodes().indices.map { roots[it].snapshotTree() }
        val dialog =
            checkNotNull(trees.firstOrNull { it.contains("Advanced Options") }) {
                "AlertDialog content never reached the semantics tree (root sizes: " +
                    "${trees.map { it.lines().size }})"
            }
        return dialog
    }

    private fun restrictionLines(tree: String): List<String> =
        tree.lines().filter { line ->
            line.contains("Active On Network") || line.contains("Network restriction")
        }

    private fun expects(
        tree: String,
        vararg texts: String,
    ) {
        texts.forEach { assertTrue("snapshot lost '$it'", tree.contains(it)) }
    }

    private fun assertGolden(
        name: String,
        tree: String,
    ) {
        val file = goldenFile(name)
        val normalized = tree.normalized()
        if (recording) {
            file.parentFile?.mkdirs()
            file.writeText(normalized)
            return
        }
        assertTrue(
            "Semantics snapshot '$name' is missing - record it with " +
                "./gradlew :app:testNoSentryKotlinBackendDebugUnitTest --tests " +
                "'${javaClass.name}' -PrecordTexts, review the recorded tree, and re-run.",
            file.exists(),
        )
        val expected = file.readText().normalized()
        assertTrue(
            "Semantics tree differs from snapshot '$name'\n" +
                "--- expected (${file.path}) ---\n$expected\n--- actual ---\n$normalized",
            normalized == expected,
        )
    }

    // printToString() renders some property values with Object.toString(), which carries a
    // per-JVM identity hash; fold it so a golden recorded in one test JVM does not drift in
    // the next. Local copy until the central fix lands in ComposeUiHarness
    // (`.scratch/ui-extraction-harness/findings/harness-wave1-006-007-013.md` 1).
    private fun String.normalized(): String = replace(identityHash) { "${it.groupValues[1]}@<id>" }

    private fun goldenFile(name: String): File {
        val workingDir = File(System.getProperty("user.dir"))
        val candidates =
            listOf(
                File(workingDir, "src/test/resources/semantics/$name.txt"),
                File(workingDir, "app/src/test/resources/semantics/$name.txt"),
            )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }

    companion object {
        private val recording: Boolean
            get() =
                System.getProperty("recordTexts")?.toBooleanStrictOrNull()
                    ?: System.getenv("RECORD_TEXTS")?.toBooleanStrictOrNull()
                    ?: false

        private val identityHash = Regex("""([A-Z][A-Za-z0-9_$.]*)@([0-9a-fA-F]{1,8})(?=')""")
    }
}
