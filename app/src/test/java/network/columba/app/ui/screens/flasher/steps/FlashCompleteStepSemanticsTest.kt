package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.flasher.FrequencyBand
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.flasher.RNodeMcu
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.FlashResult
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
 * Layer A for [FlashCompleteStep]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §2): the merged accessibility tree of the
 * real step over each terminal flash outcome — success with the device-info card fully populated
 * (board, firmware, band all present), success whose device carries neither firmware version nor
 * a recognizable model code (so the two optional rows are absent), failure with the error text
 * and the recovery tips, and cancellation with its inconsistency warning — plus the `null`
 * "unknown state" fallback the dispatcher keeps for a result that should never arrive.
 *
 * This step composes no dialogs and no popups, so the single-root [snapshotTree] is enough; the
 * golden for the success card is taken inside a tall fixed frame, per plan §2.1 note 4, so the
 * recorded tree is the whole card rather than whatever the host viewport happened to show.
 *
 * Record mode follows the text-goldens convention: run the unit-test task with `-PrecordTexts`
 * to rewrite the files under `app/src/test/resources/semantics/` instead of asserting.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FlashCompleteStepSemanticsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun successWithDeviceInfo_matchesSemanticsSnapshot() {
        render(FlashResult.Success(T_BEAM))
        assertState(
            name = "FlashCompleteStep-successWithDeviceInfo",
            state =
                "a successful flash of a known device: the success heading and subtitle, a " +
                    "device-information card naming the board, the firmware version prefixed with " +
                    "'v' and the frequency band derived from the model code, then the three next " +
                    "actions — Configure RNode (primary), Flash Another Device and Done",
            content =
                listOf(
                    "Flash Successful!",
                    "Your RNode has been updated successfully",
                    "Device Information",
                    "Board",
                    "LilyGO T-Beam Supreme",
                    "Firmware",
                    "v1.8.5",
                    "Band",
                    "433 MHz",
                    "Configure RNode",
                    "Flash Another Device",
                    "Done",
                ),
            forbidden = listOf("Flash Failed", "Flash Cancelled", "Unknown state", "Recovery Tips"),
        )
    }

    @Test
    fun successWithoutOptionalRows_matchesSemanticsSnapshot() {
        render(FlashResult.Success(UNKNOWN_DEVICE))
        assertState(
            name = "FlashCompleteStep-successWithoutOptionalRows",
            state =
                "a successful flash of a device the flasher could only partly identify: the card " +
                    "still names the board, but the firmware row is absent (no version reported) " +
                    "and the band row is absent (model code maps to UNKNOWN), so only Board is " +
                    "listed before the three actions",
            content =
                listOf(
                    "Flash Successful!",
                    "Device Information",
                    "Board",
                    "Unknown",
                    "Configure RNode",
                    "Done",
                ),
            forbidden = listOf("Firmware", "Band", "Flash Failed", "Flash Cancelled"),
        )
    }

    @Test
    fun failure_matchesSemanticsSnapshot() {
        render(FlashResult.Failure(FlashText.Raw("esptool exited with code 2")))
        assertState(
            name = "FlashCompleteStep-failure",
            state =
                "a failed flash: the error heading, an error-details card carrying the raw " +
                    "tool message verbatim, a recovery-tips card, and only Try Again / Done — " +
                    "configuring an unflashed device is not offered",
            content =
                listOf(
                    "Flash Failed",
                    "Error Details",
                    "esptool exited with code 2",
                    "Recovery Tips",
                    "Try Again",
                    "Done",
                ),
            forbidden = listOf("Configure RNode", "Device Information", "Flash Successful!"),
        )
    }

    @Test
    fun cancelled_matchesSemanticsSnapshot() {
        render(FlashResult.Cancelled)
        assertState(
            name = "FlashCompleteStep-cancelled",
            state =
                "a cancelled flash: the cancelled heading and note, a warning card that the " +
                    "device may be inconsistent, and Try Again / Done",
            content =
                listOf(
                    "Flash Cancelled",
                    "The flash operation was cancelled before completion",
                    "Your device may be in an inconsistent state. Consider reflashing to ensure proper operation.",
                    "Try Again",
                    "Done",
                ),
            forbidden = listOf("Configure RNode", "Error Details", "Flash Successful!"),
        )
    }

    @Test
    fun unknownState_matchesSemanticsSnapshot() {
        render(null)
        assertState(
            name = "FlashCompleteStep-unknownState",
            state =
                "the defensive branch: no result at all, so the step shows only the unknown-state " +
                    "label and no action button whatsoever",
            content = listOf("Unknown state"),
            forbidden = listOf("Done", "Try Again", "Configure RNode", "Flash Successful!"),
        )
    }

    private fun render(result: FlashResult?) {
        val noOp = {}
        composeRule.setContent {
            MaterialTheme {
                FlashCompleteStep(
                    result = result,
                    onFlashAnother = noOp,
                    onConfigureRNode = noOp,
                    onDone = noOp,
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
        /** A device the flasher fully identified: known board, reported firmware, 433 MHz model code. */
        private val T_BEAM =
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

        /** No firmware string, and a model code [FrequencyBand.fromModelCode] cannot place. */
        private val UNKNOWN_DEVICE =
            T_BEAM.copy(
                board = RNodeBoard.UNKNOWN,
                firmwareVersion = null,
                model = 0x00,
            )
    }
}
