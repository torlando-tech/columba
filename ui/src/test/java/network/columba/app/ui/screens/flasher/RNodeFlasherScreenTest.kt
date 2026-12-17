package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.mockk.every
import io.mockk.mockk
import androidx.compose.runtime.collectAsState
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.ui.R
import network.columba.app.rns.host.flasher.FirmwareSource
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.rns.host.usb.UsbDeviceInfo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.FlashResult
import network.columba.app.viewmodel.FlasherStep
import network.columba.app.viewmodel.FlasherUiState
import network.columba.app.ui.screens.flasher.FlasherActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [RNodeFlasherScreen] (issue 174, `plan-harness.md` §1).
 *
 * Every step body of this wizard has its own harness (under `ui/screens/flasher/steps`), and #1423 covers the
 * card that opens the flow, but the screen itself — the part that decides what the top bar offers, whether a
 * bottom bar exists at all, and which system-back behaviour applies — had none. Those are exactly the
 * decisions a `:ui` extraction flattens, because each of them is one `when` over [FlasherStep].
 *
 * [FlasherViewModel] is the only seam: a strict MockK double with every member the screen touches stubbed
 * explicitly — no `relaxed`, so a call this contract does not know about fails the test rather than returning
 * a default. Each stub records into [calls] (the actions the screen fires) or [queries] (the gate reads), so
 * every test ends on an assertion over that log plus the rendering rather than on a `verify`. The gates are
 * kept apart because the bottom bar reads them during composition, before any user gesture exists — mixing
 * them would make every action assertion order-dependent. The double never stands in for the thing under
 * test: the real `RNodeFlasherScreen` mounts the real step composables in every case.
 *
 * The state-driven cases retarget `stateFlow` on the mounted screen rather than re-mounting, so a step
 * transition is exercised as the recomposition a user sees. Every rendered state keeps
 * `isDetecting`/`isDownloading`/`isConfiguring`/`permissionPending` false, because `waitForIdle()` never
 * returns behind a running indeterminate spinner.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp", application = Application::class)
class RNodeFlasherScreenTest {

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val stateFlow = MutableStateFlow(FlasherUiState())
    private val viewModel = mockk<FlasherActions>()
    private val calls = mutableListOf<String>()
    private val queries = mutableListOf<String>()
    private var goBackAllows = true
    private var firmwareGateAllows = false
    private var deviceGateAllows = false

    @Test
    fun topBarTitle_namesTheCurrentStepAndNoOtherStep() {
        render()

        FlasherStep.entries.forEach { step ->
            stateFlow.value = stateAt(step)
            composeRule.waitForIdle()

            val expected = resText(titleResOf(step))
            assertEquals("the top bar must name the current step ($step)", 1, composeRule.countText(expected))
            val leaked =
                FlasherStep.entries
                    .filter { it != step }
                    .filter { composeRule.countText(resText(titleResOf(it))) != 0 }
                    .map { it.name }
            assertEquals("another step's title leaked into $step", emptyList<String>(), leaked)
        }
    }

    @Test
    fun backArrowOnTheFirstStep_navigatesOutOfTheFlasher() {
        var navigated = false
        render(onNavigateBack = { navigated = true })

        composeRule.onNodeWithContentDescription(resText(R.string.flasher_cd_back)).performClick()

        assertTrue("the top-bar back arrow never reached onNavigateBack", navigated)
        assertEquals("leaving from the first step fires no view-model action", emptyList<String>(), calls)
        assertFalse("the first step must leave directly, without asking canGoBack", queries.contains("canGoBack"))
    }

    @Test
    fun backArrowOnALaterStep_stepsTheWizardBackWhenTheViewModelAllowsIt() {
        var navigated = false
        render(state = stateAt(FlasherStep.FIRMWARE_SELECTION), onNavigateBack = { navigated = true })

        composeRule.onNodeWithContentDescription(resText(R.string.flasher_cd_back)).performClick()

        assertEquals(listOf("goToPreviousStep"), calls)
        assertEquals("the screen must ask before stepping back", 1, queries.count { it == "canGoBack" })
        assertFalse("stepping back inside the wizard must not also leave the screen", navigated)
    }

