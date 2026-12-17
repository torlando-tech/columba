package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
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
 * Layer C, short-landscape variant for [ModemPresetStep] (issue 060): in a
 * 640x320 window the first preset card must be inside the harness window, and
 * the last preset row must reach it through the list's own scroll action. The
 * short-screen *device* shape is pinned with the class-level qualifier per
 * `ComposeUiHarness.withWindowHeightDp`'s Robolectric caveat.
 * `@GraphicsMode(NATIVE)` gives real text measurement — the legacy renderer
 * stubs glyph widths, so wrapped text would occupy the wrong space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w640dp-h320dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModemPresetStepLandscapeTest {
    private var lastRenderedState = RNodeWizardState()

    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun shortLandscape_keepsPresetListScrollableToLastRow() {
        val viewModel = mockk<RNodeWizardActions>()
        lastRenderedState = RNodeWizardState()
        every { viewModel.getModemPresets() } returns ModemPreset.entries
        composeRule.setContent {
            MaterialTheme {
                withWindowHeightDp(320) {
                    ModemPresetStep(state = lastRenderedState, actions = viewModel)
                }
            }
        }
        composeRule.waitForIdle()

        val first = composeRule.onNodeWithText("Short Turbo")
        assertWithinWindow(first)

        composeRule.onNode(hasScrollAction()).performScrollToIndex(ModemPreset.entries.size - 1)
        val last = composeRule.onNodeWithText("Long Slow")
        assertWithinWindow(last)
    }
}
