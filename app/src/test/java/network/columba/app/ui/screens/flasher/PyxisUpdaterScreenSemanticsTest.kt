package network.columba.app.ui.screens.flasher

import android.app.Application
import android.net.Uri
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.viewmodel.PyxisUpdaterUiState
import network.columba.app.R
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.PyxisUpdaterViewModel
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
 * Layer A for [PyxisUpdaterScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree of the real
 * screen over its state seam — [PyxisUpdaterViewModel] is the only input besides the navigation
 * callback, so every golden is produced by pinning one [PyxisUpdaterUiState] and nothing else.
 * The native USB/serial machinery (`RNodeFlasher`, `KotlinUSBBridge`) lives behind that seam and
 * never enters the composition, which is why this screen is harnessable on the JVM at all.
 *
 * Ten goldens, one per branch the screen can render: the three mutually exclusive
 * `PackageSection` branches (prompt / verifying spinner / validated package), the package
 * rejection line layered on top of them, the empty-vs-populated `DeviceSection` with its
 * permission-pending and permission-denied lines, the in-flight flash card, the installed card,
 * and the two dialogs (install confirmation, which only the screen's own click opens, and the
 * flash-failure dialog).
 *
 * The screen's meaning is almost entirely text a screen reader walks — the progress line carries
 * the percentage, the picker button relabels itself between "Choose package" and "Choose another
 * package", the device row is the only place VID/PID/driver appear — so a snapshot, not a
 * presence assertion, is what pins it. Trees come from [snapshotAllWindows] because the two
 * dialogs are separate compose windows a single-root interaction cannot see.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts` to
 * rewrite the files under `app/src/test/resources/semantics/` instead of asserting. Compare runs
 * must omit the flag entirely (finding: `-PrecordTexts=false` still records).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PyxisUpdaterScreenSemanticsTest {
    private var lastRenderedState = PyxisUpdaterUiState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun nothingSelected_matchesSemanticsSnapshot() {
        renderScreen(PyxisUpdaterUiState())

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_title),
            resText(R.string.pyxis_update_package_title),
            resText(R.string.pyxis_update_package_prompt),
            resText(R.string.pyxis_update_package_choose),
            resText(R.string.pyxis_update_verify_title),
            resText(R.string.pyxis_update_usb_device_title),
            resText(R.string.pyxis_update_usb_refresh),
            resText(R.string.pyxis_update_usb_connect_prompt),
            resText(R.string.pyxis_update_flash_usb),
            resText(R.string.pyxis_update_usb_description),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.pyxis_update_package_verifying),
            resText(R.string.pyxis_update_package_choose_another),
            resText(R.string.pyxis_update_usb_permission_waiting),
            resText(R.string.pyxis_update_installing),
            resText(R.string.pyxis_update_installed),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-nothingSelected",
            "no package, no USB device: package prompt, trust warning, connect prompt, footer",
            tree,
        )
    }

    @Test
    fun packageValidatedWithDevices_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK, RP2040),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageName = PACKAGE_NAME,
                packageVersion = PACKAGE_VERSION,
                firmwareSize = FIRMWARE_SIZE_BYTES,
            ),
            canFlash = true,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            PACKAGE_NAME,
            resText(R.string.pyxis_update_package_version, PACKAGE_VERSION),
            resText(R.string.pyxis_update_package_application_size, FIRMWARE_SIZE_MIB),
            resText(R.string.pyxis_update_package_target),
            resText(R.string.pyxis_update_package_choose_another),
            TDECK.productName!!,
            RP2040.productName!!,
            resText(R.string.pyxis_update_usb_device_details, TDECK.vendorId, TDECK.productId, TDECK.driverType),
            resText(R.string.pyxis_update_usb_device_details, RP2040.vendorId, RP2040.productId, RP2040.driverType),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.pyxis_update_package_prompt),
            resText(R.string.pyxis_update_package_choose),
            resText(R.string.pyxis_update_usb_connect_prompt),
            resText(R.string.pyxis_update_usb_permission_denied),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-packageValidatedWithDevices",
            "validated package plus two enumerated USB devices, the first selected: name, version, " +
                "application size, target line, per-device VID/PID/driver rows",
            tree,
        )
    }

    @Test
    fun packageVerifying_matchesSemanticsSnapshot() {
        // The indeterminate CircularProgressIndicator never lets the frame clock settle, so the
        // composition is pumped by hand instead of waiting for idle.
        renderScreen(
            PyxisUpdaterUiState(
                packageUri = PACKAGE_URI,
                packageName = PACKAGE_NAME,
                isLoadingPackage = true,
            ),
            settleToIdle = false,
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_package_verifying),
            resText(R.string.pyxis_update_package_choose),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.pyxis_update_package_version, PACKAGE_VERSION),
            resText(R.string.pyxis_update_package_target),
            resText(R.string.pyxis_update_package_prompt),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-packageVerifying",
            "package parse in flight: spinner plus verifying label, no version or target lines yet",
            tree,
        )
    }

    @Test
    fun packageRejected_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                packageUri = PACKAGE_URI,
                packageName = PACKAGE_NAME,
                packageError = REJECTED_PACKAGE_ERROR,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            REJECTED_PACKAGE_ERROR,
            resText(R.string.pyxis_update_package_prompt),
            resText(R.string.pyxis_update_package_choose),
        )
        assertTreeLacksContent(
            tree,
            PACKAGE_NAME,
            resText(R.string.pyxis_update_package_version, PACKAGE_VERSION),
            resText(R.string.pyxis_update_package_verifying),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-packageRejected",
            "validation failure: the rejected file is never named — the prompt returns with the " +
                "localized validation error above the picker, no version line",
            tree,
        )
    }

    @Test
    fun permissionDenied_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                permissionError = resText(R.string.pyxis_update_usb_permission_denied),
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(tree, TDECK.productName!!, resText(R.string.pyxis_update_usb_permission_denied))
        assertTreeLacksContent(tree, resText(R.string.pyxis_update_usb_permission_waiting))
        assertSnapshot(
            "PyxisUpdaterScreen-permissionDenied",
            "one device selected after USB permission was refused: the denial line under the row, " +
                "no waiting label",
            tree,
        )
    }

    @Test
    fun permissionWaiting_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                permissionPending = true,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            TDECK.productName!!,
            resText(R.string.pyxis_update_usb_permission_waiting),
        )
        assertTreeLacksContent(tree, resText(R.string.pyxis_update_usb_permission_denied))
        assertSnapshot(
            "PyxisUpdaterScreen-permissionWaiting",
            "device selected with the USB permission prompt still outstanding: the waiting label " +
                "under the row, no denial line",
            tree,
        )
    }

    @Test
    fun flashing_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageVersion = PACKAGE_VERSION,
                firmwareSize = FIRMWARE_SIZE_BYTES,
                isFlashing = true,
                flashProgress = 40,
                flashMessage = FlashText.Raw(FLASH_STAGE),
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_installing),
            resText(R.string.pyxis_update_progress, 40, FLASH_STAGE),
            resText(R.string.pyxis_update_keep_connected),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.pyxis_update_installed),
            resText(R.string.pyxis_update_usb_permission_waiting),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-flashing",
            "flash in flight at 40%: progress card with the determinate bar, percent plus stage " +
                "line, keep-connected warning",
            tree,
        )
    }

    @Test
    fun flashSucceeded_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageVersion = PACKAGE_VERSION,
                firmwareSize = FIRMWARE_SIZE_BYTES,
                flashProgress = 100,
                flashMessage = FlashText.Resource(R.string.pyxis_update_status_installed),
                flashSucceeded = true,
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_installed),
            resText(R.string.pyxis_update_installed_body),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.pyxis_update_installing),
            resText(R.string.pyxis_update_keep_connected),
        )
        assertSnapshot(
            "PyxisUpdaterScreen-flashSucceeded",
            "flash finished: primary-container card naming the reboot and what was preserved",
            tree,
        )
    }

    @Test
    fun installConfirmation_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageVersion = PACKAGE_VERSION,
                firmwareSize = FIRMWARE_SIZE_BYTES,
            ),
            canFlash = true,
        )

        // The dialog is opened by the screen's own state, and at this frame height the button sits
        // outside the host viewport, so the click goes in as the node's OnClick semantics action
        // rather than a touch injection (finding:
        // robolectric-verticalscroll-scroll-execution.md).
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_flash_usb), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_confirm_title),
            resText(R.string.pyxis_update_confirm_body),
            resText(R.string.pyxis_update_install),
            resText(R.string.pyxis_update_cancel),
        )
        assertTreeLacksContent(tree, resText(R.string.pyxis_update_failed_title))
        assertSnapshot(
            "PyxisUpdaterScreen-installConfirmation",
            "install confirmation opened from an enabled flash button: trust caveat, Install and Cancel",
            tree,
        )
    }

    @Test
    fun flashFailure_matchesSemanticsSnapshot() {
        renderScreen(
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageVersion = PACKAGE_VERSION,
                isFlashing = false,
                flashError = FlashText.Raw(FLASH_FAILURE),
            ),
        )

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.pyxis_update_failed_title),
            FLASH_FAILURE,
            resText(R.string.pyxis_update_ok),
            resText(R.string.pyxis_update_copy_error),
        )
        assertTreeLacksContent(tree, resText(R.string.pyxis_update_confirm_title))
        assertSnapshot(
            "PyxisUpdaterScreen-flashFailure",
            "flash failed: failure dialog carrying the raw stage message, OK and Copy error",
            tree,
        )
    }

    private fun renderScreen(
        state: PyxisUpdaterUiState,
        canFlash: Boolean = false,
        settleToIdle: Boolean = true,
    ) {
        val viewModel =
            mockk<PyxisUpdaterViewModel>().apply {
                lastRenderedState = state
                every { this@apply.canFlash() } returns canFlash
            }
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    PyxisUpdaterScreen(
                        onNavigateBack = {},
                        state = lastRenderedState,
                    actions = viewModel,
                    )
                }
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        }
    }

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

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

    /** The counterpart: a state that renders nothing it must not render. */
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

    private companion object {
        /** Tall enough that the whole scrolling column composes, so a golden is not a viewport prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600

        private val PACKAGE_URI: Uri = Uri.parse("content://downloads/pyxis-1.2.0.pyxis.zip")
        private const val PACKAGE_NAME = "pyxis-1.2.0.pyxis.zip"
        private const val PACKAGE_VERSION = "1.2.0"

        /** 1.5 MiB: the rendered size line is `Application: 1.50 MiB`. */
        private const val FIRMWARE_SIZE_BYTES = 1_572_864
        private const val FIRMWARE_SIZE_MIB = 1.5

        private const val REJECTED_PACKAGE_ERROR = "Package could not be verified: bad manifest hash"
        private const val FLASH_STAGE = "Erasing application slot"
        private const val FLASH_FAILURE = "Flash failed while writing the application slot"

        private val TDECK =
            UsbDeviceInfo(
                deviceId = 7,
                vendorId = 0x1A86,
                productId = 0x7523,
                deviceName = "/dev/bus/usb/001/002",
                manufacturerName = "WCH",
                productName = "OTG-Serial-Adapter",
                serialNumber = "2007111810",
                driverType = "CH340",
            )

        private val RP2040 =
            UsbDeviceInfo(
                deviceId = 9,
                vendorId = 0x2E8A,
                productId = 0x000A,
                deviceName = "/dev/bus/usb/001/003",
                manufacturerName = "Raspberry Pi",
                productName = "RP2040-Test",
                serialNumber = null,
                driverType = "CDC-ACM",
            )
    }
}