    @Test
    fun backArrowOnALaterStep_leavesTheFlasherWhenTheViewModelBlocksSteppingBack() {
        var navigated = false
        goBackAllows = false
        render(state = stateAt(FlasherStep.DEVICE_DETECTION), onNavigateBack = { navigated = true })

        composeRule.onNodeWithContentDescription(resText(R.string.flasher_cd_back)).performClick()

        assertTrue("a step that cannot go back must leave the wizard instead", navigated)
        assertEquals("a blocked step-back must fire no action", emptyList<String>(), calls)
        assertEquals("canGoBack must be consulted exactly once per press", 1, queries.count { it == "canGoBack" })
    }

    @Test
    fun theFlashingStepOffersNoEscapeExceptThroughTheCancelGuard() {
        var navigated = false
        val fellThrough = armBackFallthroughSentinel()
        render(state = stateAt(FlasherStep.FLASH_PROGRESS), onNavigateBack = { navigated = true })

        listOf(R.string.flasher_cd_back, R.string.flasher_cd_close).forEach { id ->
            assertEquals(
                "no top-bar navigation may be offered mid-flash — leaving now can brick the device",
                0,
                composeRule.countDescriptions(resText(id)),
            )
        }

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertEquals(listOf("showCancelConfirmation"), calls)
        assertFalse("system back left the flasher while a flash was running", navigated)
        assertFalse("system back was handed past the flasher entirely", fellThrough[0])
    }

    @Test
    fun theCompleteStepSwapsTheBackArrowForACloseControl() {
        var navigated = false
        render(state = stateAt(FlasherStep.COMPLETE), onNavigateBack = { navigated = true })

        assertEquals(
            "the wizard is over, so the control must read as closing rather than as another step back",
            1,
            composeRule.countDescriptions(resText(R.string.flasher_cd_close)),
        )
        assertEquals(0, composeRule.countDescriptions(resText(R.string.flasher_cd_back)))

        composeRule.onNodeWithContentDescription(resText(R.string.flasher_cd_close)).performClick()

        assertTrue("the close control never reached onNavigateBack", navigated)
    }

    @Test
    fun theBottomBarIsOfferedOnlyOnTheStepsWithANextAction() {
        val labels =
            listOf(
                resText(R.string.flasher_btn_continue),
                resText(R.string.flasher_btn_next),
                resText(R.string.flasher_btn_start_flashing),
            )
        render()

        FlasherStep.entries.forEach { step ->
            stateFlow.value = stateAt(step)
            composeRule.waitForIdle()

            val onScreen = labels.filter { composeRule.countText(it) > 0 }
            if (step in BOTTOM_BAR_STEPS) {
                assertEquals("$step must offer exactly one next-style action", 1, onScreen.size)
            } else {
                assertEquals(
                    "$step owns no next action, so a bottom-bar button on it would offer a step that does " +
                        "not exist",
                    emptyList<String>(),
                    onScreen,
                )
            }
        }
    }

    @Test
    fun theStepIndicatorCoversOnlyTheStepsThatLeadToAFlash() {
        // Only the first four labels: flasher_step_indicator_done is the word "Done", which the completion
        // step also renders as its Done button, so it cannot prove the stepper's absence.
        val indicatorLabels =
            listOf(
                resText(R.string.flasher_step_indicator_device),
                resText(R.string.flasher_step_indicator_detect),
                resText(R.string.flasher_step_indicator_firmware),
                resText(R.string.flasher_step_indicator_flash),
            )
        render()

        stateFlow.value = stateAt(FlasherStep.DEVICE_SELECTION)
        composeRule.waitForIdle()
        assertEquals(
            "the stepper describes the whole route, so every label is on screen while it is shown",
            4,
            indicatorLabels.count { composeRule.countText(it) > 0 },
        )

        listOf(FlasherStep.FLASH_PROGRESS, FlasherStep.TNC_CONFIGURATION, FlasherStep.COMPLETE).forEach { step ->
            stateFlow.value = stateAt(step)
            composeRule.waitForIdle()
            assertEquals(
                "$step hides the stepper, and its labels are the stepper's only trace in semantics",
                0,
                indicatorLabels.count { composeRule.countText(it) > 0 },
            )
        }
    }

