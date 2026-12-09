package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.flasher.RNodeBoard
import network.columba.app.rns.host.flasher.RNodeDeviceInfo
import network.columba.app.rns.host.flasher.RNodeMcu
import network.columba.app.rns.host.flasher.RNodePlatform
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.FlashResult
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [FlashCompleteStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): the
 * three callbacks, each asserted with the other two known not to fire, plus the outcome-dependent
 * action sets that are this step's real contract — a device that was not flashed must not offer
 * "Configure RNode", and a step with no result at all must offer nothing at all.
 *
 * No prior test rendered this step. The device-info card's optional rows (firmware absent, band
 * unresolvable) are pinned at layer A, where the whole tree is compared, rather than duplicated
 * here.
 *
 * The class pins a phone-portrait screen qualifier: the step stacks an 80dp icon, a headline, a
 * body line, a device card and three actions, which under the harness host's short default window
 * leaves the buttons off-screen — and a click injected outside the window is dropped silently
 * rather than reported, so every callback test here would fail on a zero count. The short-window
 * contract is layer C's job.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class FlashCompleteStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private var flashAnother = 0
    private var configureRNode = 0
    private var done = 0

    private fun render(result: FlashResult?) {
        composeRule.setContent {
            MaterialTheme {
                FlashCompleteStep(
                    result = result,
                    onFlashAnother = { flashAnother++ },
                    onConfigureRNode = { configureRNode++ },
                    onDone = { done++ },
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun `configure on success calls only the configure callback`() {
        render(FlashResult.Success(DEVICE))
        composeRule.onNodeWithText("Configure RNode").performClick()
        assertEquals(1, configureRNode)
        assertEquals(0, flashAnother)
        assertEquals(0, done)
    }

    @Test
    fun `flash another on success calls only the reset callback`() {
        render(FlashResult.Success(DEVICE))
        composeRule.onNodeWithText("Flash Another Device").performClick()
        assertEquals(1, flashAnother)
        assertEquals(0, configureRNode)
        assertEquals(0, done)
    }

    @Test
    fun `done on success calls only the close callback`() {
        render(FlashResult.Success(DEVICE))
        composeRule.onNodeWithText("Done").performClick()
        assertEquals(1, done)
        assertEquals(0, configureRNode)
        assertEquals(0, flashAnother)
    }

    @Test
    fun `success without device info still offers all three actions`() {
        render(FlashResult.Success(null))
        composeRule.onNodeWithText("Flash Successful!").assertIsDisplayed()
        composeRule.onNodeWithText("Device Information").assertDoesNotExist()
        composeRule.onNodeWithText("Configure RNode").assertIsDisplayed()
        composeRule.onNodeWithText("Flash Another Device").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test
    fun `failure surfaces the tool message verbatim inside the details card`() {
        render(FlashResult.Failure(FlashText.Raw("esptool exited with code 2")))
        composeRule.onNodeWithText("Error Details").assertIsDisplayed()
        composeRule.onNodeWithText("esptool exited with code 2").assertIsDisplayed()
        composeRule.onNodeWithText("Recovery Tips").assertIsDisplayed()
    }

    @Test
    fun `failure offers retry and done but never configure`() {
        render(FlashResult.Failure(FlashText.Raw("port busy")))
        composeRule.onNodeWithText("Configure RNode").assertDoesNotExist()
        composeRule.onNodeWithText("Try Again").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertIsDisplayed()
    }

    @Test
    fun `retry after failure calls only the reset callback`() {
        render(FlashResult.Failure(FlashText.Raw("port busy")))
        composeRule.onNodeWithText("Try Again").performClick()
        assertEquals(1, flashAnother)
        assertEquals(0, configureRNode)
        assertEquals(0, done)
    }

    @Test
    fun `done after failure closes without resetting`() {
        render(FlashResult.Failure(FlashText.Raw("port busy")))
        composeRule.onNodeWithText("Done").performClick()
        assertEquals(1, done)
        assertEquals(0, flashAnother)
        assertEquals(0, configureRNode)
    }

    @Test
    fun `cancelled warns about the half-flashed device and offers retry and done`() {
        render(FlashResult.Cancelled)
        composeRule
            .onNodeWithText("Your device may be in an inconsistent state. Consider reflashing to ensure proper operation.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Configure RNode").assertDoesNotExist()
        composeRule.onNodeWithText("Try Again").performClick()
        assertEquals(1, flashAnother)
        assertEquals(0, done)
        assertEquals(0, configureRNode)
    }

    @Test
    fun `cancelled done calls only the close callback`() {
        render(FlashResult.Cancelled)
        composeRule.onNodeWithText("Done").performClick()
        assertEquals(1, done)
        assertEquals(0, flashAnother)
        assertEquals(0, configureRNode)
    }

    @Test
    fun `no result offers no action at all`() {
        render(null)
        composeRule.onNodeWithText("Unknown state").assertIsDisplayed()
        composeRule.onNodeWithText("Done").assertDoesNotExist()
        composeRule.onNodeWithText("Try Again").assertDoesNotExist()
        composeRule.onNodeWithText("Configure RNode").assertDoesNotExist()
    }

    companion object {
        private val DEVICE =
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
    }
}
