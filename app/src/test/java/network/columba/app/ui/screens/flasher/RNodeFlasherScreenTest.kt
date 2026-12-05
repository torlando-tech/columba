package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.rns.host.flasher.FlashText
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.FlashResult
import network.columba.app.viewmodel.FlasherStep
import network.columba.app.viewmodel.FlasherUiState
import network.columba.app.viewmodel.FlasherViewModel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer B of the UI extraction harness for [RNodeFlasherScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1): the screen's own interaction contract,
 * rendered over the `FlasherViewModel` seam (its DI boundary — the child step composables and the
 * `Scaffold` chrome are the real production UI).
 *
 * What the screen owns, and therefore what this pins: the `TopAppBar` title per step, which step
 * shows a bottom bar and whether its primary action is enabled, the back affordance's routing
 * (leave the wizard vs. step back, and no affordance at all while flashing), the global error
 * dialog, and the three top-level navigation callbacks. Each test drives one real user action and
 * asserts the single outcome that action must produce; the child-step internals are pinned by their
 * own harness tickets, not duplicated here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RNodeFlasherScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun deviceSelection_rendersTitleAndEnabledContinue() {
        render(viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION), canProceed = true))

        composeTestRule.onNodeWithText("RNode Flasher").assertIsDisplayed()
        composeTestRule.onNodeWithText("Continue").assertIsEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenCannotProceedFromDeviceSelection() {
        render(viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION), canProceed = false))

        composeTestRule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenLoading() {
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION, isLoading = true), canProceed = true),
        )

        composeTestRule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenDetecting() {
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION, isDetecting = true), canProceed = true),
        )

        composeTestRule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun continueAction_isDisabled_whenDownloadingFirmware() {
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION, isDownloadingFirmware = true), canProceed = true),
        )

        composeTestRule.onNodeWithText("Continue").assertIsNotEnabled()
    }

    @Test
    fun continueClick_advancesViaViewModel() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION), canProceed = true)
        var advanced = false
        every { viewModel.goToNextStep() } answers { advanced = true }
        render(viewModel)

        composeTestRule.onNodeWithText("Continue").performClick()

        assertTrue("clicking Continue must advance the wizard through the ViewModel", advanced)
    }

    @Test
    fun backIconOnDeviceSelection_navigatesOutOfWizard() {
        var navigatedBack = false
        render(viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION)), onNavigateBack = { navigatedBack = true })

        composeTestRule.onNodeWithContentDescription("Back").performClick()

        assertTrue("back on the first step must leave the wizard", navigatedBack)
    }

    @Test
    fun backIconOnFirmwareStep_stepsBack_whenViewModelCanGoBack() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.FIRMWARE_SELECTION))
        every { viewModel.canGoBack() } returns true
        justRun { viewModel.goToPreviousStep() }
        var navigatedBack = false
        render(viewModel, onNavigateBack = { navigatedBack = true })

        composeTestRule.onNodeWithContentDescription("Back").performClick()

        verify(exactly = 1) { viewModel.goToPreviousStep() }
        assertFalse("a steppable step must not exit the wizard", navigatedBack)
    }

    @Test
    fun backIconOnFirmwareStep_leavesWizard_whenViewModelCannotGoBack() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.FIRMWARE_SELECTION))
        every { viewModel.canGoBack() } returns false
        var navigatedBack = false
        render(viewModel, onNavigateBack = { navigatedBack = true })

        composeTestRule.onNodeWithContentDescription("Back").performClick()

        assertTrue("with no step to return to, back must leave the wizard", navigatedBack)
    }

    @Test
    fun flashProgressStep_exposesNoBackAffordance() {
        render(viewModel(FlasherUiState(currentStep = FlasherStep.FLASH_PROGRESS)))

        composeTestRule.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun androidBackOnDeviceSelection_exitsWizard() {
        var navigatedBack = false
        render(viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION)), onNavigateBack = { navigatedBack = true })

        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()

        assertTrue("hardware back on the first step must leave the wizard", navigatedBack)
    }

    @Test
    fun androidBackDuringFlashProgress_requestsCancelConfirmation() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.FLASH_PROGRESS))
        justRun { viewModel.showCancelConfirmation() }
        var navigatedBack = false
        render(viewModel, onNavigateBack = { navigatedBack = true })

        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()

        verify(exactly = 1) { viewModel.showCancelConfirmation() }
        assertFalse("hardware back while flashing must not silently exit", navigatedBack)
    }

    @Test
    fun androidBackOnFirmwareStep_stepsBack_whenViewModelCanGoBack() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.FIRMWARE_SELECTION))
        every { viewModel.canGoBack() } returns true
        justRun { viewModel.goToPreviousStep() }
        var navigatedBack = false
        render(viewModel, onNavigateBack = { navigatedBack = true })

        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()

        verify(exactly = 1) { viewModel.goToPreviousStep() }
        assertFalse("hardware back on a steppable step must not exit the wizard", navigatedBack)
    }

    @Test
    fun androidBackOnFirmwareStep_exitsWizard_whenViewModelCannotGoBack() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.FIRMWARE_SELECTION))
        every { viewModel.canGoBack() } returns false
        var navigatedBack = false
        render(viewModel, onNavigateBack = { navigatedBack = true })

        composeTestRule.activity.onBackPressedDispatcher.onBackPressed()

        assertTrue("hardware back with no step to return to must leave the wizard", navigatedBack)
    }

    @Test
    fun globalError_showsMessageAndClearsOnOk() {
        val viewModel = viewModel(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION, error = FlashText.Raw("boom")))
        justRun { viewModel.clearError() }
        render(viewModel)

        composeTestRule.onNodeWithText("boom").assertIsDisplayed()
        composeTestRule.onNodeWithText("OK").performClick()

        verify(exactly = 1) { viewModel.clearError() }
    }

    @Test
    fun tncConfigCompleteState_invokesOnComplete() {
        var completed = false
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.TNC_CONFIGURATION, tncConfigComplete = true)),
            onComplete = { completed = true },
        )

        assertTrue("a finished standalone config must report completion", completed)
    }

    @Test
    fun completeStep_rendersResultActions_withoutWizardBar() {
        render(viewModel(FlasherUiState(currentStep = FlasherStep.COMPLETE, flashResult = FlashResult.Success(deviceInfo = null))))

        composeTestRule.onNodeWithText("Done").assertExists()
        composeTestRule.onNodeWithText("Configure RNode").assertExists()
        composeTestRule.onNodeWithText("Flash Another Device").assertExists()
        composeTestRule.onNodeWithText("Continue").assertDoesNotExist()
        composeTestRule.onNodeWithText("Start Flashing").assertDoesNotExist()
    }

    @Test
    fun completeStep_configureRNode_invokesWizardCallback() {
        var openedWizard = false
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.COMPLETE, flashResult = FlashResult.Success(deviceInfo = null))),
            onNavigateToRNodeWizard = { openedWizard = true },
        )

        composeTestRule.onNodeWithText("Configure RNode").performClick()

        assertTrue("Configure RNode must hand off to the RNode wizard", openedWizard)
    }

    @Test
    fun completeStep_done_invokesOnComplete() {
        var completed = false
        render(
            viewModel(FlasherUiState(currentStep = FlasherStep.COMPLETE, flashResult = FlashResult.Success(deviceInfo = null))),
            onComplete = { completed = true },
        )

        composeTestRule.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)

        assertTrue("Done on the complete step must finish the flow", completed)
    }

    // ========== Helpers ==========

    /**
     * Mocks only the ViewModel surface the screen reads to render [state]: the state flow and the
     * single `canProceedFrom*` predicate the bottom bar queries for the shown step. Unstubbed calls
     * fail loudly rather than being silently faked.
     */
    private fun viewModel(
        state: FlasherUiState,
        canProceed: Boolean = true,
    ): FlasherViewModel {
        val viewModel = mockk<FlasherViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        when (state.currentStep) {
            FlasherStep.DEVICE_SELECTION -> every { viewModel.canProceedFromDeviceSelection() } returns canProceed
            FlasherStep.DEVICE_DETECTION -> every { viewModel.canProceedFromDetection() } returns canProceed
            FlasherStep.FIRMWARE_SELECTION -> every { viewModel.canProceedFromFirmwareSelection() } returns canProceed
            else -> Unit
        }
        return viewModel
    }

    private fun render(
        viewModel: FlasherViewModel,
        onNavigateBack: () -> Unit = {},
        onComplete: () -> Unit = {},
        onNavigateToRNodeWizard: () -> Unit = {},
    ) {
        composeTestRule.setContent {
            RNodeFlasherScreen(
                onNavigateBack = onNavigateBack,
                onComplete = onComplete,
                onNavigateToRNodeWizard = onNavigateToRNodeWizard,
                viewModel = viewModel,
            )
        }
        composeTestRule.waitForIdle()
    }
}