    @Test
    fun nextButtonIsMarkedDisabledWhileTheViewModelBlocksProceeding() {
        render(state = stateAt(FlasherStep.DEVICE_SELECTION))

        assertEquals(
            "the device-selection step names its action Continue, not Start Flashing",
            listOf(1, 0),
            listOf(
                composeRule.countText(resText(R.string.flasher_btn_continue)),
                composeRule.countText(resText(R.string.flasher_btn_start_flashing)),
            ),
        )
        composeRule.onNodeWithText(resText(R.string.flasher_btn_continue)).assertIsNotEnabled()
        assertEquals("the gate is read from the view model", 1, queries.count { it == "canProceedFromDeviceSelection" })
    }

    @Test
    fun anEnabledNextButtonHandsTheStepToTheViewModelUnderTheStepsOwnLabel() {
        firmwareGateAllows = true
        render(state = stateAt(FlasherStep.FIRMWARE_SELECTION))

        assertEquals(
            "on the firmware step the action is the flash itself",
            listOf(1, 0),
            listOf(
                composeRule.countText(resText(R.string.flasher_btn_start_flashing)),
                composeRule.countText(resText(R.string.flasher_btn_continue)),
            ),
        )
        val start = composeRule.onNodeWithText(resText(R.string.flasher_btn_start_flashing))
        start.assertIsEnabled()
        start.performClick()

        assertEquals(listOf("goToNextStep"), calls)
    }

    @Test
    fun anErrorFromTheViewModel_isShownInADialogAndClearedThroughIt() {
        render()
        stateFlow.value = FlasherUiState(error = FlashText.Raw(FAILURE_TEXT))
        composeRule.waitForIdle()

        assertEquals(1, composeRule.countText(FAILURE_TEXT))
        assertEquals(1, composeRule.countText(resText(R.string.flasher_dialog_error_title)))

        composeRule.onNodeWithText(resText(R.string.flasher_ok)).performClick()

        assertEquals(listOf("clearError"), calls)
    }

    @Test
    fun entryFlagsThePreselectedDeviceAndAFinishedTncConfigEachReachTheirOwner() {
        var completed = false
        val preselected = fakeDevice(USB_ID_SELECTED)

        render(
            state =
                FlasherUiState(
                    connectedDevices = listOf(fakeDevice(USB_ID_OTHER), preselected),
                    tncConfigComplete = true,
                ),
            onComplete = { completed = true },
            skipDetection = true,
            tncConfigOnly = true,
            preselectedUsbDeviceId = USB_ID_SELECTED,
        )

        assertTrue("a finished standalone TNC configuration must leave via onComplete", completed)
        assertEquals(
            "entry flags go to the view model, and the preselected id must pick the matching device rather " +
                "than the first in the list",
            listOf("enableSkipDetectionMode", "enableTncConfigOnlyMode", "selectDevice:$USB_ID_SELECTED"),
            calls,
        )
    }

    @Test
    fun theCompletionScreenRoutesConfigureRNodeAndDoneToTheirOwners() {
        val routes = mutableListOf<String>()
        render(
            state = stateAt(FlasherStep.COMPLETE).copy(flashResult = FlashResult.Success(deviceInfo = null)),
            onComplete = { routes += "complete" },
            onNavigateToRNodeWizard = { routes += "rnodeWizard" },
        )

        composeRule.onNodeWithText(resText(R.string.flasher_btn_configure_rnode)).performClick()
        assertEquals(
            "Configure RNode must open the RNode wizard, only the wizard, and exactly once",
            listOf("rnodeWizard"),
            routes,
        )

        composeRule.onNodeWithText(resText(R.string.flasher_btn_done)).performClick()
        assertEquals(
            "Done must finish the flow, and the two completion buttons must not share an owner",
            listOf("rnodeWizard", "complete"),
            routes,
        )
        assertEquals("neither completion button may fire a view-model action", emptyList<String>(), calls)
    }

