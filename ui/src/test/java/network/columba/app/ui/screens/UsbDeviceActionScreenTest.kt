package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [UsbDeviceActionScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the interaction contract over the
 * screen's plain-parameter seam. Every callback the screen owns is fired from the control that
 * owns it, and the three dialog states (confirmation, in-flight progress, result) are pinned by
 * what they show and by what clicking them does — in particular that the confirmation button,
 * and only it, reaches `onDisableTransport`. The screen keeps the confirmation's open flag
 * itself, so that flow cannot be characterized from parameters alone.
 *
 * `UsbDeviceActionScreenSemanticsTest` pins the same states' trees; the `detected Pyxis`,
 * `ESP32-S3` and non-ESP cases plus the Pyxis callback are the coverage this file already had.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class UsbDeviceActionScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun `detected Pyxis shows identity and only Pyxis action`() {
        setContent(pyxisVersion = "0.2.2-157-g9d5cc32", isEsp32S3Candidate = true)

        composeRule.onNodeWithText("Pyxis detected").assertIsDisplayed()
        composeRule.onNodeWithText("Firmware 0.2.2-157-g9d5cc32").assertIsDisplayed()
        composeRule.onNodeWithText("Update Pyxis").assertIsDisplayed()
        composeRule.onNodeWithText("Flash RNode Firmware").assertDoesNotExist()
        composeRule.onNodeWithText("Configure RNode").assertDoesNotExist()
    }

    @Test
    fun `unidentified ESP32-S3 offers Pyxis update and clearly separated RNode choices`() {
        setContent(pyxisVersion = null, isEsp32S3Candidate = true)

        composeRule.onNodeWithText("ESP32-S3 device connected").assertIsDisplayed()
        composeRule.onNodeWithText("Update Pyxis").assertIsDisplayed()
        composeRule.onNodeWithText("RNode options").assertExists()
        composeRule.onNodeWithText("Flash RNode Firmware").assertExists()
    }

    @Test
    fun `non ESP device retains RNode actions without claiming Pyxis`() {
        setContent(pyxisVersion = null, isEsp32S3Candidate = false)

        composeRule.onNodeWithText("Update Pyxis").assertDoesNotExist()
        composeRule.onNodeWithText("Flash RNode Firmware").assertExists()
        composeRule.onNodeWithText("Configure RNode").assertExists()
    }

    @Test
    fun `Pyxis action invokes updater navigation`() {
        var invoked = false
        setContent(
            pyxisVersion = "dev",
            isEsp32S3Candidate = true,
            onUpdatePyxis = { invoked = true },
        )

        composeRule.onNodeWithText("Update Pyxis").performClick()

        assertTrue(invoked)
    }

    @Test
    fun `generic device is named and offered all four actions`() {
        setContent(
            pyxisVersion = null,
            isEsp32S3Candidate = false,
            deviceName = "USB Serial Device",
        )

        composeRule.onNodeWithText("USB Serial Device", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("What would you like to do?").assertIsDisplayed()
        composeRule.onNodeWithText("Flash RNode Firmware").assertExists()
        composeRule.onNodeWithText("Configure RNode").assertExists()
        composeRule.onNodeWithText("Configure Transport").assertExists()
        composeRule.onNodeWithText("Disable Transport").assertExists()
        // The grouped RNode layout only appears for a candidate device.
        composeRule.onNodeWithText("RNode options").assertDoesNotExist()
    }

    @Test
    fun `top bar back arrow invokes navigate back`() {
        var invoked = false
        setContent(
            pyxisVersion = null,
            isEsp32S3Candidate = false,
            onNavigateBack = { invoked = true },
        )

        composeRule.onNodeWithContentDescription("Back").performClick()

        assertTrue(invoked)
    }

    @Test
    fun `flash firmware card invokes the flasher callback`() {
        var invoked = false
        renderContract(onFlashFirmware = { invoked = true })

        clickActionCard("Flash RNode Firmware")

        assertTrue(invoked)
    }

    @Test
    fun `configure rnode card invokes the rnode configuration callback`() {
        var invoked = false
        renderContract(onConfigureRNode = { invoked = true })

        clickActionCard("Configure RNode")

        assertTrue(invoked)
    }

    @Test
    fun `configure transport card invokes the transport configuration callback`() {
        var invoked = false
        renderContract(onConfigureTransport = { invoked = true })

        clickActionCard("Configure Transport")

        assertTrue(invoked)
    }

    @Test
    fun `disable transport card opens the confirmation without disabling anything`() {
        var disabled = 0
        renderContract(onDisableTransport = { disabled++ })

        clickActionCard("Disable Transport")

        composeRule.onNodeWithText("Disable Transport Mode?").assertIsDisplayed()
        composeRule.onNodeWithText("Disable", substring = false).assertIsDisplayed()
        composeRule.onNodeWithText("Cancel").assertIsDisplayed()
        assertEquals(
            "opening the confirmation must not clear the radio configuration",
            0,
            disabled,
        )
    }

    @Test
    fun `confirming the dialog disables the transport exactly once and closes it`() {
        var disabled = 0
        renderContract(onDisableTransport = { disabled++ })

        clickActionCard("Disable Transport")
        composeRule.onNodeWithText("Disable", substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals(1, disabled)
        composeRule.onNodeWithText("Disable Transport Mode?").assertDoesNotExist()
    }

    @Test
    fun `cancelling the dialog closes it and leaves the transport alone`() {
        var disabled = 0
        renderContract(onDisableTransport = { disabled++ })

        clickActionCard("Disable Transport")
        composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()

        assertEquals(0, disabled)
        composeRule.onNodeWithText("Disable Transport Mode?").assertDoesNotExist()
    }

    @Test
    fun `disabling transport shows a blocking progress dialog`() {
        // The indeterminate spinner never lets the frame clock settle, so the composition is
        // pumped by hand instead of waiting for idle (same recipe as NomadNetBrowserScreenHarness).
        composeRule.mainClock.autoAdvance = false
        renderDisableState(isDisablingTransport = true)
        repeat(3) { composeRule.mainClock.advanceTimeByFrame() }

        composeRule.onNodeWithText("Disabling Transport").assertExists()
        composeRule.onNodeWithText("Clearing configuration and resetting device...").assertExists()
    }

    @Test
    fun `successful result shows the success dialog and OK asks the caller to dismiss it`() {
        var dismissed = 0
        renderDisableState(
            disableTransportResult = true,
            onDismissDisableResult = { dismissed++ },
        )

        composeRule.onNodeWithText("Transport Disabled").assertIsDisplayed()
        composeRule
            .onNodeWithText("Transport mode has been disabled. The device will restart in normal mode.")
            .assertIsDisplayed()

        composeRule.onNodeWithText("OK").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissed)
    }

    @Test
    fun `failed result shows the error title with the retry message`() {
        renderDisableState(disableTransportResult = false)

        composeRule.onNodeWithText("Error").assertIsDisplayed()
        composeRule
            .onNodeWithText("Failed to disable transport mode. Make sure the device is connected and try again.")
            .assertIsDisplayed()
        composeRule.onNodeWithText("Transport Disabled").assertDoesNotExist()
    }

    /**
     * Fire an action card through its own Click semantics action. This screen's content is one
     * tall `verticalScroll` column, and a touch injection on a node outside the host viewport
     * silently no-ops (see the layer-C finding
     * `robolectric-verticalscroll-scroll-execution.md`), which would turn a dead callback green.
     */
    private fun clickActionCard(title: String) {
        composeRule
            .onNodeWithText(title, substring = false)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    /** A generic device (no Pyxis, not an ESP32-S3 candidate): the four-action layout. */
    private fun renderContract(
        onNavigateBack: () -> Unit = {},
        onFlashFirmware: () -> Unit = {},
        onConfigureRNode: () -> Unit = {},
        onConfigureTransport: () -> Unit = {},
        onDisableTransport: () -> Unit = {},
    ) {
        composeRule.setContent {
            UsbDeviceActionScreen(
                deviceName = "USB device",
                pyxisVersion = null,
                isEsp32S3Candidate = false,
                onNavigateBack = onNavigateBack,
                onUpdatePyxis = {},
                onFlashFirmware = onFlashFirmware,
                onConfigureRNode = onConfigureRNode,
                onConfigureTransport = onConfigureTransport,
                onDisableTransport = onDisableTransport,
            )
        }
        composeRule.waitForIdle()
    }

    /** The disable-transport dialog states, which the caller drives through these parameters. */
    private fun renderDisableState(
        isDisablingTransport: Boolean = false,
        disableTransportResult: Boolean? = null,
        onDismissDisableResult: () -> Unit = {},
    ) {
        composeRule.setContent {
            UsbDeviceActionScreen(
                deviceName = "USB device",
                pyxisVersion = null,
                isEsp32S3Candidate = false,
                onNavigateBack = {},
                onUpdatePyxis = {},
                onFlashFirmware = {},
                onConfigureRNode = {},
                onConfigureTransport = {},
                onDisableTransport = {},
                isDisablingTransport = isDisablingTransport,
                disableTransportResult = disableTransportResult,
                onDismissDisableResult = onDismissDisableResult,
            )
        }
        composeRule.waitForIdle()
    }

    private fun setContent(
        deviceName: String = "USB device",
        pyxisVersion: String?,
        isEsp32S3Candidate: Boolean,
        onNavigateBack: () -> Unit = {},
        onUpdatePyxis: () -> Unit = {},
    ) {
        composeRule.setContent {
            UsbDeviceActionScreen(
                deviceName = deviceName,
                pyxisVersion = pyxisVersion,
                isEsp32S3Candidate = isEsp32S3Candidate,
                onNavigateBack = onNavigateBack,
                onUpdatePyxis = onUpdatePyxis,
                onFlashFirmware = {},
                onConfigureRNode = {},
                onConfigureTransport = {},
                onDisableTransport = {},
            )
        }
    }
}
