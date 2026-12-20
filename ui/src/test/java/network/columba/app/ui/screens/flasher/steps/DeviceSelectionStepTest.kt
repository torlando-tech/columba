package network.columba.app.ui.screens.flasher.steps

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [DeviceSelectionStep] (`.scratch/ui-extraction-harness/plan-harness.md` §5): the two
 * callbacks and the parameter-driven state each one is guarded by.
 *
 * The selection seam is asserted on its argument, not just on a call count: a row must report the
 * exact [UsbDeviceInfo] it renders (the wrong device here means flashing the wrong hardware), the
 * marker follows the `deviceId` rather than the object identity of `selectedDevice`, and a click
 * never reaches the other callback. The refresh seam is asserted in both of its states — enabled
 * while idle, published `Disabled` and reporting nothing while a scan runs, which is the guarded
 * path the same parameter drives by swapping its icon for a spinner.
 *
 * No prior test rendered this step. The card's text composition (name / VID-PID / optional
 * manufacturer, with the identifiers rendered upper-case and zero-padded to four hex digits — the
 * padding pinned by an identifier short enough to need it) is fixed here as the row contract,
 * because those fallbacks are render decisions the goldens alone would only pin incidentally.
 *
 * The class pins a phone-portrait screen qualifier: the harness host's default window is short
 * enough that a click near the bottom of the list would land outside it and be dropped silently
 * rather than reported, which would surface as a zero callback count instead of a real failure.
 * The short-window contract is layer C's job.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [34],
    application = Application::class,
    qualifiers = "w411dp-h891dp-xhdpi",
)
class DeviceSelectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val selections = mutableListOf<UsbDeviceInfo>()
    private var refreshCount = 0

    private fun render(
        devices: List<UsbDeviceInfo>,
        selectedDevice: UsbDeviceInfo?,
        isRefreshing: Boolean = false,
        permissionPending: Boolean = false,
        permissionError: UiMessage? = null,
    ) {
        // An indeterminate progress bar never stops animating, so the scanning state is composed
        // with the clock parked and pumped by hand (plan §2.1 note 5).
        if (isRefreshing) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                DeviceSelectionStep(
                    devices = devices,
                    selectedDevice = selectedDevice,
                    isRefreshing = isRefreshing,
                    permissionPending = permissionPending,
                    permissionError = permissionError,
                    onDeviceSelected = { selections.add(it) },
                    onRefresh = { refreshCount++ },
                )
            }
        }
        if (isRefreshing) {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        } else {
            composeRule.waitForIdle()
        }
    }

    private fun card(name: String) = composeRule.onNode(hasClickAction() and hasText(name, substring = false))

    /** The node's merged text values as plain strings (the semantics property is annotated). */
    private fun SemanticsNode.texts(): List<String> = config[SemanticsProperties.Text].map { it.text }

    private fun markedCard(): Pair<List<String>, List<String>> {
        val marked =
            composeRule
                .onAllNodes(hasContentDescription(resText(R.string.flasher_cd_selected)))
                .fetchSemanticsNodes()
        assertEquals("exactly one row may carry the selected marker", 1, marked.size)
        return marked[0].texts() to marked[0].config[SemanticsProperties.ContentDescription]
    }

    @Test
    fun tappingDeviceRow_reportsThatExactDevice() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = null)
        card(TBEAM.productName!!).performClick()
        assertEquals(listOf(TBEAM), selections)
        assertEquals(0, refreshCount)
    }

    @Test
    fun tappingOtherDeviceRow_reportsThatRowInsteadOfTheFirst() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = TBEAM)
        card(resText(R.string.flasher_unknown_device)).performClick()
        assertEquals(listOf(GENERIC), selections)
        assertEquals(0, refreshCount)
    }

    @Test
    fun tappingRefresh_reportsRefreshAndNoSelection() {
        render(devices = listOf(TBEAM), selectedDevice = null)
        composeRule
            .onNode(hasClickAction() and hasContentDescription(resText(R.string.flasher_cd_refresh_devices)))
            .performClick()
        assertEquals(1, refreshCount)
        assertEquals(emptyList<UsbDeviceInfo>(), selections)
    }

    @Test
    fun refreshControlIsDisabledWhileScanningAndReportsNothing() {
        render(devices = emptyList(), selectedDevice = null, isRefreshing = true)
        // The scan-in-progress state swaps the refresh icon for a spinner and marks the control
        // disabled; an in-flight scan must not announce that nothing is connected either.
        composeRule
            .onNodeWithText(resText(R.string.flasher_no_usb_devices))
            .assertDoesNotExist()
        composeRule
            .onNodeWithContentDescription(resText(R.string.flasher_cd_refresh_devices))
            .assertDoesNotExist()
        composeRule
            .onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate))
            .assertIsDisplayed()
        val disabled = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
        assertEquals(
            "exactly the refresh control carries Disabled semantics while a scan runs",
            1,
            disabled.fetchSemanticsNodes().size,
        )
        disabled[0].performClick()
        assertEquals(0, refreshCount)
        assertEquals(emptyList<UsbDeviceInfo>(), selections)
    }

    @Test
    fun permissionErrorSurfacesTheRawMessageAndKeepsTheList() {
        val detail = "USB permission request timed out"
        render(devices = listOf(TBEAM), selectedDevice = null, permissionError = UiMessage.Raw(detail))
        composeRule.onNodeWithText(detail, substring = false).assertIsDisplayed()
        card(TBEAM.productName!!).assertIsDisplayed()
    }

    @Test
    fun permissionErrorResolvesAResourceMessageBeforeRendering() {
        render(
            devices = listOf(TBEAM),
            selectedDevice = null,
            permissionError = UiMessage.Text(R.string.flasher_usb_permission_denied),
        )
        composeRule
            .onNodeWithText(resText(R.string.flasher_usb_permission_denied), substring = false)
            .assertIsDisplayed()
    }

    @Test
    fun noPermissionErrorRendersNoBannerAboveTheList() {
        render(devices = listOf(TBEAM), selectedDevice = null)
        composeRule
            .onNodeWithText(resText(R.string.flasher_usb_permission_denied))
            .assertDoesNotExist()
        composeRule
            .onNodeWithText(resText(R.string.flasher_waiting_usb_permission))
            .assertDoesNotExist()
        card(TBEAM.productName!!).assertIsDisplayed()
    }

    @Test
    fun permissionPendingRendersTheWaitingCard() {
        render(devices = listOf(TBEAM), selectedDevice = null, permissionPending = true)
        composeRule
            .onNodeWithText(resText(R.string.flasher_waiting_usb_permission), substring = false)
            .assertIsDisplayed()
        card(TBEAM.productName!!).assertIsDisplayed()
    }

    @Test
    fun answeredPermissionRequestRendersNoWaitingCard() {
        render(devices = listOf(TBEAM), selectedDevice = null, permissionPending = false)
        composeRule
            .onNodeWithText(resText(R.string.flasher_waiting_usb_permission))
            .assertDoesNotExist()
        card(TBEAM.productName!!).assertIsDisplayed()
    }

    @Test
    fun emptyDeviceListShowsTheEmptyStateWithRefreshStillAvailable() {
        render(devices = emptyList(), selectedDevice = null)
        composeRule.onNodeWithText(resText(R.string.flasher_no_usb_devices)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.flasher_no_usb_devices_hint))
            .assertIsDisplayed()
        composeRule
            .onNode(hasClickAction() and hasContentDescription(resText(R.string.flasher_cd_refresh_devices)))
            .performClick()
        assertEquals(1, refreshCount)
    }

    @Test
    fun deviceRowsRenderProductNameVidPidAndManufacturerInThatOrder() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = null)
        assertEquals(
            listOf(
                TBEAM.productName!!,
                resText(R.string.flasher_device_vid_pid, "0x239F", "0x6F02"),
                TBEAM.manufacturerName!!,
            ),
            card(TBEAM.productName!!).fetchSemanticsNode("known device card").texts(),
        )
        assertEquals(
            listOf(
                resText(R.string.flasher_unknown_device),
                resText(R.string.flasher_device_vid_pid, "0x1A86", "0x7523"),
            ),
            card(resText(R.string.flasher_unknown_device)).fetchSemanticsNode("unnamed device card").texts(),
        )
    }

    @Test
    fun shortUsbIdentifiersRenderZeroPaddedToFourHexDigits() {
        render(devices = listOf(SHORT_IDS), selectedDevice = null)
        assertEquals(
            listOf(SHORT_IDS.productName!!, resText(R.string.flasher_device_vid_pid, "0x000A", "0x0005")),
            card(SHORT_IDS.productName!!).fetchSemanticsNode("short-identifier device card").texts(),
        )
    }

    @Test
    fun selectedDeviceMarksOnlyItsOwnRow() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = TBEAM)
        val (texts, descriptions) = markedCard()
        assertEquals(listOf(TBEAM.productName!!, TBEAM_VID_PID, TBEAM.manufacturerName!!), texts)
        assertEquals(listOf(resText(R.string.flasher_cd_selected)), descriptions)
    }

    @Test
    fun noSelectedDeviceMarksNoRow() {
        render(devices = listOf(TBEAM, GENERIC), selectedDevice = null)
        assertEquals(
            "no row may carry a selected marker before the user chooses",
            0,
            composeRule
                .onAllNodes(hasContentDescription(resText(R.string.flasher_cd_selected)))
                .fetchSemanticsNodes()
                .size,
        )
        card(TBEAM.productName!!).assertIsDisplayed()
        assertEquals(emptyList<UsbDeviceInfo>(), selections)
    }

    @Test
    fun selectionMarkerFollowsDeviceIdRatherThanObjectIdentity() {
        // Same deviceId, different serial and product name: the row still reads as selected, and
        // tapping it still reports the device the list holds rather than this copy.
        render(
            devices = listOf(TBEAM, GENERIC),
            selectedDevice = TBEAM.copy(productName = "T-Beam Supreme (renamed)", serialNumber = "OTHER"),
        )
        val (texts, _) = markedCard()
        assertEquals(listOf(TBEAM.productName!!, TBEAM_VID_PID, TBEAM.manufacturerName!!), texts)
        card(TBEAM.productName!!).performClick()
        assertEquals(listOf(TBEAM), selections)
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

        /** Identifiers too short for the four hex digits the row formats them into. */
        private val SHORT_IDS =
            UsbDeviceInfo(
                deviceId = 11,
                vendorId = 0x000A,
                productId = 0x0005,
                deviceName = "/dev/ttyUSB2",
                manufacturerName = null,
                productName = "RNode Prototype Board",
                serialNumber = null,
                driverType = "CH340",
            )

        /** Ground truth for the card's identifier line, upper-case and zero-padded to four digits. */
        private val TBEAM_VID_PID: String
            get() =
                ApplicationProvider
                    .getApplicationContext<Application>()
                    .getString(R.string.flasher_device_vid_pid, "0x239F", "0x6F02")
    }
}