    @Test
    fun flashAnotherGoesThroughTheViewModelRatherThanNavigating() {
        val routes = mutableListOf<String>()
        render(
            state = stateAt(FlasherStep.COMPLETE).copy(flashResult = FlashResult.Success(deviceInfo = null)),
            onComplete = { routes += "complete" },
            onNavigateBack = { routes += "back" },
        )

        composeRule.onNodeWithText(resText(R.string.flasher_btn_flash_another)).performClick()

        assertEquals(listOf("flashAnother"), calls)
        assertEquals(
            "Flash Another restarts the wizard; it must neither finish the flow nor navigate back",
            emptyList<String>(),
            routes,
        )
    }

    @Test
    fun continueAction_isDisabled_whenLoading() {
        deviceGateAllows = true
        render(state = stateAt(FlasherStep.DEVICE_SELECTION).copy(isLoading = true))

        assertEquals(
            "a loading screen must not offer an enabled Continue, even when the gate allows it",
            1,
            composeRule.countText(resText(R.string.flasher_btn_continue)),
        )
        composeRule.onNodeWithText(resText(R.string.flasher_btn_continue)).assertIsNotEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenDetecting() {
        deviceGateAllows = true
        render(state = stateAt(FlasherStep.DEVICE_SELECTION).copy(isDetecting = true))

        composeRule.onNodeWithText(resText(R.string.flasher_btn_continue)).assertIsNotEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenDownloadingFirmware() {
        deviceGateAllows = true
        render(state = stateAt(FlasherStep.DEVICE_SELECTION).copy(isDownloadingFirmware = true))

        composeRule.onNodeWithText(resText(R.string.flasher_btn_continue)).assertIsNotEnabled()
    }

    @Test
    fun hardwareBackOnTheFirstStep_leavesTheFlasher() {
        val fellThrough = armBackFallthroughSentinel()
        var navigated = false
        render(state = stateAt(FlasherStep.DEVICE_SELECTION), onNavigateBack = { navigated = true })

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertTrue("system back on the first step must leave the flasher", navigated)
        assertFalse("the screen must intercept the back press", fellThrough[0])
    }

    @Test
    fun hardwareBackOnAStepWithBack_stepsBackWhenTheViewModelAllowsIt() {
        var navigated = false
        render(state = stateAt(FlasherStep.FIRMWARE_SELECTION), onNavigateBack = { navigated = true })

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertEquals(listOf("goToPreviousStep"), calls)
        assertFalse("stepping back inside the wizard must not also leave it", navigated)
    }

    @Test
    fun hardwareBackOnAStepWithBack_leavesTheFlasherWhenTheViewModelBlocksSteppingBack() {
        goBackAllows = false
        var navigated = false
        render(state = stateAt(FlasherStep.FIRMWARE_SELECTION), onNavigateBack = { navigated = true })

        hostActivity().onBackPressedDispatcher.onBackPressed()

        assertTrue("blocked step-back must leave the flasher", navigated)
        assertEquals("a blocked step-back must fire no action", emptyList<String>(), calls)
    }

    private fun render(
        state: FlasherUiState = FlasherUiState(),
        onNavigateBack: () -> Unit = {},
        onComplete: () -> Unit = {},
        onNavigateToRNodeWizard: () -> Unit = {},
        skipDetection: Boolean = false,
        tncConfigOnly: Boolean = false,
        preselectedUsbDeviceId: Int? = null,
    ) {
        stateFlow.value = state
        stubViewModel()
        composeRule.setContent {
            MaterialTheme {
                RNodeFlasherScreen(
                    onNavigateBack = onNavigateBack,
                    onComplete = onComplete,
                    onNavigateToRNodeWizard = onNavigateToRNodeWizard,
                    skipDetection = skipDetection,
                    tncConfigOnly = tncConfigOnly,
                    preselectedUsbDeviceId = preselectedUsbDeviceId,
                    state = stateFlow.collectAsState().value,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
    }

    /**
     * Every member the screen may call, stubbed with an explicit recording answer. A member the screen starts
     * calling that is not listed here throws instead of returning a default: this list is the contract.
     */
    private fun stubViewModel() {
        calls.clear()
        queries.clear()
        every { viewModel.canGoBack() } answers {
            queries += "canGoBack"
            goBackAllows
        }
        every { viewModel.canProceedFromDeviceSelection() } answers {
            queries += "canProceedFromDeviceSelection"
            deviceGateAllows
        }
        every { viewModel.canProceedFromDetection() } answers {
            queries += "canProceedFromDetection"
            false
        }
        every { viewModel.canProceedFromFirmwareSelection() } answers {
            queries += "canProceedFromFirmwareSelection"
            firmwareGateAllows
        }
        every { viewModel.goToNextStep() } answers { calls += "goToNextStep" }
        every { viewModel.goToPreviousStep() } answers { calls += "goToPreviousStep" }
        every { viewModel.showCancelConfirmation() } answers { calls += "showCancelConfirmation" }
        every { viewModel.clearError() } answers { calls += "clearError" }
        every { viewModel.flashAnother() } answers { calls += "flashAnother" }
        every { viewModel.enableSkipDetectionMode() } answers { calls += "enableSkipDetectionMode" }
        every { viewModel.enableTncConfigOnlyMode() } answers { calls += "enableTncConfigOnlyMode" }
        every { viewModel.selectDevice(any()) } answers { calls += "selectDevice:${firstArg<UsbDeviceInfo>().deviceId}" }
    }

    private companion object {
        const val FAILURE_TEXT = "dfu-util is missing"
        const val USB_ID_SELECTED = 9
        const val USB_ID_OTHER = 7
        val BOTTOM_BAR_STEPS =
            setOf(FlasherStep.DEVICE_SELECTION, FlasherStep.DEVICE_DETECTION, FlasherStep.FIRMWARE_SELECTION)
    }
}

/** A state whose every busy flag is settled, so no step body renders an indeterminate spinner. */
private fun stateAt(step: FlasherStep): FlasherUiState =
    FlasherUiState(
        currentStep = step,
        availableFirmwareSources = listOf(FirmwareSource.Official),
        flashProgress = 45,
        flashMessage = FlashText.Raw("Writing"),
    )

private fun titleResOf(step: FlasherStep): Int =
    when (step) {
        FlasherStep.DEVICE_SELECTION -> R.string.flasher_title_rnode_flasher
        FlasherStep.DEVICE_DETECTION -> R.string.flasher_title_detecting_device
        FlasherStep.FIRMWARE_SELECTION -> R.string.flasher_title_select_firmware
        FlasherStep.FLASH_PROGRESS -> R.string.flasher_title_flashing
        FlasherStep.TNC_CONFIGURATION -> R.string.flasher_title_configure_transport
        FlasherStep.COMPLETE -> R.string.flasher_title_complete
    }

private fun fakeDevice(deviceId: Int): UsbDeviceInfo =
    UsbDeviceInfo(
        deviceId = deviceId,
        vendorId = 0x2E8A,
        productId = 0x000A,
        deviceName = "rnode-$deviceId",
        manufacturerName = "Waveshare",
        productName = "RP2040-LoRa",
        serialNumber = null,
        driverType = "cdc",
    )

private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

/**
 * Exact text matching. Absence assertions in this file cannot use `onNodeWithText` directly, because several
 * flasher labels are substrings of each other ("Continue" ⊂ "Continue Flashing", "Continue with Manual
 * Selection").
 */
private fun ComposeTestRule.countText(value: String): Int =
    onAllNodes(
        SemanticsMatcher("Text == \"$value\"") { node ->
            node.config.contains(SemanticsProperties.Text) && node.config[SemanticsProperties.Text].any { it.text == value }
        },
    ).fetchSemanticsNodes().size

private fun ComposeTestRule.countDescriptions(value: String): Int =
    onAllNodesWithContentDescription(value).fetchSemanticsNodes().size

/**
 * Register a back callback with lower precedence than anything the composition installs — the dispatcher runs
 * most-recently-added first — so it records only the presses the screen declined to intercept. Must be called
 * before the screen is mounted.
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

private fun hostActivity(): ComponentActivity =
    ActivityLifecycleMonitorRegistry
        .getInstance()
        .getActivitiesInStage(Stage.RESUMED)
        .first() as ComponentActivity
