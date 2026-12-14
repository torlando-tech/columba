package network.columba.app.ui.screens.flasher

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.snapshotAllWindows
import network.columba.app.viewmodel.FlashResult
import network.columba.app.viewmodel.FlasherStep
import network.columba.app.viewmodel.FlasherUiState
import network.columba.app.viewmodel.FlasherViewModel
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Layer A of the UI extraction harness for [RNodeFlasherScreen]
 * (`.scratch/ui-extraction-harness/plan-harness.md` §1).
 *
 * The screen is a six-step wizard driven entirely by `viewModel.state`; its own chrome — the
 * per-step `TopAppBar` title, the step indicator, the bottom Next/Continue bar and which step
 * composable fills the body — is what a refactor can silently break while every node-existence
 * assertion in [RNodeFlasherScreenTest] stays green. One golden per distinct wizard chrome
 * shape, rendered over the ViewModel seam (the screen's DI boundary; nothing inside the UI is
 * stubbed — the child step composables are the real production ones).
 *
 * The four goldens are the chrome branches the screen itself switches on: the first step
 * (device selection, with its Continue bar), the firmware step (Start-Flashing bar), the
 * flashing step (no bar, no back affordance), and the complete step (Close affordance,
 * no bar). The step indicator's presence/absence is part of the recorded tree.
 *
 * Note: the `FlasherStepIndicator` drawn inside these goldens has known defects — its per-row state
 * is paint-only and the TNC row never marks complete (see
 * `findings/flasher-step-indicator-state-is-paint-only.md`). The goldens pin that current behaviour
 * deliberately ("characterize the bug, don't fix it"); they are a regression net for the wizard
 * chrome, not a claim that the indicator is correct.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RNodeFlasherScreenSemanticsTest {
    private var lastRenderedState = FlasherUiState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val composeTestRule get() = composeRule

    @Test
    fun deviceSelection_recordsTitleIndicatorAndContinueBar() {
        render(viewModelFor(FlasherUiState(currentStep = FlasherStep.DEVICE_SELECTION), canProceed = true))

        val tree = composeTestRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "RNodeFlasherScreen-deviceSelection",
            state = "device-selection step, no devices, Continue enabled",
            tree = tree,
        )
        assertTrue("title missing:\n$tree", tree.contains("Text = '[RNode Flasher]'"))
        assertTrue("Continue action missing:\n$tree", tree.contains("Text = '[Continue]'"))
    }

    @Test
    fun firmwareSelection_recordsStartFlashingBar() {
        render(viewModelFor(FlasherUiState(currentStep = FlasherStep.FIRMWARE_SELECTION), canProceed = true))

        val tree = composeTestRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "RNodeFlasherScreen-firmwareSelection",
            state = "firmware-selection step, firmware sources still loading, Start-Flashing enabled",
            tree = tree,
        )
        assertTrue("title missing:\n$tree", tree.contains("Text = '[Select Firmware]'"))
        assertTrue("start action missing:\n$tree", tree.contains("Text = '[Start Flashing]'"))
    }

    @Test
    fun flashProgress_recordsBarlessFlashingChrome() {
        render(viewModelFor(FlasherUiState(currentStep = FlasherStep.FLASH_PROGRESS)))

        val tree = composeTestRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "RNodeFlasherScreen-flashProgress",
            state = "flash-progress step, idle progress, no bottom bar",
            tree = tree,
        )
        assertTrue("flashing title missing:\n$tree", tree.contains("Text = '[Flashing...]'"))
        assertTrue(
            "the flashing step must not expose a Continue/Start action:\n$tree",
            !tree.contains("Text = '[Continue]'") && !tree.contains("Text = '[Start Flashing]'"),
        )
    }

    @Test
    fun complete_recordsCloseAffordanceAndResultActions() {
        render(
            viewModelFor(
                FlasherUiState(
                    currentStep = FlasherStep.COMPLETE,
                    flashResult = FlashResult.Success(deviceInfo = null),
                ),
            ),
        )

        val tree = composeTestRule.snapshotAllWindows()
        assertSemanticsSnapshot(
            name = "RNodeFlasherScreen-complete",
            state = "complete step, success result with no device info, Close affordance",
            tree = tree,
        )
        assertTrue("title missing:\n$tree", tree.contains("Text = '[Complete]'"))
        assertTrue("close affordance missing:\n$tree", tree.contains("ContentDescription = '[Close]'"))
    }

    // ========== Helpers ==========

    private fun render(viewModel: FlasherViewModel) {
        composeTestRule.setContent {
            RNodeFlasherScreen(onNavigateBack = {}, onComplete = {}, state = lastRenderedState, actions = viewModel)
        }
        composeTestRule.waitForIdle()
    }

    /**
     * Mocks only the ViewModel seam the screen reads to render [state]: the state flow, plus the
     * one `canProceedFrom*` predicate the bottom bar queries for the current step. Everything
     * else stays unstubbed so an unexpected call fails loudly rather than being silently faked.
     */
    private fun viewModelFor(
        state: FlasherUiState,
        canProceed: Boolean = false,
    ): FlasherViewModel {
        val viewModel = mockk<FlasherViewModel>()
        lastRenderedState = state
        when (state.currentStep) {
            FlasherStep.DEVICE_SELECTION -> every { viewModel.canProceedFromDeviceSelection() } returns canProceed
            FlasherStep.DEVICE_DETECTION -> every { viewModel.canProceedFromDetection() } returns canProceed
            FlasherStep.FIRMWARE_SELECTION -> every { viewModel.canProceedFromFirmwareSelection() } returns canProceed
            else -> Unit
        }
        return viewModel
    }

    private fun assertSemanticsSnapshot(
        name: String,
        state: String,
        tree: String,
    ) {
        val file = File(semanticsDir(), "$name.txt")
        val rendered = "# $state\n${tree.trim()}\n"
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.writeText(rendered)
            throw AssertionError(
                "Recorded new semantics snapshot ${file.path}. Review that it carries the " +
                    "texts, click labels and states you expect, then re-run.",
            )
        }
        org.junit.Assert.assertEquals(
            "Semantics drift in $name (recorded in ${file.path}; re-record only for an " +
                "intentional change):\n$rendered",
            file.readText(),
            rendered,
        )
    }

    private fun semanticsDir(): File {
        var dir = File("").absoluteFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile
        }
        return File(dir, "app/src/test/resources/semantics")
    }
}
