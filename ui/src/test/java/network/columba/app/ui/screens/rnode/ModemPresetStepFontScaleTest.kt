package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.WithFontScale
import network.columba.app.test.assertWithinWindow
import network.columba.app.test.withWindowHeightDp
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.ui.screens.rnode.RNodeWizardActions
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Layer C, font-scale variant for [ModemPresetStep] (issue 060): at 2x font in
 * a phone-sized window the first preset card must be within the harness window
 * at rest, and the last preset row (primary choice at the bottom of the lazy
 * list) must end up inside the window via the list's own scroll action —
 * rows below the fold are not composed, so `performScrollTo` is not available
 * (Wave-2 recipe: scroll through the LazyColumn).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModemPresetStepFontScaleTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun largeFont_keepsFirstAndLastPresetReachable() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState()
        every { viewModel.getModemPresets() } returns ModemPreset.entries
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(800) {
                    WithFontScale(2f) {
                        ModemPresetStep(state = lastRenderedState, actions = viewModel)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithText("Short Turbo")
        first.assertIsDisplayed()
        assertWithinWindow(first)

        composeRule.onNode(hasScrollAction()).performScrollToIndex(ModemPreset.entries.size - 1)
        val last = composeRule.onNodeWithText("Long Slow")
        assertWithinWindow(last)
    }
}
