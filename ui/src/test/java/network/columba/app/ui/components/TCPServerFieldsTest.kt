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
import androidx.compose.ui.test.hasText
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
 * Layer B (interaction contract) for [TCPServerFields]: Robolectric over the real production composable,
 * recorder at its single seam (`onConfigUpdate`, `InterfaceConfigDialog.kt:868-871`). Existing
 * `InterfaceConfigDialogTest` cases only show that this section's captions render; every case here is the
 * other half — what leaves the section when the user edits it.
 *
 * Pinned per path: the listen IP is cleaned before it is reported (`:886-893`) — trimmed, and with an
 * `http://` / `https://` prefix stripped, exactly like the dialog's target-host field, because a bound socket
 * gets this string handed to it verbatim — while a bare address survives the same code path unchanged, which
 * is what stops an over-eager stripper from mangling `0.0.0.0`; `listenPort` is verbatim (`:913`); each
 * field's `UiMessage` renders *alongside* its explanation line, since the supporting block here is a `Column`
 * that adds the error rather than replacing the text (`:899-908`, `:919-928`) — the opposite of the SOCKS5
 * proxy fields in `TCPClientFields`; and the forwarded IFAC card carries the server-specific explanation
 * (`:940-941`, the one that speaks of authenticating inbound clients) while its three callbacks land on this
 * section's sink with every other field intact.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TCPServerFieldsTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    /** Every state the section handed to its caller, in call order. */
    private class Recorder {
        val updates = mutableListOf<InterfaceConfigState>()
    }

    /**
     * A pasted `https://` URL with padding is reported as the bare address the socket can bind (`:887-892`);
     * the whole state is compared, so the listen port and credentials that rode along are pinned too.
     */
    @Test
    fun listenIpField_stripsTheSchemeAndWhitespaceBeforeReporting() {
        val recorder = Recorder()
        renderSection(Given.copy(listenIp = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_listen_ip_label))
            .performScrollTo()
            .performTextInput(" https://10.0.0.7 ")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(listenIp = "10.0.0.7"), recorder.updates.last())
    }

    /**
     * The other side of the same cleaner: a plain wildcard address passes through untouched — including its
     * dots and leading zeros — so the stripping cannot be a general "sanitize" that eats real addresses.
     */
    @Test
    fun listenIpField_passesABareAddressThroughUnchanged() {
        val recorder = Recorder()
        renderSection(Given.copy(listenIp = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_listen_ip_label))
            .performScrollTo()
            .performTextInput("0.0.0.0")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(listenIp = "0.0.0.0"), recorder.updates.last())
    }

    /** `listenPort` is verbatim (`:913`) and the bound IP the caller already has must survive the copy. */
    @Test
    fun listenPortField_reportsTypedTextAndKeepsTheListenIp() {
        val recorder = Recorder()
        renderSection(Given.copy(listenPort = ""), recorder)

        composeRule
            .onNodeWithText(resText(R.string.iface_cfg_listen_port_label))
            .performScrollTo()
            .performTextInput("8443")

        assertEquals(1, recorder.updates.size)
        assertEquals(Given.copy(listenPort = "8443"), recorder.updates.last())
    }

    /**
     * Errors are additive in this section: each message renders next to its own explanation line, in one
     * render — the layout contract that distinguishes the server fields from the proxy fields. Both halves are
     * asserted inside the node of the field they belong to (addressed by its own value), so a message moved to
     * the other field's supporting block fails here rather than passing as "somewhere on screen".
     */
    @Test
    fun listenIpAndPortErrors_renderAlongsideTheirExplanationLines() {
        renderSection(
            Given.copy(
                listenIpError = UiMessage.Raw("Listen IP is not a valid address"),
                listenPortError = UiMessage.Raw("Listen port must be between 1 and 65534"),
            ),
        )

        composeRule.onNode(fieldReporting("0.0.0.0", "Listen IP is not a valid address")).assertIsDisplayed()
        composeRule.onNode(fieldReporting("4242", "Listen port must be between 1 and 65534")).assertIsDisplayed()
        composeRule.onNode(fieldReporting("0.0.0.0", resText(R.string.iface_cfg_listen_ip_support))).assertIsDisplayed()
        composeRule.onNode(fieldReporting("4242", resText(R.string.iface_cfg_listen_port_support))).assertIsDisplayed()
    }

    /**
     * The embedded IFAC card explains itself with the server wording (`:941`) — inbound clients authenticate
     * — rather than the generic card text or another section's variant.
     */
    @Test
    fun ifacCard_usesTheServerExplanationForInboundClients() {
        renderSection(Given)

        composeRule.onNodeWithText(resText(R.string.iface_cfg_tcp_server_ifac_description)).assertIsDisplayed()
        composeRule.onNodeWithText(resText(R.string.ifac_card_description)).assertDoesNotExist()
    }

    /**
     * The three IFAC callbacks share this section's sink in sequence: name, then passphrase, then a visibility
     * flip that negates the flag the caller held (`:937-939`) in both directions — the tap after the reveal
     * reports `false` again on an otherwise unchanged state, so a callback that forced the flag on fails on the
     * fourth report instead of passing as a "show works" check. Each report is the running state with exactly
     * one field changed.
     */
    @Test
    fun ifacCallbacks_forwardThroughTheSameSinkWithoutCrossingEachOther() {
        val recorder = Recorder()
        val initial = Given.copy(networkName = "", passphrase = "")
        renderSection(initial, recorder)

        composeRule
            .onNodeWithText(resText(R.string.ifac_card_network_name_label))
            .performScrollTo()
            .performTextInput("hub")
        composeRule
            .onNodeWithText(resText(R.string.ifac_card_passphrase_label))
            .performScrollTo()
            .performTextInput("up")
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
        assertEquals(initial.copy(networkName = "hub"), recorder.updates[0])
        assertEquals(initial.copy(networkName = "hub", passphrase = "up"), recorder.updates[1])
        assertEquals(
            initial.copy(networkName = "hub", passphrase = "up", passphraseVisible = true),
            recorder.updates[2],
        )
        assertEquals(initial.copy(networkName = "hub", passphrase = "up"), recorder.updates[3])
    }

    // ========== Rig ==========

    /**
     * The section inside a caller that feeds each report back as its own state
     * (`InterfaceConfigDialog.kt:178`), hosted in the scrolling column the dialog puts its sections in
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
                TCPServerFields(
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
     * that field's slot; a plain `onNodeWithText(message)` would be satisfied by either field.
     */
    private fun fieldReporting(
        value: String,
        message: String,
    ): SemanticsMatcher =
        SemanticsMatcher("field holding \"$value\"") { it.config.getOrNull(SemanticsProperties.EditableText)?.toString() == value }
            .and(hasText(message))

    companion object {
        /** A `TCPServer` bound on the wildcard address with credentials already typed in. */
        private val Given =
            InterfaceConfigState(
                type = "TCPServer",
                listenIp = "0.0.0.0",
                listenPort = "4242",
                networkName = "nomad",
                passphrase = "hunter2",
                passphraseVisible = false,
            )
    }
}
