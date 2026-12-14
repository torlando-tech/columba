package network.columba.app.ui.screens.flasher

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.viewmodel.PyxisUpdaterUiState
import network.columba.app.R
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.PyxisUpdaterViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Layer B for [PyxisUpdaterScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §3): state in → UI out, for every callback the
 * screen owns, on the happy path and on the path production guards.
 *
 * [PyxisUpdaterViewModel] is the only seam and is a strict MockK double with every public member
 * stubbed explicitly — no `relaxed`, so a call the screen makes that this contract does not know
 * about fails the test rather than returning a default. The double never stands in for the thing
 * under test: the real `PyxisUpdaterScreen` composable renders in every test, and the verdict is
 * read off that rendering (enabled/disabled state, dialog presence, clipboard contents, the intent
 * handed to the picker) as much as off the callback.
 *
 * Clicks go through the node's real hit path, so each on-screen control is first scrolled into the
 * host viewport (`performScrollToNode` on the screen's own column) — an injected click on a node
 * outside the window no-ops silently (finding:
 * `robolectric-verticalscroll-scroll-execution.md`). Dialog buttons are centred in the viewport and
 * clicked directly.
 *
 * The `isLoadingPackage` guard on the picker is pinned by a state transition rather than a click,
 * because the verifying spinner is an infinite animation the test clock must not be asked to
 * settle.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PyxisUpdaterScreenTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val stateFlow = MutableStateFlow(PyxisUpdaterUiState())
    private val viewModel = mockk<PyxisUpdaterViewModel>()

    @Test
    fun backArrow_navigatesOutOfTheUpdater() {
        var navigated = false
        render(onNavigateBack = { navigated = true })

        composeRule.onNodeWithContentDescription(resText(R.string.pyxis_update_back)).performClick()

        assertTrue("the top-bar back arrow never reached onNavigateBack", navigated)
    }

    @Test
    fun backArrowWhileFlashing_isDisabledAndNavigatesNowhere() {
        var navigated = false
        render(
            state = PyxisUpdaterUiState(isFlashing = true, flashProgress = 60),
            onNavigateBack = { navigated = true },
        )

        val back = composeRule.onNodeWithContentDescription(resText(R.string.pyxis_update_back))
        back.assertIsNotEnabled()
        back.performClick()

        assertFalse("back fired onNavigateBack in the middle of a flash", navigated)
    }

    @Test
    fun systemBackWhileFlashing_isSwallowedAndLeavesTheUpdaterOpen() {
        val fellThrough = armBackFallthroughSentinel()
        render(state = PyxisUpdaterUiState(isFlashing = true, flashProgress = 60))

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertFalse(
            "system back was handed past the updater while a flash was in flight; leaving now " +
                "can leave the application slot half-written",
            fellThrough[0],
        )
    }

    @Test
    fun systemBackOutsideAFlash_isLeftToTheNavigatorAboveTheUpdater() {
        val fellThrough = armBackFallthroughSentinel()
        render()

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertTrue(
            "the updater intercepted system back although nothing was flashing — the user cannot " +
                "leave the screen",
            fellThrough[0],
        )
    }

    @Test
    fun choosePackageButton_opensTheContentPickerForAnyFileType() {
        render()

        clickScrolled(hasText(resText(R.string.pyxis_update_package_choose), substring = false))

        val started = shadowOf(hostActivity()).nextStartedActivity
        assertEquals(
            "the package picker did not open an ACTION_GET_CONTENT request",
            Intent.ACTION_GET_CONTENT,
            started?.action,
        )
        assertEquals(
            "the picker must accept every file type: a package is .pyxis or .pyxis.zip",
            "*/*",
            started?.type,
        )
    }

    @Test
    fun chooseAnotherPackageButton_reopensTheContentPickerAfterAPackageLoaded() {
        render(state = PyxisUpdaterUiState(packageName = PACKAGE_NAME, packageVersion = PACKAGE_VERSION))

        clickScrolled(hasText(resText(R.string.pyxis_update_package_choose_another), substring = false))

        val started = shadowOf(hostActivity()).nextStartedActivity
        assertEquals(
            "a loaded package must still be swappable: no picker opened",
            Intent.ACTION_GET_CONTENT,
            started?.action,
        )
    }

    @Test
    fun packagePickerResult_isHandedToTheViewModelAsTheChosenPackage() {
        render()

        clickScrolled(hasText(resText(R.string.pyxis_update_package_choose), substring = false))
        val request = shadowOf(hostActivity()).nextStartedActivityForResult
        assertNotNull("clicking the picker must leave a pending activity result request", request)

        // The system's answer rather than a stubbed callback: the `GetContent` contract hands back
        // `intent.data`, so this drives the screen's own launcher callback end to end.
        val picked = Intent().setData(PACKAGE_URI)
        shadowOf(hostActivity()).callOnActivityResult(request.requestCode, Activity.RESULT_OK, picked)
        composeRule.waitForIdle()

        val loaded = slot<Uri>()
        verify(exactly = 1) { viewModel.loadPackage(capture(loaded)) }
        assertEquals(PACKAGE_URI, loaded.captured)
    }

    @Test
    fun packagePickerCancelledOnTheSystemSheet_loadsNoPackage() {
        render()

        clickScrolled(hasText(resText(R.string.pyxis_update_package_choose), substring = false))
        val request = shadowOf(hostActivity()).nextStartedActivityForResult
        assertNotNull("clicking the picker must leave a pending activity result request", request)

        shadowOf(hostActivity()).callOnActivityResult(request.requestCode, Activity.RESULT_CANCELED, null)
        composeRule.waitForIdle()

        verify(exactly = 0) { viewModel.loadPackage(any()) }
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_package_choose), substring = false)
            .assertIsEnabled()
    }

    @Test
    fun packageCardWhileVerifying_disablesThePickerUntilTheParseFinishes() {
        render(
            state = PyxisUpdaterUiState(packageName = PACKAGE_NAME, isLoadingPackage = true),
            settleToIdle = false,
        )

        composeRule.onNodeWithText(resText(R.string.pyxis_update_package_verifying)).assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_package_choose), substring = false)
            .assertIsNotEnabled()

        // The guard is the in-flight parse flag, not the label: releasing it re-arms the button.
        stateFlow.value = stateFlow.value.copy(isLoadingPackage = false)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_package_choose), substring = false)
            .assertIsEnabled()
    }

    @Test
    fun refreshIcon_rescansTheUsbBus() {
        render()

        clickScrolled(hasContentDescription(resText(R.string.pyxis_update_usb_refresh)))

        verify(exactly = 1) { viewModel.refreshDevices() }
        composeRule.onNodeWithContentDescription(resText(R.string.pyxis_update_usb_refresh)).assertIsDisplayed()
    }

    @Test
    fun refreshIconWhileScanning_isDisabledAndStartsNoSecondScan() {
        render(state = PyxisUpdaterUiState(isRefreshingDevices = true))

        val refresh = composeRule.onNodeWithContentDescription(resText(R.string.pyxis_update_usb_refresh))
        refresh.assertIsNotEnabled()
        refresh.performClick()

        verify(exactly = 0) { viewModel.refreshDevices() }
    }

    @Test
    fun deviceRowTap_selectsExactlyTheTappedDevice() {
        render(state = PyxisUpdaterUiState(connectedDevices = listOf(TDECK, RP2040)))

        clickScrolled(hasText(RP2040.productName!!, substring = true))

        val selected = slot<UsbDeviceInfo>()
        verify(exactly = 1) { viewModel.selectDevice(capture(selected)) }
        assertEquals(RP2040.deviceId, selected.captured.deviceId)
        assertEquals(RP2040.productName, selected.captured.productName)
    }

    @Test
    fun deviceRowWhileFlashing_isDisabledAndSelectsNothing() {
        render(
            state =
                PyxisUpdaterUiState(
                    connectedDevices = listOf(TDECK, RP2040),
                    selectedDevice = TDECK,
                    isFlashing = true,
                ),
        )

        val row = composeRule.onNode(hasText(RP2040.productName!!, substring = true))
        row.assertIsNotEnabled()
        row.performClick()

        verify(exactly = 0) { viewModel.selectDevice(any()) }
    }

    @Test
    fun flashButton_withoutVerifiedPackageAndReadyDevice_staysDisabledAndOpensNothing() {
        render(state = PyxisUpdaterUiState(connectedDevices = listOf(TDECK)), canFlash = false)

        val flash = composeRule.onNodeWithText(resText(R.string.pyxis_update_flash_usb), substring = false)
        flash.assertIsNotEnabled()
        flash.performClick()

        verify(exactly = 0) { viewModel.startFlash() }
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_confirm_title), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun flashButtonWithReadyPackageAndDevice_opensConfirmationWithoutStartingTheFlash() {
        render(state = READY_STATE, canFlash = true)

        clickScrolled(hasText(resText(R.string.pyxis_update_flash_usb), substring = false))

        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_confirm_title), substring = false)
            .assertIsDisplayed()
        verify(exactly = 0) { viewModel.startFlash() }
    }

    @Test
    fun confirmationInstall_startsTheFlashAndClosesTheDialog() {
        render(state = READY_STATE, canFlash = true)
        clickScrolled(hasText(resText(R.string.pyxis_update_flash_usb), substring = false))

        composeRule.onNodeWithText(resText(R.string.pyxis_update_install), substring = false).performClick()
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.startFlash() }
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_confirm_title), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun confirmationCancel_closesTheDialogAndStartsNoFlash() {
        render(state = READY_STATE, canFlash = true)
        clickScrolled(hasText(resText(R.string.pyxis_update_flash_usb), substring = false))

        composeRule.onNodeWithText(resText(R.string.pyxis_update_cancel), substring = false).performClick()
        composeRule.waitForIdle()

        verify(exactly = 0) { viewModel.startFlash() }
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_confirm_title), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun flashFailureDialog_showsTheRawStageMessageAndCopiesItToTheClipboard() {
        render(state = PyxisUpdaterUiState(flashError = FlashText.Raw(FLASH_FAILURE)))

        composeRule.onNodeWithText(FLASH_FAILURE, substring = false).assertIsDisplayed()

        composeRule.onNodeWithText(resText(R.string.pyxis_update_copy_error), substring = false).performClick()
        composeRule.waitForIdle()

        assertEquals(
            "Copy error did not put the on-screen failure text on the clipboard",
            FLASH_FAILURE,
            clipboardText(),
        )
    }

    @Test
    fun flashFailureDialogOk_clearsTheErrorAndDismisses() {
        render(state = PyxisUpdaterUiState(flashError = FlashText.Raw(FLASH_FAILURE)))

        composeRule.onNodeWithText(resText(R.string.pyxis_update_ok), substring = false).performClick()

        verify(exactly = 1) { viewModel.clearFlashError() }
        stateFlow.value = stateFlow.value.copy(flashError = null)
        composeRule.waitForIdle()
        composeRule
            .onNodeWithText(resText(R.string.pyxis_update_failed_title), substring = false)
            .assertDoesNotExist()
    }

    @Test
    fun initialPackageUri_isHandedToTheViewModelOnce() {
        render(initialPackageUri = PACKAGE_URI.toString())

        val loaded = slot<Uri>()
        verify(exactly = 1) { viewModel.loadPackage(capture(loaded)) }
        assertEquals(PACKAGE_URI, loaded.captured)
    }

    @Test
    fun initialDeviceId_isHandedToTheViewModelForSelection() {
        render(initialDeviceId = DEVICE_ID)

        val requested = slot<Int>()
        verify(exactly = 1) { viewModel.selectDeviceById(capture(requested)) }
        assertEquals(DEVICE_ID, requested.captured)
    }

    private fun render(
        state: PyxisUpdaterUiState = PyxisUpdaterUiState(),
        canFlash: Boolean = false,
        onNavigateBack: () -> Unit = {},
        initialPackageUri: String? = null,
        initialDeviceId: Int? = null,
        settleToIdle: Boolean = true,
    ) {
        stateFlow.value = state
        every { viewModel.canFlash() } returns canFlash
        every { viewModel.loadPackage(any()) } just Runs
        every { viewModel.selectDeviceById(any()) } just Runs
        every { viewModel.selectDevice(any()) } just Runs
        every { viewModel.refreshDevices() } just Runs
        every { viewModel.startFlash() } just Runs
        every { viewModel.clearFlashError() } just Runs
        if (!settleToIdle) {
            composeRule.mainClock.autoAdvance = false
        }
        composeRule.setContent {
            MaterialTheme {
                PyxisUpdaterScreen(
                    onNavigateBack = onNavigateBack,
                    initialPackageUri = initialPackageUri,
                    initialDeviceId = initialDeviceId,
                    state = stateFlow.collectAsState().value,
                    actions = viewModel,
                )
            }
        }
        if (settleToIdle) {
            composeRule.waitForIdle()
        } else {
            repeat(3) { composeRule.mainClock.advanceTimeByFrame() }
        }
    }

    /**
     * Register a back callback with lower precedence than anything the composition installs — the
     * dispatcher runs most-recently-added first — so it records only the back presses the screen
     * chose not to intercept. Must be called before [render].
     */
    private fun armBackFallthroughSentinel(): BooleanArray {
        val fellThrough = booleanArrayOf(false)
        hostActivity().onBackPressedDispatcher.addCallback(
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    fellThrough[0] = true
                }
            },
        )
        return fellThrough
    }

    /** Scroll the screen's own column until [matcher] names the target, then click it for real. */
    private fun clickScrolled(matcher: SemanticsMatcher) {
        val columns = composeRule.onAllNodes(hasScrollAction())
        assertEquals(
            "expected exactly one scrolling column in the updater screen",
            1,
            columns.fetchSemanticsNodes().size,
        )
        columns[0].performScrollToNode(matcher)
        composeRule.waitForIdle()
        composeRule.onNode(matcher).performClick()
        composeRule.waitForIdle()
    }

    private fun clipboardText(): String? {
        val clipboard = hostActivity().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return clipboard
            .primaryClip
            ?.getItemAt(0)
            ?.text
            ?.toString()
    }

    private fun hostActivity(): ComponentActivity =
        ActivityLifecycleMonitorRegistry
            .getInstance()
            .getActivitiesInStage(Stage.RESUMED)
            .first() as ComponentActivity

    private fun resText(
        id: Int,
        vararg args: Any,
    ): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id, *args)

    private companion object {
        const val PACKAGE_NAME = "pyxis-1.2.0.pyxis.zip"
        const val PACKAGE_VERSION = "1.2.0"
        const val DEVICE_ID = 7
        const val FLASH_FAILURE = "Flash failed while writing the application slot"

        val PACKAGE_URI: Uri = Uri.parse("content://downloads/pyxis-1.2.0.pyxis.zip")

        val TDECK =
            UsbDeviceInfo(
                deviceId = DEVICE_ID,
                vendorId = 0x1A86,
                productId = 0x7523,
                deviceName = "/dev/bus/usb/001/002",
                manufacturerName = "WCH",
                productName = "OTG-Serial-Adapter",
                serialNumber = "2007111810",
                driverType = "CH340",
            )

        val RP2040 =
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

        /** Everything the flash gate wants: a device, a validated package, nothing in flight. */
        val READY_STATE =
            PyxisUpdaterUiState(
                connectedDevices = listOf(TDECK),
                selectedDevice = TDECK,
                packageUri = PACKAGE_URI,
                packageName = PACKAGE_NAME,
                packageVersion = PACKAGE_VERSION,
                firmwareSize = 1_572_864,
            )
    }
}
