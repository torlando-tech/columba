package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.flasher.RNodeMcu
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [DeviceDetectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): which of
 * the step's five input combinations produces which branch, and the single callback it owns.
 *
 * The step has exactly one user-triggered callback — `onManualSelection`, wired from the flasher's
 * `enableManualBoardSelection()` — and it is reachable from precisely two branches: a device found
 * with an unclassifiable board and a failed handshake. A known board must NOT offer it (the wizard
 * would skip board selection for a device it already knows), and neither detecting nor the blank
 * dispatch may offer it, because the user leaving mid-handshake would advance the wizard past a
 * device that was never read. Each of those four contracts is asserted here as a click-action count,
 * so a branch that quietly grows a button — or loses one — is caught even when the labels stay put.
 *
 * The dispatcher's precedence is part of the contract too: `isDetecting` outranks a device or an
 * error already in the state, and a device outranks an error. The flasher clears both fields before
 * re-running detection (`FlasherViewModel.kt:356-358`), so today those combinations are defensive,
 * but the extraction must keep the ordering rather than re-derive it, and only a test pins it.
 *
 * Two behaviours the harness should record rather than tidy away are asserted as-is: the `UNKNOWN`
 * board branch prints `Not Provisioned` whatever the device reported (finding
 * `device-detection-step-unknown-board-status-is-hardcoded.md`), and it drops the `Board` row
 * entirely instead of printing `Unknown` as its value.
 *
 * The two long hint paragraphs are asserted with `assertExists`, not `assertIsDisplayed`: this class
 * runs on Robolectric's legacy text renderer (`@GraphicsMode(NATIVE)` is only on the layer-C
 * classes, per plan §2.1 note 1), where a wrapped multi-line `Text` reports no displayable bounds —
 * the harness's own report for `assertIsDisplayed` on them is "is not displayed" while layer A's
 * golden of the same rendering contains the node. Their on-screen position is therefore pinned at
 * layer A (whole tree) and layer C (window containment); presence and wording are pinned here.
 *
 * The class pins a phone-portrait screen qualifier: the unknown-board branch stacks a warning card,
 * a four-row details card and the manual-selection card, which under the harness host's short
 * default window leaves the button off-screen — and a click injected outside the window is dropped
 * silently rather than reported, so every callback test here would fail on a zero count. The
 * short-window contract is layer C's job.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class DeviceDetectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var manualSelections = 0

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
                    onManualSelection = { manualSelections++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** Nodes the user can actually act on; the step's whole clickable surface is its buttons. */
    private fun assertClickableCount(expected: Int) {
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(expected)
    }

    @Test
    fun manualSelectionOnAnUnknownBoard_firesTheCallbackOnce() {
        render(detectedInfo = T_BEAM_SUPREME.copy(board = RNodeBoard.UNKNOWN))
        composeRule.onNodeWithText(MANUAL_BUTTON).assertIsDisplayed()
        assertClickableCount(1)
        composeRule.onNodeWithText(MANUAL_BUTTON).performClick()
        assertEquals(1, manualSelections)
    }

    @Test
    fun manualSelectionAfterAFailure_firesTheCallbackOnce() {
        render(detectionError = DETECTION_ERROR)
        composeRule.onNodeWithText(MANUAL_BUTTON).assertIsDisplayed()
        assertClickableCount(1)
        composeRule.onNodeWithText(MANUAL_BUTTON).performClick()
        assertEquals(1, manualSelections)
    }

    @Test
    fun knownBoard_offersNoManualSelectionAtAll() {
        render(detectedInfo = T_BEAM_SUPREME)
        composeRule.onNodeWithText("Device Detected").assertIsDisplayed()
        composeRule.onNodeWithText(MANUAL_BUTTON).assertDoesNotExist()
        assertClickableCount(0)
        assertEquals(0, manualSelections)
    }

    @Test
    fun detecting_showsTheHandshakeLineVerbatimAndOffersNothing() {
        render(isDetecting = true, detectionMessage = HANDSHAKE_MESSAGE)
        composeRule.onNodeWithText(HANDSHAKE_MESSAGE, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText(MANUAL_BUTTON).assertDoesNotExist()
        assertClickableCount(0)
        composeRule.onNodeWithText("Device Detected").assertDoesNotExist()
        composeRule.onNodeWithText("Detection Failed").assertDoesNotExist()
    }

    @Test
    fun detectingOutranksADeviceAlreadyOnScreen() {
        render(isDetecting = true, detectedInfo = T_BEAM_SUPREME, detectionMessage = HANDSHAKE_MESSAGE)
        composeRule.onNodeWithText(HANDSHAKE_MESSAGE, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Device Detected").assertDoesNotExist()
        composeRule.onNodeWithText("Device Information").assertDoesNotExist()
        assertClickableCount(0)
    }

    @Test
    fun aDetectedDeviceOutranksALingeringError() {
        render(detectedInfo = T_BEAM_SUPREME, detectionError = DETECTION_ERROR)
        composeRule.onNodeWithText("Device Detected").assertIsDisplayed()
        composeRule.onNodeWithText(DETECTION_ERROR, substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Detection Failed").assertDoesNotExist()
        assertClickableCount(0)
    }

    @Test
    fun unknownBoard_surfacesTheEepromWarningAndDropsTheBoardRow() {
        render(detectedInfo = T_BEAM_SUPREME.copy(board = RNodeBoard.UNKNOWN))
        composeRule.onNodeWithText("Board type unknown (EEPROM may be wiped)").assertIsDisplayed()
        composeRule.onNodeWithText("Select Board Type").assertIsDisplayed()
        composeRule
            .onNodeWithText("Since the board type couldn't be determined automatically")
            .assertExists()
        // The device's own board value is `UNKNOWN`, whose displayName is "Unknown"; printing it as a
        // `Board` row would tell the user a real board was read. The branch prints no Board row at all.
        composeRule.onNodeWithText("Board", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Unknown", substring = false).assertDoesNotExist()
    }

    @Test
    fun unknownBoard_reportsNotProvisionedEvenWhenTheDeviceReportsItselfProvisioned() {
        render(detectedInfo = T_BEAM_SUPREME.copy(board = RNodeBoard.UNKNOWN))
        composeRule.onNodeWithText("Status", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Not Provisioned", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Provisioned", substring = false).assertDoesNotExist()
    }

    @Test
    fun knownBoard_printsEveryRowTheDeviceReported() {
        render(detectedInfo = T_BEAM_SUPREME)
        composeRule.onNodeWithText("Board", substring = false).assertIsDisplayed()
        // The board name is printed twice by this branch — as the detected card's body line and as the
        // `Board` row value — and the step must not add a third place or lose one of them.
        composeRule
            .onAllNodesWithText("LilyGO T-Beam Supreme", substring = false)
            .assertCountEquals(2)
        composeRule.onNodeWithText("v1.8.5").assertIsDisplayed()
        composeRule.onNodeWithText("433 MHz").assertIsDisplayed()
        composeRule.onNodeWithText("#1234").assertIsDisplayed()
        composeRule.onNodeWithText("Provisioned", substring = false).assertIsDisplayed()
    }

    @Test
    fun knownBoard_omitsEveryRowTheDeviceDidNotReport() {
        render(detectedInfo = HELTEC_WITHOUT_OPTIONAL_FIELDS)
        composeRule
            .onAllNodesWithText("Heltec LoRa32 v3", substring = false)
            .assertCountEquals(2)
        composeRule.onNodeWithText("Firmware", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Frequency Band", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Serial", substring = false).assertDoesNotExist()
        composeRule.onNodeWithText("Not Provisioned", substring = false).assertIsDisplayed()
        assertClickableCount(0)
    }

    @Test
    fun failure_showsTheToolMessageVerbatimAndTheManualCard() {
        render(detectionError = DETECTION_ERROR)
        composeRule.onNodeWithText("Detection Failed").assertIsDisplayed()
        composeRule.onNodeWithText(DETECTION_ERROR, substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Manual Selection", substring = false).assertIsDisplayed()
        composeRule
            .onNodeWithText("If your device wasn't detected automatically")
            .assertExists()
        composeRule.onNodeWithText("Device Information").assertDoesNotExist()
        assertClickableCount(1)
    }

    @Test
    fun nothingInFlightAndNothingDetected_rendersOnlyTheHeadings() {
        render()
        composeRule.onNodeWithText("Device Detection", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Identifying your RNode device").assertIsDisplayed()
        composeRule.onNodeWithText("Device Detected").assertDoesNotExist()
        composeRule.onNodeWithText("Detection Failed").assertDoesNotExist()
        assertClickableCount(0)
    }

    companion object {
        private const val MANUAL_BUTTON = "Continue with Manual Selection"
        private const val HANDSHAKE_MESSAGE = "Opening /dev/ttyACM0 at 115200 baud"
        private const val DETECTION_ERROR = "No RNode device responded on /dev/ttyACM0"

        /** A device the handshake read completely, including its serial and 433 MHz model code. */
        private val T_BEAM_SUPREME =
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

        /** Known board, no firmware string, no serial, and a model code no band resolves. */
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
