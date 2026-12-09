package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.flasher.RNodeMcu
import network.columba.app.rns.host.flasher.RNodePlatform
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
 * Layer A for [DeviceDetectionStep]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the real
 * step over the whole detection lifecycle as the flasher's state machine can deliver it — detecting
 * with the handshake line it is showing, a fully identified device (every optional row present),
 * the same handshake on a device it could only partly identify (no firmware string, no serial, a
 * model code `FrequencyBand.fromModelCode` cannot place, so three optional rows absent), a device
 * found but not classifiable (board `UNKNOWN`, which routes to the manual-selection branch), a
 * detection failure, and the blank instant where the step is on screen but the handshake has
 * neither started nor produced anything.
 *
 * The step composes no dialogs, sheets or popups, so the single-root [snapshotTree] covers it, and
 * no branch of it is a scrolling list, so the recorded tree is the whole step in every state — no
 * tall-frame wrapper needed (plan §2.1 note 4).
 *
 * Two things these goldens pin beyond the labels, because they are the step's real contract with
 * the flasher rather than incidental layout: which rows disappear when the device reports less
 * (`Firmware` / `Frequency Band` / `Serial` are conditional, `Board` / `Platform` / `MCU` /
 * `Status` are not), and the fact that the `UNKNOWN`-board branch prints `Not Provisioned`
 * unconditionally — the golden for that state is recorded from a device whose `isProvisioned` is
 * true, so the discrepancy is captured rather than smoothed over (see
 * `.scratch/ui-extraction-harness/findings/device-detection-step-unknown-board-status-is-hardcoded.md`).
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DeviceDetectionStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun detecting_matchesSemanticsSnapshot() {
        render(isDetecting = true, detectionMessage = HANDSHAKE_MESSAGE)
        assertState(
            name = "DeviceDetectionStep-detecting",
            state =
                "the handshake running: the step title and subtitle, then only the progress spinner " +
                    "and the current handshake line — no result card and no way out yet",
            content = listOf("Device Detection", "Identifying your RNode device", HANDSHAKE_MESSAGE),
            forbidden = listOf("Device Detected", "Detection Failed", "Continue with Manual Selection"),
        )
    }

    @Test
    fun knownBoard_matchesSemanticsSnapshot() {
        render(detectedInfo = PROVISIONED_T_BEAM_SUPREME)
        assertState(
            name = "DeviceDetectionStep-knownBoard",
            state =
                "a device the handshake fully identified: the detected card naming the board, then a " +
                    "device-information card with all six rows — Board, Platform, MCU, Firmware " +
                    "prefixed 'v', Frequency Band derived from the model code, Serial prefixed '#', " +
                    "and Status 'Provisioned'; no action, because a known board needs none",
            content =
                listOf(
                    "Device Detected",
                    "LilyGO T-Beam Supreme",
                    "Device Information",
                    "Board",
                    "Platform",
                    "ESP32",
                    "MCU",
                    "Firmware",
                    "v1.8.5",
                    "Frequency Band",
                    "433 MHz",
                    "Serial",
                    "#1234",
                    "Status",
                    "Provisioned",
                ),
            forbidden = listOf("Continue with Manual Selection", "Board type unknown", "Detection Failed"),
        )
    }

    @Test
    fun partlyIdentifiedKnownBoard_matchesSemanticsSnapshot() {
        render(detectedInfo = HELTEC_WITHOUT_OPTIONAL_FIELDS)
        assertState(
            name = "DeviceDetectionStep-partlyIdentifiedKnownBoard",
            state =
                "a known board whose extra fields the handshake could not read: the card still names " +
                    "the board and platform, but the Firmware row (no version string), the Frequency " +
                    "Band row (model code maps to UNKNOWN) and the Serial row (no serial) are all " +
                    "absent, and Status reads 'Not Provisioned'",
            content =
                listOf(
                    "Device Detected",
                    "Heltec LoRa32 v3",
                    "Device Information",
                    "Board",
                    "Platform",
                    "MCU",
                    "Status",
                    "Not Provisioned",
                ),
            forbidden = listOf("Firmware", "Frequency Band", "Serial", "Continue with Manual Selection"),
        )
    }

    @Test
    fun unknownBoard_matchesSemanticsSnapshot() {
        render(detectedInfo = PROVISIONED_T_BEAM_SUPREME.copy(board = RNodeBoard.UNKNOWN))
        assertState(
            name = "DeviceDetectionStep-unknownBoard",
            state =
                "a device found on the port but not classifiable (board UNKNOWN): the warning card " +
                    "'Device Detected' plus the EEPROM hint, a device-information card with Platform, " +
                    "MCU, Firmware and Status only (no Board row at all, and Status hardcoded to " +
                    "'Not Provisioned' although this device reports itself provisioned), then the " +
                    "manual-selection card whose button is the step's only action",
            content =
                listOf(
                    "Device Detected",
                    "Board type unknown (EEPROM may be wiped)",
                    "Device Information",
                    "Platform",
                    "MCU",
                    "Status",
                    "Not Provisioned",
                    "Select Board Type",
                    BOARD_UNKNOWN_HINT,
                    "Continue with Manual Selection",
                ),
            forbidden = listOf("Frequency Band", "Serial", "Detection Failed", "If your device wasn't detected"),
        )
    }

    @Test
    fun detectionError_matchesSemanticsSnapshot() {
        render(detectionError = DETECTION_ERROR)
        assertState(
            name = "DeviceDetectionStep-detectionError",
            state =
                "a failed handshake: the error card with the failure line verbatim, then the manual " +
                    "selection card, whose button is again the only action; no device-information " +
                    "card, because nothing was read from the port",
            content =
                listOf(
                    "Detection Failed",
                    DETECTION_ERROR,
                    "Manual Selection",
                    MANUAL_SELECTION_HINT,
                    "Continue with Manual Selection",
                ),
            forbidden = listOf("Device Detected", "Device Information", "Select Board Type"),
        )
    }

    @Test
    fun idleBeforeResult_matchesSemanticsSnapshot() {
        render()
        assertState(
            name = "DeviceDetectionStep-idleBeforeResult",
            state =
                "the empty dispatch: not detecting, no device, no error, so the step is title and " +
                    "subtitle and nothing else — the `when` has no `else` branch, which this golden " +
                    "is the only record of",
            content = listOf("Device Detection", "Identifying your RNode device"),
            forbidden =
                listOf(
                    "Device Detected",
                    "Device Information",
                    "Detection Failed",
                    "Continue with Manual Selection",
                    HANDSHAKE_MESSAGE,
                ),
        )
    }

    private fun render(
        isDetecting: Boolean = false,
        detectedInfo: RNodeDeviceInfo? = null,
        detectionError: String? = null,
        detectionMessage: String = "",
    ) {
        composeRule.setContent {
            MaterialTheme {
                DeviceDetectionStep(
                    isDetecting = isDetecting,
                    detectedInfo = detectedInfo,
                    detectionError = detectionError,
                    detectionMessage = detectionMessage,
                    onManualSelection = {},
                )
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

    companion object {
        /** The handshake line the flasher shows while it talks to the port. */
        private const val HANDSHAKE_MESSAGE = "Opening /dev/ttyACM0 at 115200 baud"

        /** A port failure surfaced verbatim by the step, as the flasher formats it. */
        private const val DETECTION_ERROR = "No RNode device responded on /dev/ttyACM0"

        private const val BOARD_UNKNOWN_HINT =
            "Since the board type couldn't be determined automatically, please select it manually in the next step."

        private const val MANUAL_SELECTION_HINT =
            "If your device wasn't detected automatically, you can manually select the board type in the next step."

        /** Everything a handshake can read: known board, firmware string, 433 MHz model code, serial. */
        private val PROVISIONED_T_BEAM_SUPREME =
            RNodeDeviceInfo(
                platform = RNodePlatform.ESP32,
                mcu = RNodeMcu.ESP32,
                board = RNodeBoard.TBEAM_S,
                firmwareVersion = "1.8.5",
                isProvisioned = true,
                isConfigured = true,
                serialNumber = 1234,
                hardwareRevision = 1,
                product = 0x0D,
                model = 0xDB.toByte(),
            )

        /** A known board with every optional field missing: no firmware, no serial, unplaceable model. */
        private val HELTEC_WITHOUT_OPTIONAL_FIELDS =
            RNodeDeviceInfo(
                platform = RNodePlatform.ESP32,
                mcu = RNodeMcu.ESP32,
                board = RNodeBoard.HELTEC_V3,
                firmwareVersion = null,
                isProvisioned = false,
                isConfigured = false,
                serialNumber = null,
                hardwareRevision = null,
                product = 0x00,
                model = 0x00,
            )
    }
}
