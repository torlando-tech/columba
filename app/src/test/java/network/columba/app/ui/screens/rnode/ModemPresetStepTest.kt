package network.columba.app.ui.screens.rnode

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import network.columba.app.data.model.ModemPreset
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.viewmodel.RNodeWizardState
import network.columba.app.test.snapshotTree
import network.columba.app.viewmodel.RNodeWizardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B for [ModemPresetStep] (issue 060; no prior test file existed): every
 * card click reaches the ViewModel with the right [ModemPreset], and the
 * selection affordances (check indicator, Recommended chip) follow the pinned
 * state. The list is lazy, so rows are driven through the scroll action
 * (Wave-2 recipe, `harness-wave2-screen-rendering-recipes.md` #1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ModemPresetStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    @Test
    fun firstCardClick_selectsShortTurbo() {
        val viewModel = render(RNodeWizardState())

        composeRule.onNode(hasScrollAction()).performScrollToIndex(0)
        composeRule.onNodeWithText("Short Turbo").performClick()

        verify(exactly = 1) { viewModel.selectModemPreset(ModemPreset.SHORT_TURBO) }
        // the click consumed the row, not a scroll or a sibling
        composeRule.onNodeWithText("Short Turbo").assertIsDisplayed()
    }

    @Test
    fun lastCardClick_selectsLongSlow() {
        val viewModel = render(RNodeWizardState())

        composeRule.onNode(hasScrollAction()).performScrollToIndex(ModemPreset.entries.size - 1)
        composeRule.onNodeWithText("Long Slow").performClick()

        verify(exactly = 1) { viewModel.selectModemPreset(ModemPreset.LONG_SLOW) }
        // the click consumed the row, not a scroll or a sibling
        composeRule.onNodeWithText("Long Slow").assertIsDisplayed()
    }

    @Test
    fun defaultState_showsOneCheckIndicatorAndRecommendedChip() {
        render(RNodeWizardState())

        // exactly one Selected indicator and one Recommended chip, both on the
        // DEFAULT (Long Fast) row — scroll that row into the lazy viewport first
        composeRule.onNode(hasScrollAction())
            .performScrollToIndex(ModemPreset.entries.indexOf(ModemPreset.DEFAULT))
        val tree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertEquals(
            "exactly one Selected indicator expected in $tree",
            1,
            Regex("ContentDescription = '\\[Selected\\]'").findAll(tree).count(),
        )
        assertEquals(
            "exactly one Recommended chip expected in $tree",
            1,
            Regex("Recommended").findAll(tree).count(),
        )
    }

    @Test
    fun movedState_checkIndicatorFollowsSelection() {
        render(RNodeWizardState(selectedModemPreset = ModemPreset.LONG_SLOW))

        // Recommended is tied to the DEFAULT preset, not to the selection;
        // scroll the (lazy) DEFAULT row into view to see it
        composeRule.onNode(hasScrollAction())
            .performScrollToIndex(ModemPreset.entries.indexOf(ModemPreset.DEFAULT))
        val restTree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertEquals(
            "one Recommended chip expected at rest in $restTree",
            1,
            Regex("Recommended").findAll(restTree).count(),
        )

        composeRule.onNode(hasScrollAction()).performScrollToIndex(ModemPreset.entries.size - 1)
        val movedTree = composeRule.onAllNodes(isRoot())[0].snapshotTree()
        assertTrue(
            "Selected indicator must follow the state to the Long Slow row: $movedTree",
            movedTree.contains("ContentDescription = '[Selected]'"),
        )
    }

    private fun render(state: RNodeWizardState): RNodeWizardViewModel {
        val viewModel = mockk<RNodeWizardViewModel>()
        every { viewModel.state } returns MutableStateFlow(state)
        every { viewModel.getModemPresets() } returns ModemPreset.entries
        every { viewModel.selectModemPreset(any()) } just Runs
        composeRule.setContent {
            MaterialTheme {
                ModemPresetStep(viewModel = viewModel)
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }
}
