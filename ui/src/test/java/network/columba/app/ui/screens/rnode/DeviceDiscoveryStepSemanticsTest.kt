package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.BluetoothType
import network.columba.app.data.model.DiscoveredRNode
import network.columba.app.rns.host.ble.util.BlePermissionManager
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeConnectionType
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.After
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
 * Layer A of the UI extraction harness for [DeviceDiscoveryStep]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the accessibility tree of the RNode wizard's
 * first step - the transport choice and the discovery surface under it - as committed text.
 *
 * `DeviceDiscoveryStepTest` (36 tests) walks what happens when a card is clicked, what the TCP
 * validation states show, and what pairing-repair replaces - all assertions about individual nodes.
 * It never pins the tree, and it never renders the one branch this step owns rather than delegates:
 * entering Bluetooth mode without the runtime permissions raises a disclosure sheet over the page
 * instead of scanning. An extraction that drops the "Connection Method" label, swaps the transport
 * chips for a spinner, or starts scanning while the user has not yet been told why Bluetooth and
 * location are wanted keeps every existing assertion green - they set the state directly and click
 * inside a branch - while the user either loses the way to switch transport or gets a system prompt
 * with no explanation.
 *
 * The goldens are the states the issue names: TCP form, Bluetooth with nothing found yet, Bluetooth
 * with devices found, USB, and the permission disclosure summoned from the Bluetooth branch.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceDiscoveryStepSemanticsTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @After
    fun unmockPermissions() {
        unmockkObject(BlePermissionManager)
    }

    @Test
    fun deviceDiscoveryStep_tcpTransport_recordsTransportChoiceAndForm() {
        render(RNodeWizardState(connectionType = RNodeConnectionType.TCP_WIFI))

        val tree = stepTree()
        assertSemanticsSnapshot(
            name = "DeviceDiscoveryStep-tcp",
            state = "WiFi/TCP transport selected, host field still empty",
            tree = tree,
        )

        for (label in TRANSPORT_LABELS + TCP_LABELS) {
            assertTrue("tcp step text missing from the accessibility tree: $label\n$tree", hasTextElement(tree, label))
        }
    }

    @Test
    fun deviceDiscoveryStep_bluetoothWithoutDevices_recordsScanningState() {
        grantBluetoothPermissions()
        render(
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                isScanning = true,
                discoveredDevices = emptyList(),
            ),
            granted = true,
        )

        val tree = stepTree()
        assertSemanticsSnapshot(
            name = "DeviceDiscoveryStep-bluetoothEmpty",
            state = "Bluetooth transport, permissions held, scan running, nothing found yet",
            tree = tree,
        )

        for (label in TRANSPORT_LABELS + listOf(SCANNING_BLUETOOTH)) {
            assertTrue(
                "bluetooth scan state missing from the accessibility tree: $label\n$tree",
                hasTextElement(tree, label),
            )
        }
    }

    @Test
    fun deviceDiscoveryStep_bluetoothWithDevices_recordsDeviceRows() {
        grantBluetoothPermissions()
        render(
            RNodeWizardState(
                connectionType = RNodeConnectionType.BLUETOOTH,
                discoveredDevices = listOf(UNPAIRED_DEVICE, PAIRED_DEVICE),
            ),
            granted = true,
        )

        val tree = stepTree()
        assertSemanticsSnapshot(
            name = "DeviceDiscoveryStep-bluetoothPopulated",
            state = "Bluetooth transport, one unpaired and one already paired device found",
            tree = tree,
        )

        for (label in listOf(UNPAIRED_DEVICE.name!!, PAIRED_DEVICE.name!!)) {
            assertTrue("discovered device missing from the accessibility tree: $label\n$tree", hasTextElement(tree, label))
        }
    }

    @Test
    fun deviceDiscoveryStep_usbTransport_recordsUsbSurface() {
        render(RNodeWizardState(connectionType = RNodeConnectionType.USB_SERIAL))

        val tree = stepTree()
        assertSemanticsSnapshot(
            name = "DeviceDiscoveryStep-usb",
            state = "USB transport selected, no serial device present",
            tree = tree,
        )

        for (label in TRANSPORT_LABELS + listOf(USB_DESCRIPTION)) {
            assertTrue("usb step text missing from the accessibility tree: $label\n$tree", hasTextElement(tree, label))
        }
    }

    @Test
    fun deviceDiscoveryStep_bluetoothWithoutPermissions_recordsDisclosure() {
        denyBluetoothPermissions()
        render(RNodeWizardState(connectionType = RNodeConnectionType.BLUETOOTH))

        // The disclosure is its own window, so a single-root snapshot cannot reach it.
        val tree = composeTestRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "DeviceDiscoveryStep-bluetoothPermissionSheet",
            state = "Bluetooth transport entered without the runtime permissions, disclosure open",
            tree = tree,
        )

        for (label in DISCLOSURE_LABELS) {
            assertTrue(
                "permission disclosure missing from the accessibility tree: $label\n$tree",
                hasTextElement(tree, label),
            )
        }
    }

    // ========== Helpers ==========

    private fun render(
        state: RNodeWizardState,
        granted: Boolean = false,
    ) {
        val viewModel = mockk<RNodeWizardActions>()
        every { viewModel.blePermissionsGranted() } returns granted
        lastRenderedState = state
        every { viewModel.startDeviceScan() } just Runs
        composeTestRule.setContent { DeviceDiscoveryStep(state = lastRenderedState, actions = viewModel) }
        composeTestRule.waitForIdle()
    }

    private fun grantBluetoothPermissions() {
        mockkObject(BlePermissionManager)
        every { BlePermissionManager.hasAllPermissions(any()) } returns true
    }

    private fun denyBluetoothPermissions() {
        mockkObject(BlePermissionManager)
        every { BlePermissionManager.hasAllPermissions(any()) } returns false
    }

    /** The merged tree - what a screen reader actually walks. */
    private fun stepTree(): String = composeTestRule.onRoot().snapshotTree()

    /**
     * Whether [label] is some node's own text. `printToString` renders a node's
     * `SemanticsProperties.Text` list as `Text = '[first, second]'`, so a component's own label is
     * the list's first element: either the whole list (`'[USB]'`) or its opening element.
     */
    private fun hasTextElement(
        tree: String,
        label: String,
    ): Boolean = tree.contains("Text = '[$label]'") || tree.contains("Text = '[$label,")

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (!File(dir, "settings.gradle.kts").exists()) {
            dir = requireNotNull(dir.parentFile) { "no Gradle root above ${dir.path}" }
        }
        return File(dir, "ui/src/test/resources/semantics")
    }

    private companion object {
        val UNPAIRED_DEVICE =
            DiscoveredRNode(
                name = "RNode 1234",
                address = "AA:BB:CC:DD:EE:FF",
                type = BluetoothType.BLE,
                rssi = -65,
                isPaired = false,
            )

        val PAIRED_DEVICE =
            DiscoveredRNode(
                name = "RNode 5678",
                address = "11:22:33:44:55:66",
                type = BluetoothType.BLE,
                rssi = -70,
                isPaired = true,
            )

        /** The way to reach any other transport: without these the step is a dead end. */
        val TRANSPORT_LABELS = listOf("Connection Method", "Bluetooth", "WiFi / TCP", "USB")

        val TCP_LABELS =
            listOf(
                "Connect to an RNode device over WiFi/TCP (port 7633).",
                "IP Address or Hostname",
                "Test Connection",
            )

        const val SCANNING_BLUETOOTH = "Scanning for RNode devices..."

        const val USB_DESCRIPTION =
            "Connect RNode via USB cable. Supports FTDI, CP210x, CH340, and CDC-ACM devices."

        /** What the user is told before the system prompt, and how to answer it. */
        val DISCLOSURE_LABELS = listOf("Bluetooth Permissions Required", "Grant Permissions", "Not Now")
    }
}
