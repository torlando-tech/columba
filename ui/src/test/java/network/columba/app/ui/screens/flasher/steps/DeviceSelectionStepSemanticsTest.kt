package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.test.withWindowHeightDp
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
 * Layer A for [DeviceSelectionStep]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the real
 * step over every state its parameters can produce — two USB candidates with the first selected
 * (one tree that therefore carries both card colours, the `Selected` marker, the manufacturer row
 * and the `Unknown Device` fallback for the candidate with no product name), the empty-and-idle
 * state, the refreshing state (whose spinner replaces the refresh icon and which must not claim
 * "No USB devices found" while the scan is still running), a permission-denied banner above a
 * populated list, and the waiting-for-permission card above the same list.
 *
 * The step takes no ViewModel and reads no ambient capability: everything it renders is a
 * parameter, so each golden is produced by pinning those parameters and nothing else. The trees
 * are taken inside a tall fixed frame (plan §2.1 note 4) so the recorded list is the whole list —
 * with the host's short viewport a `LazyColumn` composes only its visible prefix, and a golden of
 * that prefix would let a row below the fold change unnoticed.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `ui/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceSelectionStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun twoDevicesWithOneSelected_matchesSemanticsSnapshot() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = TBEAM)
        assertState(
            name = "DeviceSelectionStep-twoDevicesOneSelected",
            state =
                "two connected USB candidates, the first selected: the 'Select USB Device' heading " +
                    "with its connect hint and the refresh action, a selected card naming the " +
                    "product, its VID/PID pair and its manufacturer plus the 'Selected' marker, and " +
                    "an unselected card whose null product name falls back to 'Unknown Device' and " +
                    "which has no manufacturer row and no marker",
            content =
                listOf(
                    resText(R.string.flasher_title_select_usb_device),
                    resText(R.string.flasher_connect_usb_hint),
                    resText(R.string.flasher_cd_refresh_devices),
                    TBEAM.productName!!,
                    resText(R.string.flasher_device_vid_pid, "0x239F", "0x6F02"),
                    TBEAM.manufacturerName!!,
                    resText(R.string.flasher_cd_selected),
                    resText(R.string.flasher_unknown_device),
                    resText(R.string.flasher_device_vid_pid, "0x1A86", "0x7523"),
                ),
            forbidden =
                listOf(
                    resText(R.string.flasher_no_usb_devices),
                    resText(R.string.flasher_no_usb_devices_hint),
                    resText(R.string.flasher_waiting_usb_permission),
                    resText(R.string.flasher_usb_permission_denied),
                ),
        )
    }

    @Test
    fun emptyAndIdle_matchesSemanticsSnapshot() {
        render(devices = emptyList(), selectedDevice = null)
        assertState(
            name = "DeviceSelectionStep-emptyAndIdle",
            state =
                "no devices and no scan running: the heading and refresh action remain, and the " +
                    "list is replaced by the empty state — its 'No USB devices found' line and the " +
                    "connect-and-refresh hint — with no device row and no selected marker anywhere",
            content =
                listOf(
                    resText(R.string.flasher_title_select_usb_device),
                    resText(R.string.flasher_connect_usb_hint),
                    resText(R.string.flasher_cd_refresh_devices),
                    resText(R.string.flasher_no_usb_devices),
                    resText(R.string.flasher_no_usb_devices_hint),
                ),
            forbidden =
                listOf(
                    TBEAM.productName!!,
                    resText(R.string.flasher_unknown_device),
                    resText(R.string.flasher_cd_selected),
                    resText(R.string.flasher_waiting_usb_permission),
                    resText(R.string.flasher_usb_permission_denied),
                ),
        )
    }

    @Test
    fun refreshing_matchesSemanticsSnapshot() {
        render(devices = emptyList(), selectedDevice = null, isRefreshing = true)
        assertState(
            name = "DeviceSelectionStep-refreshing",
            state =
                "a scan in progress over an empty list: the refresh action is still present but its " +
                    "icon has been replaced by an indeterminate progress bar, and the empty state is " +
                    "suppressed — an unfinished scan has not established that nothing is connected",
            content =
                listOf(
                    resText(R.string.flasher_title_select_usb_device),
                    resText(R.string.flasher_connect_usb_hint),
                ),
            forbidden =
                listOf(
                    resText(R.string.flasher_no_usb_devices),
                    resText(R.string.flasher_no_usb_devices_hint),
                    resText(R.string.flasher_cd_refresh_devices),
                    TBEAM.productName!!,
                ),
        )
    }

    @Test
    fun permissionErrorAboveDeviceList_matchesSemanticsSnapshot() {
        render(
            devices = listOf(TBEAM),
            selectedDevice = TBEAM,
            permissionError = UiMessage.Text(R.string.flasher_usb_permission_denied),
        )
        assertState(
            name = "DeviceSelectionStep-permissionError",
            state =
                "a rejected USB permission request above one selected device: the localized denial " +
                    "text renders in its own card between the header and the list, and the selected " +
                    "device row is still listed below it",
            content =
                listOf(
                    resText(R.string.flasher_title_select_usb_device),
                    resText(R.string.flasher_usb_permission_denied),
                    TBEAM.productName!!,
                    resText(R.string.flasher_cd_selected),
                ),
            forbidden =
                listOf(
                    resText(R.string.flasher_waiting_usb_permission),
                    resText(R.string.flasher_no_usb_devices),
                    resText(R.string.flasher_device_vid_pid, "0x1A86", "0x7523"),
                ),
        )
    }

    @Test
    fun permissionPending_matchesSemanticsSnapshot() {
        render(devices = listOf(TBEAM), selectedDevice = null, permissionPending = true)
        assertState(
            name = "DeviceSelectionStep-permissionPending",
            state =
                "a permission request the user has not answered yet, over one unselected device: " +
                    "the 'Waiting for USB permission...' card sits between the header and the list, " +
                    "the device row shows no selected marker, and no denial text is rendered",
            content =
                listOf(
                    resText(R.string.flasher_title_select_usb_device),
                    resText(R.string.flasher_waiting_usb_permission),
                    TBEAM.productName!!,
                ),
            forbidden =
                listOf(
                    resText(R.string.flasher_usb_permission_denied),
                    resText(R.string.flasher_cd_selected),
                    resText(R.string.flasher_no_usb_devices),
                ),
        )
    }

    private fun render(
        devices: List<UsbDeviceInfo>,
        selectedDevice: UsbDeviceInfo?,
        isRefreshing: Boolean = false,
        permissionPending: Boolean = false,
        permissionError: UiMessage? = null,
    ) {
        // An indeterminate progress bar animates forever, so the refreshing state is composed with
        // the clock parked and pumped by hand rather than with waitForIdle (plan §2.1 note 5).
        if (isRefreshing) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    DeviceSelectionStep(
                        devices = devices,
                        selectedDevice = selectedDevice,
                        isRefreshing = isRefreshing,
                        permissionPending = permissionPending,
                        permissionError = permissionError,
                        onDeviceSelected = {},
                        onRefresh = {},
                    )
                }
            }
        }
        if (isRefreshing) {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        } else {
            composeRule.waitForIdle()
        }
    }

    private fun assertState(
        name: String,
        state: String,
        content: List<String>,
        forbidden: List<String>,
    ) {
        val tree = composeRule.onRoot().snapshotTree()
        val missing = content.filterNot { tree.contains(it) }
        assertTrue(
            "Semantics tree is missing $missing (the wrong root was captured, or the list did not " +
                "compose its rows):\n$tree",
            missing.isEmpty(),
        )
        val present = forbidden.filter { tree.contains(it) }
        assertTrue(
            "Semantics tree must not contain $present:\n$tree",
            present.isEmpty(),
        )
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
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    companion object {
        /** A candidate the OS fully described: product name and manufacturer both present. */
        private val TBEAM =
            UsbDeviceInfo(
                deviceId = 7,
                vendorId = 0x239F,
                productId = 0x6F02,
                deviceName = "/dev/ttyUSB0",
                manufacturerName = "LilyGO",
                productName = "T-Beam Supreme",
                serialNumber = "A1B2C3D4",
                driverType = "CP210x",
            )

        /** A bare CH340 dongle: neither product name nor manufacturer resolvable. */
        private val GENERIC =
            UsbDeviceInfo(
                deviceId = 9,
                vendorId = 0x1A86,
                productId = 0x7523,
                deviceName = "/dev/ttyUSB1",
                manufacturerName = null,
                productName = null,
                serialNumber = null,
                driverType = "CH340",
            )

        /** Tall enough that the whole list composes, so the golden is not a viewport prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
