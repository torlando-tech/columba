package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.viewmodel.RNodeWizardViewModel
import network.columba.app.viewmodel.RegionLimits
import network.columba.app.viewmodel.UiMessage
import network.columba.app.viewmodel.WizardStep
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [RNodeWizardScreen] (issue 061): the screen↔ViewModel contract the
 * existing [RNodeWizardCompletionTest] does not cover — the preselection
 * arguments (USB device applied only with the full argument set, LoRa params),
 * transport-mode activation, which action the bottom bar triggers per step
 * (Next / Save / Enable Transport), the guarded disabled case, and the two
 * error dialogs (save + transport) with their clear callbacks.
 *
 * The ViewModel is the seam (strict `mockk`, every composition-reachable call
 * stubbed explicitly per the NoRelaxedMocks rule); the screen under test is
 * real. Step rendering itself is characterized by the goldens in
 * [RNodeWizardScreenSemanticsTest].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeWizardScreenTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun usbPreselect_completeArguments_callsPreselectUsbDevice() {
        val viewModel = wizardViewModel(RNodeWizardState())

        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    preselectedConnectionType = "usb",
                    preselectedUsbDeviceId = 7,
                    preselectedUsbVendorId = 1001,
                    preselectedUsbProductId = 1002,
                    preselectedUsbDeviceName = "ch341",
                    onNavigateBack = {},
                    onComplete = {},
                    state = lastRenderedState,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.preselectUsbDevice(7, 1001, 1002, "ch341") }
        composeRule.onNodeWithText("Select RNode Device").assertIsDisplayed()
    }

    @Test
    fun usbPreselect_incompleteArguments_doesNotPreselect() {
        val viewModel = wizardViewModel(RNodeWizardState())

        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    preselectedConnectionType = "usb",
                    preselectedUsbDeviceId = 7,
                    onNavigateBack = {},
                    onComplete = {},
                    state = lastRenderedState,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        verify(exactly = 0) { viewModel.preselectUsbDevice(any(), any(), any(), any()) }
        // the wizard still boots normally on the incomplete preselection
        composeRule.onNodeWithText("Select RNode Device").assertIsDisplayed()
    }

    @Test
    fun loraPreselect_setsInitialRadioParams() {
        val viewModel = wizardViewModel(RNodeWizardState())

        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    preselectedLoraFrequency = 868_000_000L,
                    preselectedLoraBandwidth = 125,
                    onNavigateBack = {},
                    onComplete = {},
                    state = lastRenderedState,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.setInitialRadioParams(868_000_000L, 125, null, null) }
        composeRule.onNodeWithText("Select RNode Device").assertIsDisplayed()
    }

    @Test
    fun transportMode_argument_activatesTransportModeOnTheViewModel() {
        val viewModel = wizardViewModel(RNodeWizardState())

        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    transportMode = true,
                    onNavigateBack = {},
                    onComplete = {},
                    state = lastRenderedState,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()

        verify(exactly = 1) { viewModel.enableTransportMode() }
        composeRule.onNodeWithText("Select RNode Device").assertIsDisplayed()
    }

    @Test
    fun nextButtonOnDiscoveryStep_advancesStep() {
        val viewModel = wizardViewModel(RNodeWizardState(), canProceed = true)
        render(viewModel)

        composeRule.onNodeWithText("Next").performClick()

        verify(exactly = 1) { viewModel.goToNextStep() }
        composeRule.onNodeWithText("Next").assertIsDisplayed()
    }

    @Test
    fun actionButton_whenCannotProceed_clickDoesNotAdvance() {
        val viewModel = wizardViewModel(RNodeWizardState(), canProceed = false)
        render(viewModel)

        composeRule.onNodeWithText("Next").performClick()

        // disabled state is visible through semantics, not just the ignored click
        composeRule.onNodeWithText("Next").assertIsNotEnabled()
        verify(exactly = 0) { viewModel.goToNextStep() }
        verify(exactly = 0) { viewModel.saveConfiguration() }
    }

    @Test
    fun saveButtonOnReviewStep_savesConfiguration() {
        val state = RNodeWizardState(currentStep = WizardStep.REVIEW_CONFIGURE)
        val viewModel = wizardViewModel(state, canProceed = true)
        render(viewModel)

        composeRule.onNodeWithText("Save").performClick()

        verify(exactly = 1) { viewModel.saveConfiguration() }
        verify(exactly = 0) { viewModel.applyTransportMode() }
        composeRule.onNodeWithText("Review Settings").assertIsDisplayed()
    }

    @Test
    fun enableTransportButtonOnReviewStep_appliesTransportMode() {
        val state =
            RNodeWizardState(
                currentStep = WizardStep.REVIEW_CONFIGURE,
                transportMode = true,
            )
        val viewModel = wizardViewModel(state, canProceed = true)
        render(viewModel)

        composeRule.onNodeWithText("Enable Transport").performClick()

        verify(exactly = 1) { viewModel.applyTransportMode() }
        verify(exactly = 0) { viewModel.saveConfiguration() }
        composeRule.onNodeWithText("Review Transport Config").assertIsDisplayed()
    }

    @Test
    fun saveErrorDialog_showsErrorAndOkClearsIt() {
        val state = RNodeWizardState(saveError = UiMessage.Raw("flash failed"))
        val viewModel = wizardViewModel(state)
        render(viewModel)

        composeRule.onNodeWithText("Error").assertIsDisplayed()
        composeRule.onNodeWithText("flash failed").assertIsDisplayed()

        composeRule.onNodeWithText("OK").performClick()

        verify(exactly = 1) { viewModel.clearSaveError() }
    }

    @Test
    fun transportConfigErrorDialog_showsErrorAndOkClearsIt() {
        val state = RNodeWizardState(transportConfigError = UiMessage.Raw("KISS timeout"))
        val viewModel = wizardViewModel(state)
        render(viewModel)

        composeRule.onNodeWithText("Transport Configuration Failed").assertIsDisplayed()
        composeRule.onNodeWithText("KISS timeout").assertIsDisplayed()

        composeRule.onNodeWithText("OK").performClick()

        verify(exactly = 1) { viewModel.clearTransportConfigError() }
    }

    private fun render(viewModel: RNodeWizardViewModel) {
        composeRule.setContent {
            MaterialTheme {
                RNodeWizardScreen(
                    onNavigateBack = {},
                    onComplete = {},
                    state = lastRenderedState,
                    actions = viewModel,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(1000)
        composeRule.waitForIdle()
    }

    /**
     * Strict ViewModel double: every call the wizard steps make during
     * composition for the given [state] is stubbed explicitly (NoRelaxedMocks);
     * handler methods need no stub — composition only invokes them on clicks
     * these tests do not reach.
     */
    private fun wizardViewModel(
        state: RNodeWizardState,
        canProceed: Boolean = false,
    ): RNodeWizardViewModel {
        val viewModel = mockk<RNodeWizardViewModel>()
        every { viewModel.blePermissionsGranted() } returns false
        lastRenderedState = state
        every { viewModel.goToNextStep() } just Runs
        every { viewModel.saveConfiguration() } just Runs
        every { viewModel.applyTransportMode() } just Runs
        every { viewModel.enableTransportMode() } just Runs
        every { viewModel.clearSaveError() } just Runs
        every { viewModel.clearTransportConfigError() } just Runs
        every { viewModel.preselectUsbDevice(any(), any(), any(), any()) } just Runs
        every { viewModel.setInitialRadioParams(any(), any(), any(), any()) } just Runs
        every { viewModel.canProceed() } returns canProceed
        if (state.currentStep == WizardStep.REVIEW_CONFIGURE) {
            every { viewModel.getEffectiveDeviceName() } returns UiMessage.Raw("RNode LoRa")
            every { viewModel.getConnectionTypeString() } returns UiMessage.Raw("Bluetooth")
            every { viewModel.getRegionLimits() } returns
                RegionLimits(
                    maxTxPower = 27,
                    minFrequency = 902_000_000L,
                    maxFrequency = 928_000_000L,
                    dutyCycle = 100,
                )
            every { viewModel.getFrequencyForSlot(any()) } returns 915_000_000L
            every { viewModel.isTcpMode() } returns false
            every { viewModel.isUsbMode() } returns false
        }
        return viewModel
    }
}
