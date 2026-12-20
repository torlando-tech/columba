package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.rns.api.model.InterfaceMode
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfaceModeSelector]: Robolectric over the real production composable
 * (`InterfaceConfigDialog.kt:501-589`). Its inputs are `selectedMode` and `onModeChange`; everything else is
 * derived from the `InterfaceMode` enum and strings.xml, so the contract is exactly: show the mode the caller
 * holds, explain it, and hand the caller the enum's `value` for whatever it picks.
 *
 * Three render arms are pinned, because each is a different saved-config outcome
 * (`:523-531`): a known mode renders its label and its own explanation; an imported mode outside
 * `InterfaceMode` must be shown *verbatim* - the comment there says it is deliberate, so "what you see is
 * what gets saved" instead of silently normalising to Full, and the explanation drops to the
 * `interface_mode_desc_unknown` line; blank mode shows the first enum label (the field is never empty) while
 * the explanation is the unknown one - an asymmetry between the two lines that only this test captures, and
 * exactly the kind of thing an extraction "tidies" into a bug.
 *
 * The option list comes from `InterfaceMode.entries`, so the open menu is counted rather than enumerated by
 * hand: one click target collapsed (the anchored field), seven open (six items plus the field's own value),
 * and back to one after a pick, which is the `expanded = false` inside each item's `onClick` (`:574`).
 * Choosing an item must hand over `mode` - the `"boundary"` value, never the display label - since
 * `InterfaceConfigDialog.kt:199-202` writes that string straight into the config that RNS parses; the label
 * carries parenthesised prose that would be persisted into the config RNS parses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceModeSelectorTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context = ApplicationProvider.getApplicationContext<Application>()

    /** Live argument for the recomposition test; the other tests render constants. */
    private val liveMode = mutableStateOf(InterfaceMode.FULL.value)

    private class Recorder {
        val modes = mutableListOf<String>()
    }

    // ========== Displayed state ==========

    /**
     * A known mode renders its own label in the field and its own explanation below it, and no other mode's
     * explanation leaks in.
     */
    @Test
    fun knownModeShowsItsOwnLabelAndItsOwnExplanation() {
        render(InterfaceMode.GATEWAY.value, Recorder())

        composeRule.onNodeWithText(label(InterfaceMode.GATEWAY)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_gateway)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_full)).assertDoesNotExist()
    }

    /**
     * An imported mode the enum does not know is displayed exactly as stored
     * (`InterfaceConfigDialog.kt:527-529`): normalising it to the first entry would show the user one thing
     * and save another. The explanation is the "not recognized" line, not Full's.
     */
    @Test
    fun importedModeOutsideTheEnumIsShownVerbatimWithTheUnknownExplanation() {
        render("legacy_flavour", Recorder())

        composeRule.onNodeWithText("legacy_flavour").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_unknown)).assertIsDisplayed()
        composeRule.onNodeWithText(label(InterfaceMode.FULL)).assertDoesNotExist()
    }

    /**
     * Blank is neither known nor imported: the field falls back to the first enum entry's label
     * (`:530`) while the explanation arm resolves to `null` -> the unknown text (`:544`). Two different
     * fallbacks in one widget, pinned together so a future "consistency" fix cannot silently change only
     * one of them.
     */
    @Test
    fun blankModeFallsBackToTheFirstLabelButKeepsTheUnknownExplanation() {
        render("", Recorder())

        composeRule.onNodeWithText(label(InterfaceMode.FULL)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_unknown)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_full)).assertDoesNotExist()
    }

    // ========== Menu ==========

    /**
     * Collapsed, the selector's only click target is the anchored field. Opening it lists every
     * `InterfaceMode` entry once - the count includes the field's own value, which is why six options make
     * seven nodes - and no stray rows appear.
     */
    @Test
    fun openingTheFieldListsEveryInterfaceModeOnce() {
        render(InterfaceMode.GATEWAY.value, Recorder())

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)

        composeRule.onNode(hasClickAction()).performClick()

        composeRule.onAllNodes(hasClickAction()).assertCountEquals(InterfaceMode.entries.size + 1)
        InterfaceMode.entries.forEach { mode ->
            // Gateway is the field's own value, so it reads twice once the menu is open; every other label
            // exists once. Counting distinguishes "listed once" from "listed twice".
            val expected = if (mode == InterfaceMode.GATEWAY) 2 else 1
            composeRule.onAllNodesWithText(label(mode)).assertCountEquals(expected)
        }
    }

    /**
     * Picking an option hands the caller the enum `value`, never the label, and closes the menu - the two
     * halves of `:572-575`. The selected mode is still `"gateway"` in this rig because the caller owns the
     * state, which is also why the field keeps showing Gateway until the caller echoes the change back.
     */
    @Test
    fun pickingAnOptionHandsOverTheModeValueNotTheLabelAndClosesTheMenu() {
        val recorder = Recorder()
        render(InterfaceMode.GATEWAY.value, recorder)

        composeRule.onNode(hasClickAction()).performClick()
        composeRule.onNodeWithText(label(InterfaceMode.BOUNDARY)).performClick()

        assertEquals(listOf(InterfaceMode.BOUNDARY.value), recorder.modes)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_gateway)).assertIsDisplayed()
    }

    // ========== Recomposition ==========

    /**
     * The label and the explanation both follow `selectedMode` inside one composition, and no callback fires
     * on the way: the RNode wizard and the TCP client wizard each hold this value in their own step state
     * (`ReviewConfigStep.kt:514`, `ReviewConfigureStep.kt:195`), so the selector must be a function of the
     * parameter rather than of a latched first render.
     */
    @Test
    fun callerSideModeChangeMovesBothTheLabelAndTheExplanationWithoutAnyCallback() {
        liveMode.value = InterfaceMode.FULL.value
        val recorder = Recorder()
        composeRule.setContent {
            MaterialTheme {
                InterfaceModeSelector(
                    selectedMode = liveMode.value,
                    onModeChange = { recorder.modes += it },
                )
            }
        }

        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_full)).assertIsDisplayed()

        liveMode.value = InterfaceMode.INTERNAL.value

        composeRule.onNodeWithText(label(InterfaceMode.INTERNAL)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_internal)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.interface_mode_desc_full)).assertDoesNotExist()
        assertEquals(emptyList<String>(), recorder.modes)
    }

    // ========== Rig ==========

    private fun render(
        selectedMode: String,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceModeSelector(
                    selectedMode = selectedMode,
                    onModeChange = { recorder.modes += it },
                )
            }
        }
        composeRule.waitForIdle()
    }

    /** The display label of [mode], from the same resource the selector's own mapping reads. */
    private fun label(mode: InterfaceMode): String =
        context.getString(
            when (mode) {
                InterfaceMode.FULL -> R.string.interface_mode_full
                InterfaceMode.GATEWAY -> R.string.interface_mode_gateway
                InterfaceMode.ACCESS_POINT -> R.string.interface_mode_access_point
                InterfaceMode.ROAMING -> R.string.interface_mode_roaming
                InterfaceMode.BOUNDARY -> R.string.interface_mode_boundary
                InterfaceMode.INTERNAL -> R.string.interface_mode_internal
            },
        )
}
