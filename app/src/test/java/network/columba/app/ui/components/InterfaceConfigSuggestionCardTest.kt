package network.columba.app.ui.components

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.data.config.InterfaceConfigCodec
import network.columba.app.rns.api.model.InterfaceConfig
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Layer B (interaction contract) for [InterfaceConfigSuggestionCard]: Robolectric over the real production
 * composable (`InterfaceConfigImportDialog.kt:274-333`), fed real `InterfaceConfigCodec` outputs and a
 * recorder for the single `onAdd` callback.
 *
 * The card is the affordance that turns a received message into interfaces
 * (`MessagingScreen.kt:3013-3018`), and it renders a *summary* of a list: the first interface's name plus one
 * composed line (`:303-319`) built from `importTypeLabel()` and `endpointSummary()` and a trailing `+N` for
 * the rest. Those two half-width facts are the whole body, so they are pinned as the exact composed strings -
 * a card that dropped the separator, described the wrong entry, or added a phantom `+N` fails on the exact
 * composed string.
 *
 * `parsed.isEmpty()` returns before any UI is composed (`:278`), so an empty list must leave nothing at all -
 * no heading, no button - which is what keeps the MessagingScreen call site from painting an empty card above
 * every ordinary message (`MessagingScreen.kt:3013-3018`).
 *
 * `onAdd` is the card's only callback: it hands the raw message body to the caller, which opens the import
 * dialog prefilled (`:271-272`), so it is pinned to fire exactly once and to be absent when there is nothing
 * to add.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class InterfaceConfigSuggestionCardTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private val detectedTitle = context.getString(R.string.interface_config_detected_title)

    private val addLabel = context.getString(R.string.interface_config_add_to_interfaces)

    private class Recorder {
        var addCalls = 0
    }

    // ========== Empty parse ==========

    /** Nothing detected: the card must not exist in the tree at all, heading and button included. */
    @Test
    fun emptyParseResultRendersNothingAtAll() {
        renderCard(emptyList(), Recorder())

        composeRule.onNodeWithText(detectedTitle).assertDoesNotExist()
        composeRule.onNodeWithText(addLabel).assertDoesNotExist()
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    // ========== Summary line ==========

    /**
     * One interface: name plus the composed `type · endpoint` line, with no `+N` tail - the tail is
     * conditional on `more > 0`, and matching the whole line exactly is what proves it is absent.
     */
    @Test
    fun singleParsedInterfaceShowsItsNameAndEndpointSummary() {
        renderCard(listOf(parsed(tcp("Lab Link", "10.0.0.5", 4242))), Recorder())

        composeRule.onNodeWithText(detectedTitle).assertIsDisplayed()
        composeRule.onNodeWithText("Lab Link").assertIsDisplayed()
        composeRule.onNodeWithText("TCP client · 10.0.0.5:4242").assertIsDisplayed()
    }

    /**
     * Several interfaces: only the first is named, and the remainder is counted (`:315`). The other two names
     * must not leak into the card - the user taps in to see the full list in the import dialog.
     */
    @Test
    fun severalParsedInterfacesShowTheFirstOneAndCountTheRest() {
        renderCard(
            listOf(
                parsed(tcp("Lab Link", "10.0.0.5", 4242)),
                parsed(tcp("Annexe Tunnel", "10.0.0.9", 4242)),
                parsed(tcp("Remote Node", "203.0.113.7", 4444)),
            ),
            Recorder(),
        )

        composeRule.onNodeWithText("Lab Link").assertIsDisplayed()
        composeRule.onNodeWithText("Annexe Tunnel").assertDoesNotExist()
        composeRule.onNodeWithText("Remote Node").assertDoesNotExist()
        composeRule.onNodeWithText("TCP client · 10.0.0.5:4242 · +2").assertIsDisplayed()
    }

    /**
     * The summary line is built from the *first* entry, including its type: an Auto Discovery interface first
     * must not render the TCP type or the TCP endpoint of the entry behind it.
     */
    @Test
    fun summaryDescribesTheFirstEntryNotTheOneBehindIt() {
        renderCard(
            listOf(
                parsed(InterfaceConfig.AutoInterface(name = "Yard Auto", groupId = "yard-net")),
                parsed(tcp("Annexe Tunnel", "10.0.0.9", 4242)),
            ),
            Recorder(),
        )

        composeRule.onNodeWithText("Yard Auto").assertIsDisplayed()
        composeRule.onNodeWithText("Auto Discovery · yard-net · +1").assertIsDisplayed()
        composeRule.onNodeWithText("TCP client · 10.0.0.9:4242").assertDoesNotExist()
    }

    /**
     * An interface with nothing identifying - a local BLE radio has no host and no device name - still gets a
     * readable summary via the per-type fallbacks (`:352`), rather than a dangling `· `.
     */
    @Test
    fun entryWithoutAnEndpointFallsBackToTheGenericTypeWords() {
        renderCard(listOf(parsed(InterfaceConfig.AndroidBLE(name = "Nearby Radio", deviceName = ""))), Recorder())

        composeRule.onNodeWithText("Nearby Radio").assertIsDisplayed()
        composeRule.onNodeWithText("Bluetooth LE · local radio").assertIsDisplayed()
    }

    // ========== onAdd ==========

    /** The card's only action: exactly one request to open the import flow, and nothing else in the tree. */
    @Test
    fun addButtonRaisesOnAddOnceAndNothingElse() {
        val recorder = Recorder()
        renderCard(listOf(parsed(tcp("Lab Link", "10.0.0.5", 4242))), recorder)

        composeRule.onNodeWithText(addLabel).performClick()

        assertEquals(1, recorder.addCalls)
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(1)
    }

    // ========== Rig ==========

    private fun parsed(config: InterfaceConfig) =
        InterfaceConfigCodec.ParsedInterface(sectionName = config.name, config = config)

    private fun tcp(
        name: String,
        host: String,
        port: Int,
    ) = InterfaceConfig.TCPClient(name = name, targetHost = host, targetPort = port)

    private fun renderCard(
        parsed: List<InterfaceConfigCodec.ParsedInterface>,
        recorder: Recorder,
    ) {
        composeRule.setContent {
            MaterialTheme {
                InterfaceConfigSuggestionCard(
                    parsed = parsed,
                    onAdd = { recorder.addCalls++ },
                )
            }
        }
        composeRule.waitForIdle()
    }
}
