package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.R
import network.columba.app.data.model.BluetoothType
import network.columba.app.data.model.FrequencyRegion
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.RNodeWizardViewModel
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
 * Layer A for [ReviewConfigStep] (`.scratch/ui-extraction-harness/plan-harness.md` §2):
 * the merged accessibility tree with a ViewModel seam pinned to the three key
 * states the issue calls out — the USB summary ("USB Device" header instead of
 * the Bluetooth/TCP ones), the Bluetooth summary with the advanced section
 * expanded over non-TCP (the TCP-only hint for the network restriction
 * selector, the radio/airtime groups, the framebuffer toggle), and the
 * validation display (`nameError` on the interface-name field plus
 * `frequencyError` on the frequency field).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with
 * `-PrecordTexts` to rewrite the files under `app/src/test/resources/semantics/`
 * instead of asserting against them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReviewConfigStepSemanticsTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    companion object {
        val US =
            FrequencyRegion(
                id = "us_915",
                name = "US / Americas (915 MHz)",
                frequencyStart = 902_000_000,
                frequencyEnd = 928_000_000,
                maxTxPower = 30,
                defaultTxPower = 17,
                dutyCycle = 100,
                descriptionRes = R.string.region_desc_us_915,
            )
        const val DEVICE_NAME = "CP210x USB serial"
    }

    @Test
    fun usbSummary_matchesSemanticsSnapshot() {
        render(
            RNodeWizardState(
                connectionType = RNodeConnectionType.USB_SERIAL,
                selectedFrequencyRegion = US,
            ),
            isUsb = true,
        )
        val tree = rootTree()
        assertSnapshot(
            name = "ReviewConfigStep-usbSummary",
            state = "USB_SERIAL connection: USB Device header, region/modem/slot summary cards for the US region (no duty warning at 100% duty)",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "USB Device",
            DEVICE_NAME,
            "Frequency Region",
            "US / Americas (915 MHz)",
            "Modem Preset",
            "Long Fast",
            "Frequency Slot",
        )
    }

    @Test
    fun bluetoothAdvancedExpanded_matchesSemanticsSnapshot() {
        render(
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                showAdvancedSettings = true,
                networkName = "columba",
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "ReviewConfigStep-bluetoothAdvancedExpanded",
            state =
                "Bluetooth connection, advanced settings expanded: radio settings fields, " +
                    "airtime limits, the TCP-only hint under the network restriction selector " +
                    "(not TCP), IFAC card with the network name, framebuffer toggle on",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Device",
            "TCP-only field — does not apply to Bluetooth or USB connections.",
            "Radio Settings",
            "Airtime Limits",
            "columba",
            "Display Logo on RNode",
        )
    }

    @Test
    fun validationErrors_matchesSemanticsSnapshot() {
        render(
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                showAdvancedSettings = true,
                nameError = UiMessage.Raw("Interface name required"),
                frequencyError = UiMessage.Raw("Must be 902-928 MHz"),
            ),
        )
        val tree = rootTree()
        assertSnapshot(
            name = "ReviewConfigStep-validationErrors",
            state =
                "validation display: nameError supporting text on the interface-name field, " +
                    "frequencyError supporting text on the frequency field " +
                    "(both replacing the normal hint text)",
            tree = tree,
        )
        assertTreeHasContent(
            tree,
            "Interface name required",
            "Must be 902-928 MHz",
            "Interface Name",
        )
    }

    private fun render(
        state: RNodeWizardState,
        isUsb: Boolean = false,
    ) {
        val viewModel = mockk<RNodeWizardViewModel>()
        lastRenderedState = state
        every { viewModel.isTcpMode() } returns false
        every { viewModel.isUsbMode() } returns isUsb
        every { viewModel.getEffectiveDeviceName() } returns UiMessage.Raw(DEVICE_NAME)
        every { viewModel.getEffectiveBluetoothType() } returns
            if (state.connectionType == RNodeConnectionType.BLUETOOTH) BluetoothType.BLE else null
        every { viewModel.getConnectionTypeString() } returns
            UiMessage.Text(
                when (state.connectionType) {
                    RNodeConnectionType.TCP_WIFI -> R.string.rnode_wizard_conn_tcp
                    RNodeConnectionType.USB_SERIAL -> R.string.rnode_wizard_conn_usb
                    else -> R.string.rnode_wizard_conn_bt_le
                },
            )
        every { viewModel.getRegionLimits() } returns null
        every { viewModel.getFrequencyForSlot(any()) } returns 914_875_000
        composeRule.setContent {
            ReviewConfigStep(state = lastRenderedState, actions = viewModel)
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
