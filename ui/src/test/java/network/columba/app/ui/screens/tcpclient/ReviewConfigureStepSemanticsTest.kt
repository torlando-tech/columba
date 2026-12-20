package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.RecordingTcpClientWizardViewModel
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.reviewConfigureStep
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.TcpClientWizardState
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
 * Layer A for `ReviewConfigureStep.kt` (issue 137): the merged accessibility tree of the real step over
 * the states its one parameter actually branches on.
 *
 * [TcpClientWizardState] holds fourteen user-visible switches and fields; the step reads them in six
 * branches — `isCustomMode` in the server recap card (`ReviewConfigureStep.kt:109`), `passphraseVisible`
 * through `IfacConfigCard` (`:160`), `socksProxyEnabled` around the SOCKS host/port block
 * (`:275`), `kissFraming` around the fixed-MTU block (`:348`), the MTU validator's error-or-hint
 * supporting text (`:350-358`), and `networkRestriction` / `interfaceMode` / `bootstrapOnly` as the
 * selected entry of each control (`:178`, `:196`, `:232`). The three goldens below cover every one of
 * those branches, with the middle one taking the "everything the user can open is open" corner and the
 * third the guarded MTU-error corner on the custom-server path.
 *
 * Nothing here composes a dialog or a popup — the mode dropdown starts collapsed — so the single-root
 * [snapshotTree] is the whole step. The step is a plain `verticalScroll` `Column`
 * (`ReviewConfigureStep.kt:77-82`), not a lazy list, so every row is composed and lands in the tree even
 * where the viewport clips it; each golden is checked to contain the row at the very bottom of the step
 * (the KISS card description, and the fixed-MTU field when it is expanded), which is what proves the
 * recorded tree is the whole screen and not a viewport prefix (plan §2.1 note 4).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to rewrite
 * the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs must omit the
 * flag entirely (plan §7.0 vacuous-compare hazard), and the compared text includes the `# <state>` header
 * byte-for-byte.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReviewConfigureStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun communityServerDefaults_matchesSemanticsSnapshot() {
        assertState(
            name = "ReviewConfigureStep-communityServerDefaults",
            state =
                "the step as reached from a community server, nothing edited: the server recap card naming " +
                    "'Test Server', the three connection fields holding the server's name/host/port, the " +
                    "IFAC card with a masked empty passphrase and its 'Show passphrase' action, the network " +
                    "restriction row with 'Any' selected, the mode dropdown showing Full, both switch cards " +
                    "off, and neither the SOCKS fields nor the fixed-MTU field",
            content =
                listOf(
                    "Server",
                    "Test Server",
                    "Interface Name",
                    "Target Host",
                    "test.example.com",
                    "4242",
                    "IFAC (Network Access)",
                    "Network Name",
                    "Passphrase",
                    "Show passphrase",
                    "Active On Network",
                    "Any",
                    "Wi-Fi only",
                    "Cellular only",
                    "Interface Mode",
                    "Full (all features enabled)",
                    "Bootstrap Interface",
                    "Connect via Tor (Orbot)",
                    "KISS Framing (TNC / Modem)",
                    "Do NOT enable for Reticulum TCPServerInterface or Backbone connections",
                ),
            forbidden =
                listOf(
                    "Custom Server",
                    "Hide passphrase",
                    "SOCKS5 Proxy Host",
                    "Fixed MTU (bytes)",
                    "MTU must be between",
                ),
        )
    }

    @Test
    fun everythingExpanded_matchesSemanticsSnapshot() {
        assertState(
            name = "ReviewConfigureStep-everythingExpanded",
            state =
                "every conditional block open at once on a community server: passphrase revealed " +
                    "('hunter2' rendered verbatim, the action now reading 'Hide passphrase'), Wi-Fi-only " +
                    "restriction and gateway mode selected, the bootstrap switch on, the Tor switch on with " +
                    "its empty SOCKS host and port fields, recorded as the placeholder addresses they show, " +
                    "and KISS framing on with the fixed-MTU field holding a valid 500 and its hint text",
            content =
                listOf(
                    "hunter2",
                    "Hide passphrase",
                    "Wi-Fi only",
                    "Gateway (path discovery for others)",
                    "Enables path discovery for other devices on the network.",
                    "SOCKS5 Proxy Host",
                    "127.0.0.1",
                    "SOCKS5 Proxy Port",
                    "9050",
                    "Fixed MTU (bytes)",
                    "500",
                    "Leave blank to let Reticulum pick the link MTU",
                ),
            forbidden =
                listOf(
                    "Show passphrase",
                    "Custom Server",
                    "MTU must be between",
                ),
        )
    }

    @Test
    fun customServerWithInvalidMtu_matchesSemanticsSnapshot() {
        assertState(
            name = "ReviewConfigureStep-customServerWithInvalidMtu",
            state =
                "the guarded corner on the custom-server path: the recap card saying 'Custom Server' " +
                    "instead of a server name, the three fields holding what the user typed, an IFAC " +
                    "network name with a masked passphrase, KISS framing on with a 100-byte MTU rejected " +
                    "so the supporting text carries the range error in place of the hint",
            content =
                listOf(
                    "Custom Server",
                    "My TCP Link",
                    "10.0.0.5",
                    "4243",
                    "lab net",
                    "Show passphrase",
                    "Fixed MTU (bytes)",
                    "100",
                    "MTU must be between 500 and 262144 bytes",
                    "KISS Framing (TNC / Modem)",
                ),
            forbidden =
                listOf(
                    "Hide passphrase",
                    "Leave blank to let Reticulum pick the link MTU",
                    "Test Server",
                ),
        )
    }

    private fun render(state: TcpClientWizardState) {
        val viewModel = RecordingTcpClientWizardViewModel(state)
        composeRule.setContent {
            MaterialTheme {
                viewModel.reviewConfigureStep()
            }
        }
        composeRule.waitForIdle()
    }

    private fun assertState(
        name: String,
        state: String,
        content: List<String>,
        forbidden: List<String>,
    ) {
        render(stateFor(name))
        val tree = composeRule.onRoot().snapshotTree()
        for (needle in content) {
            assertTrue("Semantics tree is missing '$needle':\n$tree", tree.contains(needle))
        }
        for (needle in forbidden) {
            assertTrue("Semantics tree must not contain '$needle':\n$tree", !tree.contains(needle))
        }
        assertSnapshot(name = name, state = state, tree = tree)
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

    /** The state each golden names, kept next to the golden so a drift points at one of them. */
    private fun stateFor(name: String): TcpClientWizardState =
        when (name) {
            "ReviewConfigureStep-communityServerDefaults" -> TcpClientWizardTestFixtures.reviewConfigureState()
            "ReviewConfigureStep-everythingExpanded" -> {
                val opened =
                    TcpClientWizardTestFixtures.reviewConfigureState(
                        kissFraming = true,
                        fixedMtu = "500",
                    )
                opened.copy(
                    networkName = "demo-net",
                    passphrase = "hunter2",
                    passphraseVisible = true,
                    bootstrapOnly = true,
                    interfaceMode = "gateway",
                    socksProxyEnabled = true,
                    networkRestriction = "wifi_only",
                )
            }
            "ReviewConfigureStep-customServerWithInvalidMtu" -> {
                val typed =
                    TcpClientWizardTestFixtures.customModeReviewState(
                        interfaceName = "My TCP Link",
                        targetHost = "10.0.0.5",
                        targetPort = "4243",
                    )
                typed.copy(
                    networkName = "lab net",
                    passphrase = "hunter2",
                    kissFraming = true,
                    fixedMtu = "100",
                )
            }
            else -> error("no fixture mapped for golden '$name'")
        }

    /** Same record switch as the text goldens: `-PrecordTexts` reaches the test JVM as `-DrecordTexts=true`. */
    private fun recordRequested(): Boolean {
        val value = System.getProperty("recordTexts").orEmpty()
        return value.isNotEmpty() && !value.equals("false", ignoreCase = true)
    }

    /** `ui/src/test/resources/semantics`, resolved from either the module or the repo root. */
    private fun snapshotFile(name: String): File = File(semanticsDir(), "$name.txt")

    private fun semanticsDir(): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return it }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics")
    }
}
