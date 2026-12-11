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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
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
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [TCPClientFields]: Robolectric over the real production composable,
 * recorder at its single seam (`onConfigUpdate`, `InterfaceConfigDialog.kt:320-323`). Everything the section
 * can do is hand back a modified copy of the caller's state — target port, the SOCKS5 gate and its two
 * fields, and the three IFAC callbacks it forwards into `IfacConfigCard` (`:341-350`) — so the recorder plus
 * a hoisted caller state is the entire observable surface.
 *
 * Pinned per path: the proxy host is the one field here that edits the user's text before reporting it
 * (`host.trim()`, `:381`), unlike the port fields and the IFAC fields next to it, which are verbatim — the
 * asymmetry is asserted by giving each field surrounding spaces or by name; the proxy host/port errors
 * *replace* their support lines (the `if (error != null)` inside each `supportingText`, `:388-399`,
 * `:410-421`), which is the opposite of the BLE section, where the error is added to the column; and
 * `AnimatedVisibility` (`:376`) means a disabled proxy composes no proxy fields at all rather than rendering
 * them empty, so `assertDoesNotExist` is the honest assertion and it also proves the switch is what gates
 * them.
 *
 * The IFAC trio is asserted as a sequence against the running state (`updates[0]`, `[1]`, `[2]`) rather than
 * three independent renders: the point is that the three sinks never cross — the visibility toggle in
 * particular must negate the caller's flag (`:348`), not set a constant.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TCPClientFieldsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every state the section handed to its caller, in call order. */
    private class Recorder {
        val updates = mutableListOf<InterfaceConfigState>()
    }

    /**
     * `targetPort` forwards the typed text (`:332`) and the IFAC credentials plus the proxy settings survive
     * the copy — the whole state is compared, so a dropped sibling is a failure.
     */
    @Test
    fun targetPortField_reportsTypedTextAndLeavesCredentialsAndProxyAlone() {
        val recorder = Recorder()
        renderSection(ProxyOff.copy(targetPort = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_target_port_label))
            .performScrollTo()
            .performTextInput("12345")

        assertEquals(1, recorder.updates.size)
        assertEquals(ProxyOff.copy(targetPort = "12345"), recorder.updates.last())
    }

    /**
     * With the proxy off, neither proxy field exists in the tree (`AnimatedVisibility`, `:376`) — not empty,
     * not disabled: gone — and the only toggle in the section reads off, so there is exactly one switch to
     * reach this state.
     */
    @Test
    fun proxyDisabled_composesNeitherProxyFieldAndShowsTheSwitchOff() {
        renderSection(ProxyOff)

        composeRule.onNode(isToggleable()).assertIsOff()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_proxy_host_label)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_proxy_port_label)).assertDoesNotExist()
    }

    /**
     * Flipping the switch reports `socksProxyEnabled = true` on a state that still carries the host, port and
     * credentials from the caller (`:372`), and the switch itself follows the fed-back state.
     */
    @Test
    fun togglingTheProxySwitch_reportsEnabledAndChangesNothingElse() {
        val recorder = Recorder()
        renderSection(ProxyOff, recorder)

        composeRule.onNode(isToggleable()).performScrollTo().performClick()

        assertEquals(1, recorder.updates.size)
        assertEquals(ProxyOff.copy(socksProxyEnabled = true), recorder.updates.last())
        composeRule.onNode(isToggleable()).assertIsOn()
    }

    /**
     * With the proxy on, both fields exist and carry the caller's values — the counterpart half of the
     * `AnimatedVisibility` gate that the disabled test cannot express.
     */
    @Test
    fun proxyEnabled_composesBothProxyFieldsWithTheCallersValues() {
        renderSection(ProxyOn)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_proxy_host_label))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("127.0.0.1").performScrollTo().assertIsDisplayed()
        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_proxy_port_label))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("9050").performScrollTo().assertIsDisplayed()
    }

    /**
     * The host is trimmed on the way out (`:380-382`): the caller is handed `10.0.0.1`, never the
     * surrounding spaces, and the re-rendered field agrees — a stored `" 10.0.0.1"` would be an address the
     * SOCKS5 client cannot resolve.
     */
    @Test
    fun proxyHostField_trimsSurroundingWhitespaceBeforeReporting() {
        val recorder = Recorder()
        renderSection(ProxyOn.copy(socksProxyHost = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_proxy_host_label))
            .performScrollTo()
            .performTextInput("  10.0.0.1  ")

        assertEquals(1, recorder.updates.size)
        assertEquals(ProxyOn.copy(socksProxyHost = "10.0.0.1"), recorder.updates.last())
        composeRule.onNodeWithText("10.0.0.1").performScrollTo().assertIsDisplayed()
    }

    /** The port, by contrast, is verbatim (`:404`) — and the trimmed host next to it must survive. */
    @Test
    fun proxyPortField_reportsTypedTextAndKeepsTheProxyHost() {
        val recorder = Recorder()
        renderSection(ProxyOn.copy(socksProxyPort = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_proxy_port_label))
            .performScrollTo()
            .performTextInput("9150")

        assertEquals(1, recorder.updates.size)
        assertEquals(ProxyOn.copy(socksProxyPort = "9150"), recorder.updates.last())
    }

    /**
     * An error on either proxy field replaces that field's explanatory line (`:388-399`, `:410-421`) — the
     * opposite of the BLE section's additive column — so both support lines are asserted absent here, which is
     * what distinguishes the two error layouts. Each message is additionally asserted inside the node of the
     * field that owns it, addressed by its own value, so an error rendered under the wrong field fails here.
     */
    @Test
    fun proxyFieldErrors_replaceTheExplanationLinesTheyBelongTo() {
        renderSection(
            ProxyOn.copy(
                socksProxyHostError = UiMessage.Raw("Proxy host is required"),
                socksProxyPortError = UiMessage.Raw("Proxy port must be between 1 and 65534"),
            ),
        )

        composeRule
            .onNode(fieldReporting("127.0.0.1", "Proxy host is required"))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule
            .onNode(fieldReporting("9050", "Proxy port must be between 1 and 65534"))
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_proxy_host_support)).assertDoesNotExist()
        composeRule.onNodeWithText(resText(R.string.iface_cfg_proxy_port_support)).assertDoesNotExist()
    }

    /**
     * The three IFAC sinks are wired to this one state object, in sequence: the network name report keeps the
     * passphrase and proxy settings, the passphrase report keeps the name just typed, and the visibility toggle
     * negates the flag the caller held (`:347-349`) in both directions — the tap that follows the reveal
     * reports `false` again on an otherwise unchanged state, so a callback that forced the flag on fails on the
     * fourth report instead of passing as a "show works" check.
     */
    @Test
    fun ifacCallbacks_forwardThroughTheSameSinkWithoutCrossingEachOther() {
        val recorder = Recorder()
        val initial = ProxyOn.copy(networkName = "", passphrase = "")
        renderSection(initial, recorder)

        composeRule
            .onNodeWithText(resText(R.string.ifac_card_network_name_label))
            .performScrollTo()
            .performTextInput("aurora")
        composeRule
            .onNodeWithText(resText(R.string.ifac_card_passphrase_label))
            .performScrollTo()
            .performTextInput("s3cret")
        composeRule
            .onNodeWithContentDescription(resText(R.string.ifac_card_show_passphrase))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule
            .onNodeWithContentDescription(resText(R.string.ifac_card_hide_passphrase))
            .performScrollTo()
            .performClick()

        assertEquals(4, recorder.updates.size)
        assertEquals(initial.copy(networkName = "aurora"), recorder.updates[0])
        assertEquals(initial.copy(networkName = "aurora", passphrase = "s3cret"), recorder.updates[1])
        assertEquals(
            initial.copy(networkName = "aurora", passphrase = "s3cret", passphraseVisible = true),
            recorder.updates[2],
        )
        assertEquals(initial.copy(networkName = "aurora", passphrase = "s3cret"), recorder.updates[3])
    }

    // ========== Rig ==========

    /**
     * The section inside a caller that feeds each report back as its own state
     * (`InterfaceConfigDialog.kt:177`), hosted in the scrolling column the dialog puts its sections in
     * (`:78-84`) so `performScrollTo()` can bring a control into the rig's viewport the way it does in
     * production, instead of injecting a tap at coordinates the phone-sized window does not show.
     */
    private fun renderSection(
        initial: InterfaceConfigState,
        recorder: Recorder = Recorder(),
    ) {
        composeRule.setContent {
            var state by remember { mutableStateOf(initial) }
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                TCPClientFields(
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

    /**
     * The text field whose current text is [value] *and* which reports [message] as its own supporting text.
     * M3 merges a field's supporting text into the field's semantics node, so this pair pins the message to
     * that field's slot; a plain `onNodeWithText(message)` would be satisfied by either proxy field.
     */
    private fun fieldReporting(
        value: String,
        message: String,
    ): SemanticsMatcher =
        SemanticsMatcher("field holding \"$value\"") { it.config.getOrNull(SemanticsProperties.EditableText)?.toString() == value }
            .and(hasText(message))

    companion object {
        /** A `TCPClient` with credentials typed in and the SOCKS5 proxy switched off. */
        private val ProxyOff =
            InterfaceConfigState(
                type = "TCPClient",
                targetHost = "relay.example",
                targetPort = "4242",
                networkName = "nomad",
                passphrase = "hunter2",
                passphraseVisible = false,
                socksProxyEnabled = false,
                socksProxyHost = "127.0.0.1",
                socksProxyPort = "9050",
            )

        /** The same interface with the proxy enabled, so its two fields are composed. */
        private val ProxyOn = ProxyOff.copy(socksProxyEnabled = true)
    }
}
