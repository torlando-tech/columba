package network.columba.app.ui.components

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.InterfaceConfigState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [RNodeFields]: Robolectric over the real production composable, recorder
 * at its single seam (`onConfigUpdate`, `InterfaceConfigDialog.kt:428-431`). The section's whole design claim
 * is negative — an RNode interface has no per-interface settings in this dialog, because radio configuration
 * lives in the full RNode wizard (`:432-434`) — so it is pinned structurally: exactly two editable fields
 * exist, and the explanation the card shows is the RNode wording rather than the generic IFAC text
 * (`:444-445`).
 *
 * Per callback: `onNetworkNameChange` and `onPassphraseChange` hand back the typed text on a state that
 * preserves every other field (the radio parameters the wizard owns included, which is what makes the "only
 * IFAC here" claim safe to change later), and `onPassphraseVisibilityToggle` negates whatever flag the caller
 * held — tested in both directions inside one composition, so a migration that wrote
 * `passphraseVisible = true` in both branches fails on the second report.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RNodeFieldsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every state the section handed to its caller, in call order. */
    private class Recorder {
        val updates = mutableListOf<InterfaceConfigState>()
    }

    /**
     * The negative claim, made countable: the only editable fields this section composes are the IFAC card's
     * network name and passphrase. Radio parameters (`frequency`, `bandwidth`, `txPower`, `spreadingFactor`,
     * `codingRate`, all present on [InterfaceConfigState]) are the wizard's job, and a section that grew
     * inputs for them here would let two screens fight over one interface.
     */
    @Test
    fun section_composesOnlyTheIfacCardsTwoFields() {
        renderSection(RadioHeavy)

        composeRule.onAllNodes(hasSetTextAction()).assertCountEquals(2)
        composeRule.onNodeWithText(resText(R.string.ifac_card_header)).assertIsDisplayed()
    }

    /**
     * The card renders `iface_cfg_rnode_ifac_description` here, not the generic `ifac_card_description`
     * (`:444-445`): the RNode wording is the one that says blank is fine unless the radio network requires
     * credentials, so swapping the two would misadvise every RNode user.
     */
    @Test
    fun section_showsTheRNodeExplanationInsteadOfTheGenericIfacOne() {
        renderSection(RadioHeavy)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_rnode_ifac_description)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.ifac_card_description)).assertDoesNotExist()
    }

    /** Network name is verbatim; the passphrase and the wizard-owned radio values ride along unchanged. */
    @Test
    fun networkNameField_reportsTypedTextAndLeavesThePassphraseAndRadioAlone() {
        val recorder = Recorder()
        renderSection(RadioHeavy.copy(networkName = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.ifac_card_network_name_label))
            .performScrollTo()
            .performTextInput("field")

        assertEquals(1, recorder.updates.size)
        assertEquals(RadioHeavy.copy(networkName = "field"), recorder.updates.last())
    }

    /** The passphrase is its own edit (`:440`): the network name just shown must not be swallowed. */
    @Test
    fun passphraseField_reportsTypedTextAndKeepsTheNetworkName() {
        val recorder = Recorder()
        renderSection(RadioHeavy.copy(passphrase = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.ifac_card_passphrase_label))
            .performScrollTo()
            .performTextInput("s3cret")

        assertEquals(1, recorder.updates.size)
        assertEquals(RadioHeavy.copy(passphrase = "s3cret"), recorder.updates.last())
    }

    /**
     * The toggle is a negation, in both directions and inside one composition: from a hidden passphrase the
     * first report flips it to visible, the icon becomes "Hide passphrase", and the second report flips it
     * back to hidden. A `copy(passphraseVisible = true)` would satisfy the first and fail the second.
     */
    @Test
    fun visibilityToggle_negatesTheFlagTheCallerHeldInBothDirections() {
        val recorder = Recorder()
        renderSection(RadioHeavy, recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.ifac_card_show_passphrase))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithContentDescription(resText(R.string.ifac_card_hide_passphrase))
            .performScrollTo()
            .performClick()

        assertEquals(2, recorder.updates.size)
        assertEquals(true, recorder.updates[0].passphraseVisible)
        assertEquals(false, recorder.updates[1].passphraseVisible)
        assertEquals(RadioHeavy, recorder.updates[1])
    }

    /**
     * A caller that already holds a visible passphrase must be told the opposite up front: the icon offered is
     * "Hide passphrase", i.e. the control reflects `passphraseVisible` instead of its own memory.
     */
    @Test
    fun alreadyVisiblePassphrase_offersTheHideActionAndFirstTapTurnsItOff() {
        val recorder = Recorder()
        renderSection(RadioHeavy.copy(passphraseVisible = true), recorder)

        composeRule
            .onNodeWithContentDescription(resText(R.string.ifac_card_hide_passphrase))
            .performScrollTo()
            .performClick()

        assertEquals(1, recorder.updates.size)
        assertEquals(RadioHeavy.copy(passphraseVisible = false), recorder.updates.last())
    }

    // ========== Rig ==========

    /**
     * The section inside a caller that feeds each report back as its own state
     * (`InterfaceConfigDialog.kt:180`), so the visibility flip is observable as two successive reports from
     * one composition.
     */
    private fun renderSection(
        initial: InterfaceConfigState,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            var state by remember { mutableStateOf(initial) }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                RNodeFields(
                    configState = state,
                    onConfigUpdate = { updated ->
                        recorder.updates += updated
                        state = updated
                    },
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun resText(id: Int): String = ApplicationProvider.getApplicationContext<Application>().getString(id)

    companion object {
        /**
         * An RNode interface whose radio and connection fields are all populated, so a report that clobbered
         * one of them — or a section that rendered one of them as an input — cannot hide behind defaults.
         */
        private val RadioHeavy =
            InterfaceConfigState(
                type = "RNode",
                connectionMode = "classic",
                targetDeviceName = "RNode-7",
                frequency = "915000000",
                bandwidth = "125000",
                txPower = "7",
                spreadingFactor = "7",
                codingRate = "5",
                networkName = "nomad",
                passphrase = "hunter2",
                passphraseVisible = false,
            )
    }
}
