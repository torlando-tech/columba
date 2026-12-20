package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.test.withWindowHeightDp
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
 * Layer A for [UsbDeviceActionScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the accessibility tree of the real
 * screen over its plain-data seam (device name, detected firmware, candidate flag, disable
 * progress/result) for every state the USB flow can put it in — three device-identity states
 * and the four dialog windows layered on top of them.
 *
 * The screen takes no ViewModel and reads no ambient capability: everything it renders is a
 * parameter, so each golden is produced by pinning those parameters and nothing else. The
 * confirmation dialog is the one state with no parameter for it — it is opened by the screen's
 * own click, so that golden drives the card through its `OnClick` semantics action rather than
 * a touch injection, which only reaches nodes inside the host viewport
 * (`.scratch/ui-extraction-harness/findings/robolectric-verticalscroll-scroll-execution.md`).
 *
 * Trees come from [snapshotAllWindows] because all four dialogs are separate compose windows:
 * a single-root interaction cannot see their titles, bodies or buttons at all, and those labels
 * are exactly what a `:ui` extraction could silently change.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UsbDeviceActionScreenSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun genericDevice_matchesSemanticsSnapshot() {
        renderScreen()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_usb_title),
            DEVICE_NAME,
            resText(R.string.iface_usb_what_to_do),
            resText(R.string.iface_usb_flash_firmware),
            resText(R.string.iface_usb_configure_rnode),
            resText(R.string.iface_usb_configure_transport),
            resText(R.string.iface_usb_disable_transport),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.iface_usb_update_pyxis),
            resText(R.string.iface_usb_rnode_options),
            resText(R.string.iface_usb_pyxis_detected),
        )
        assertSnapshot(
            "UsbDeviceActionScreen-genericDevice",
            "unnamed-generation USB device: device name, prompt, and all four action cards",
            tree,
        )
    }

    @Test
    fun esp32Candidate_matchesSemanticsSnapshot() {
        renderScreen(isEsp32S3Candidate = true)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            DEVICE_NAME,
            resText(R.string.iface_usb_esp32_connected),
            resText(R.string.iface_usb_update_pyxis),
            resText(R.string.iface_usb_pyxis_existing_desc),
            resText(R.string.iface_usb_rnode_options),
            resText(R.string.iface_usb_flash_firmware),
            resText(R.string.iface_usb_disable_transport),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.iface_usb_pyxis_detected),
            resText(R.string.iface_usb_firmware_version, PYXIS_VERSION),
        )
        assertSnapshot(
            "UsbDeviceActionScreen-esp32Candidate",
            "ESP32-S3 candidate: device name, Pyxis update card above the separated RNode options",
            tree,
        )
    }

    @Test
    fun pyxisDetected_matchesSemanticsSnapshot() {
        renderScreen(pyxisVersion = PYXIS_VERSION)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_usb_pyxis_detected),
            resText(R.string.iface_usb_firmware_version, PYXIS_VERSION),
            resText(R.string.iface_usb_update_pyxis),
            resText(R.string.iface_usb_update_pyxis_desc),
        )
        assertTreeLacksContent(
            tree,
            DEVICE_NAME,
            resText(R.string.iface_usb_rnode_options),
            resText(R.string.iface_usb_flash_firmware),
            resText(R.string.iface_usb_configure_rnode),
            resText(R.string.iface_usb_configure_transport),
            resText(R.string.iface_usb_disable_transport),
        )
        assertSnapshot(
            "UsbDeviceActionScreen-pyxisDetected",
            "detected Pyxis: identity plus the single update card, every other action withheld",
            tree,
        )
    }

    @Test
    fun disableConfirmDialog_matchesSemanticsSnapshot() {
        renderScreen()

        composeRule
            .onNodeWithText(resText(R.string.iface_usb_disable_transport), substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_usb_disable_title),
            resText(R.string.iface_usb_disable_message),
            resText(R.string.iface_usb_disable),
            resText(R.string.cancel),
        )
        assertSnapshot(
            "UsbDeviceActionScreen-disableConfirmDialog",
            "transport-disable confirmation opened from the fourth card",
            tree,
        )
    }

    @Test
    fun disablingProgressDialog_matchesSemanticsSnapshot() {
        // The indeterminate spinner never lets the frame clock settle, so the composition is
        // pumped by hand instead of waiting for idle (same recipe as `NomadNetBrowserScreenHarness`).
        renderScreen(isDisablingTransport = true, settleToIdle = false)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_usb_disabling_title),
            resText(R.string.iface_usb_disabling_progress),
        )
        assertTreeLacksContent(
            tree,
            resText(R.string.iface_usb_disable_title),
            resText(R.string.iface_usb_disabled_title),
            resText(R.string.cancel),
        )
        assertSnapshot(
            "UsbDeviceActionScreen-disablingProgressDialog",
            "in-flight transport disable: blocking progress dialog, no actions",
            tree,
        )
    }

    @Test
    fun disableSuccessDialog_matchesSemanticsSnapshot() {
        renderScreen(disableTransportResult = true)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_usb_disabled_title),
            resText(R.string.iface_usb_disabled_message),
            resText(R.string.iface_ok),
        )
        assertTreeLacksContent(tree, resText(R.string.iface_usb_disable_failed))
        assertSnapshot(
            "UsbDeviceActionScreen-disableSuccessDialog",
            "transport disable succeeded: success title, message and OK",
            tree,
        )
    }

    @Test
    fun disableFailureDialog_matchesSemanticsSnapshot() {
        renderScreen(disableTransportResult = false)

        val tree = composeRule.snapshotAllWindows()
        assertTreeHasContent(
            tree,
            resText(R.string.iface_error),
            resText(R.string.iface_usb_disable_failed),
            resText(R.string.iface_ok),
        )
        assertTreeLacksContent(tree, resText(R.string.iface_usb_disabled_message))
        assertSnapshot(
            "UsbDeviceActionScreen-disableFailureDialog",
            "transport disable failed: the generic Error title with the retry message",
            tree,
        )
    }

    private fun renderScreen(
        pyxisVersion: String? = null,
        isEsp32S3Candidate: Boolean = false,
        isDisablingTransport: Boolean = false,
        disableTransportResult: Boolean? = null,
        settleToIdle: Boolean = true,
    ) {
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(GOLDEN_WINDOW_HEIGHT_DP) {
                    renderBody(pyxisVersion, isEsp32S3Candidate, isDisablingTransport, disableTransportResult)
                }
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        }
    }

    @Composable
    private fun renderBody(
        pyxisVersion: String?,
        isEsp32S3Candidate: Boolean,
        isDisablingTransport: Boolean,
        disableTransportResult: Boolean?,
    ) {
        UsbDeviceActionScreen(
            deviceName = DEVICE_NAME,
            pyxisVersion = pyxisVersion,
            isEsp32S3Candidate = isEsp32S3Candidate,
            onNavigateBack = {},
            onUpdatePyxis = {},
            onFlashFirmware = {},
            onConfigureRNode = {},
            onConfigureTransport = {},
            onDisableTransport = {},
            isDisablingTransport = isDisablingTransport,
            disableTransportResult = disableTransportResult,
        )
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

    /** Resolves `ui/src/test/resources/semantics/<name>.txt`, from the module or the repo root. */
    private fun snapshotFile(name: String): File {
        val cwd = File("").absoluteFile
        listOf("src/test/resources/semantics", "ui/src/test/resources/semantics")
            .map { File(cwd, it) }
            .firstOrNull { it.isDirectory }
            ?.let { return File(it, "$name.txt") }
        var dir = cwd
        while (!File(dir, "settings.gradle.kts").exists() && dir.parentFile != null) {
            dir = dir.parentFile
        }
        return File(dir, "ui/src/test/resources/semantics/$name.txt")
    }

    companion object {
        /** A device label no other string on this screen contains or is contained by. */
        private const val DEVICE_NAME = "USB Serial Device"

        private const val PYXIS_VERSION = "0.2.2-157-g9d5cc32"

        /** Tall enough that the whole column composes, so the golden is not a viewport prefix. */
        private const val GOLDEN_WINDOW_HEIGHT_DP = 1600
    }
}
