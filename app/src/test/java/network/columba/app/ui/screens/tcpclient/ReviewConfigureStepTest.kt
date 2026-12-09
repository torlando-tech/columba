package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.core.app.ApplicationProvider
import network.columba.app.R
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.viewmodel.TcpClientWizardViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for ReviewConfigureStep.kt.
 * Tests the review/configure screen with form fields.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ReviewConfigureStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Server Summary Card Tests ==========

    @Test
    fun reviewStep_displaysServerLabel() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Server").assertIsDisplayed()
    }

    @Test
    fun reviewStep_selectedServer_displaysServerName() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    selectedServer = TcpClientWizardTestFixtures.testServer,
                ),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - Server name appears in summary card and may also appear in interface name field
        composeTestRule.onAllNodesWithText("Test Server").assertCountEquals(2)
    }

    @Test
    fun reviewStep_customMode_displaysCustomServerText() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.customModeReviewState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Custom Server").assertIsDisplayed()
    }

    // ========== Form Field Tests ==========

    @Test
    fun reviewStep_displaysInterfaceNameField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Interface Name").assertIsDisplayed()
    }

    @Test
    fun reviewStep_displaysTargetHostField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Target Host").assertIsDisplayed()
    }

    @Test
    fun reviewStep_displaysTargetPortField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Target Port").assertIsDisplayed()
    }

    // ========== KISS / fixed_mtu Tests ==========

    @Test
    fun reviewStep_kissDisabled_hidesFixedMtuField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - fixed_mtu only applies to KISS-framed modem links
        composeTestRule.onNodeWithText("Fixed MTU (bytes)").assertDoesNotExist()
    }

    @Test
    fun reviewStep_kissEnabled_showsFixedMtuField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    kissFraming = true,
                    fixedMtu = "500",
                ),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - the field sits below the fold in the scrollable form
        composeTestRule.onNodeWithText("Fixed MTU (bytes)").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("500").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun reviewStep_enablingKissFraming_scrollsToRevealFixedMtuField() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        val state = MutableStateFlow(TcpClientWizardTestFixtures.reviewConfigureState())
        every { mockViewModel.state } returns state
        every { mockViewModel.toggleKissFraming(any()) } answers {
            state.value = state.value.copy(kissFraming = true)
        }

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When - the toggle sits below the fold; enabling it must scroll the
        // newly expanded fixed-MTU field into view on its own.
        composeTestRule.onNodeWithText("KISS Framing (TNC / Modem)").performScrollTo().performClick()
        composeTestRule.waitUntil(5_000) {
            composeTestRule
                .onAllNodesWithText("Fixed MTU (bytes)")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Then - no explicit scroll between the toggle and this assertion
        composeTestRule.onNodeWithText("Fixed MTU (bytes)").assertIsDisplayed()
    }

    @Test
    fun reviewStep_invalidFixedMtu_showsRangeError() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    kissFraming = true,
                    fixedMtu = "100",
                ),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - RNS would abort interface load for fixed_mtu < 500
        composeTestRule
            .onNodeWithText("MTU must be between 500 and 262144 bytes")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun reviewStep_onFixedMtuChange_callsViewModel() {
        // Given
        val capturedMtu = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(kissFraming = true),
            )
        every { mockViewModel.updateFixedMtu(capture(capturedMtu)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Fixed MTU (bytes)").performTextInput("500")

        // Then
        assertTrue(capturedMtu.isCaptured)
        assertEquals("500", capturedMtu.captured)
    }

    // ========== Input Callback Tests ==========

    @Test
    fun reviewStep_onInterfaceNameChange_callsViewModel() {
        // Given
        val capturedName = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(interfaceName = ""),
            )
        every { mockViewModel.updateInterfaceName(capture(capturedName)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Interface Name").performTextInput("New Name")

        // Then
        assertTrue(capturedName.isCaptured)
        assertEquals("New Name", capturedName.captured)
    }

    @Test
    fun reviewStep_onTargetHostChange_callsViewModel() {
        // Given
        val capturedHost = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.customModeReviewState(targetHost = ""),
            )
        every { mockViewModel.updateTargetHost(capture(capturedHost)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Target Host").performTextInput("new.host.com")

        // Then
        assertTrue(capturedHost.isCaptured)
        assertEquals("new.host.com", capturedHost.captured)
    }

    @Test
    fun reviewStep_onTargetPortChange_callsViewModel() {
        // Given
        val capturedPort = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.customModeReviewState(targetPort = ""),
            )
        every { mockViewModel.updateTargetPort(capture(capturedPort)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Target Port").performTextInput("5000")

        // Then
        assertTrue(capturedPort.isCaptured)
        assertEquals("5000", capturedPort.captured)
    }

    @Test
    fun reviewStep_displaysCurrentFieldValues() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    interfaceName = "My Interface",
                    targetHost = "my.host.com",
                    targetPort = "9999",
                ),
            )

        // When
        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - Values are displayed in the text fields
        composeTestRule.onNodeWithText("My Interface").assertIsDisplayed()
        composeTestRule.onNodeWithText("my.host.com").assertIsDisplayed()
        composeTestRule.onNodeWithText("9999").assertIsDisplayed()
    }

    // ========== IFAC card (setNetworkName / setPassphrase / togglePassphraseVisibility) ==========

    @Test
    fun reviewStep_onNetworkNameChange_callsViewModel() {
        // Given
        val capturedName = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(networkName = ""),
            )
        every { mockViewModel.setNetworkName(capture(capturedName)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Network Name").performScrollTo().performTextInput("lab net")

        // Then
        assertEquals("lab net", capturedName.captured)
    }

    @Test
    fun reviewStep_onPassphraseChange_callsViewModel() {
        // Given
        val capturedPassphrase = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(passphrase = ""),
            )
        every { mockViewModel.setPassphrase(capture(capturedPassphrase)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Passphrase").performScrollTo().performTextInput("hunter2")

        // Then
        assertEquals("hunter2", capturedPassphrase.captured)
    }

    @Test
    fun reviewStep_hiddenPassphrase_keepsTheSecretOutOfTheTree() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(passphrase = "hunter2"),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - what masking means here, measured: the field renders bullets where the secret would be.
        // Compose publishes the raw value to accessibility services as `InputText` in both states, so the
        // rendered text is the only observable difference — and the reveal action must still say 'Show'.
        composeTestRule.onNodeWithText(MASKED_PASSPHRASE, substring = false).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Show passphrase").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hide passphrase").assertDoesNotExist()
    }

    @Test
    fun reviewStep_revealedPassphrase_showsTheValueAndTheHideAction() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures
                    .reviewConfigureState()
                    .copy(passphrase = "hunter2", passphraseVisible = true),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("hunter2", substring = false).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hide passphrase").assertIsDisplayed()
        // Then - nothing is masked any more: the same node that held the bullets holds the text.
        composeTestRule.onNodeWithText(MASKED_PASSPHRASE, substring = false).assertDoesNotExist()
    }

    @Test
    fun reviewStep_tappingRevealAction_routesOnceThroughViewModel() {
        // Given - the callback is the only thing that can flip visibility, so route the state through it
        var revealCalls = 0
        val state =
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(passphrase = "hunter2"),
            )
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns state
        every { mockViewModel.togglePassphraseVisibility() } answers {
            revealCalls++
            state.value = state.value.copy(passphraseVisible = !state.value.passphraseVisible)
        }

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithContentDescription("Show passphrase").performScrollTo().performClick()

        // Then - one tap, one callback, and the step re-renders from the new state
        assertEquals(1, revealCalls)
        composeTestRule.onNodeWithText("hunter2", substring = false).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Hide passphrase").assertIsDisplayed()
    }

    // ========== Network transport restriction ==========

    @Test
    fun reviewStep_restrictionFromState_marksThatSegmentSelected() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(networkRestriction = "wifi_only"),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - the checked state is published as selection, not only as colour
        composeTestRule.onNodeWithText("Wi-Fi only").performScrollTo().assertIsSelected()
        composeTestRule.onNodeWithText("Any").assertIsNotSelected()
        composeTestRule.onNodeWithText("Cellular only").assertIsNotSelected()
    }

    @Test
    fun reviewStep_onRestrictionChange_callsViewModelWithTheStoredValue() {
        // Given
        val captured = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )
        every { mockViewModel.updateNetworkRestriction(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When - the segment label reads 'Wi-Fi only', but the value handed back is the on-disk form
        composeTestRule.onNodeWithText("Wi-Fi only").performScrollTo().performClick()

        // Then
        assertEquals("wifi_only", captured.captured)
    }

    // ========== Interface mode ==========

    @Test
    fun reviewStep_modeFromState_showsLabelAndExplanation() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(interfaceMode = "gateway"),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - the enum value 'gateway' renders as its label plus that mode's explanation line
        composeTestRule
            .onNodeWithText("Gateway (path discovery for others)", substring = false)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Enables path discovery for other devices on the network.", substring = false)
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun reviewStep_choosingModeFromDropdown_callsViewModelWithTheEnumValue() {
        // Given
        val captured = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )
        every { mockViewModel.updateInterfaceMode(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When - the anchor is opened by its label, since the displayed value is a menu item once open
        composeTestRule.onNodeWithText("Interface Mode").performScrollTo().performClick()
        composeTestRule
            .onNodeWithText("Gateway (path discovery for others)", substring = false)
            .performScrollTo()
            .performClick()

        // Then
        assertEquals("gateway", captured.captured)
    }

    // ========== Bootstrap / Tor switches ==========

    @Test
    fun reviewStep_bootstrapFromState_switchIsOn() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(bootstrapOnly = true),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then - and the Tor switch, which shares the card layout, stays off
        switchOnRow("Bootstrap Interface").assertIsOn()
        switchOnRow("Connect via Tor (Orbot)").assertIsOff()
    }

    @Test
    fun reviewStep_onBootstrapToggle_callsViewModel() {
        // Given
        val captured = slot<Boolean>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )
        every { mockViewModel.toggleBootstrapOnly(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        switchOnRow("Bootstrap Interface").performClick()

        // Then - off -> on
        assertEquals(true, captured.captured)
    }

    @Test
    fun reviewStep_torSwitchDefaultIsOff() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        switchOnRow("Connect via Tor (Orbot)").assertIsOff()
        composeTestRule.onNodeWithText("SOCKS5 Proxy Host").assertDoesNotExist()
    }

    @Test
    fun reviewStep_enablingTor_routesThroughViewModelAndRevealsSocksFields() {
        // Given - the SOCKS block only exists in the tree once the state says so
        val state =
            MutableStateFlow(
                TcpClientWizardTestFixtures
                    .reviewConfigureState()
                    .copy(socksProxyHost = "10.0.0.9", socksProxyPort = "9150"),
            )
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns state
        every { mockViewModel.toggleSocksProxy(any()) } answers {
            state.value = state.value.copy(socksProxyEnabled = firstArg())
        }

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When - no explicit scroll between the tap and the assertion below
        switchOnRow("Connect via Tor (Orbot)").performClick()
        composeTestRule.waitUntil(5_000) {
            composeTestRule
                .onAllNodesWithText("SOCKS5 Proxy Host")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Then - the revealed fields carry the saved proxy, measured as the field's value: the placeholders
        // are themselves addresses (`ReviewConfigureStep.kt:281`, `:292`), so matching "127.0.0.1"/"9050" as
        // text would pass on two blank fields too.
        assertFieldValue("SOCKS5 Proxy Host", "10.0.0.9")
        assertFieldValue("SOCKS5 Proxy Port", "9150")
    }

    @Test
    fun reviewStep_disablingTor_reportsFalse() {
        // Given
        val captured = slot<Boolean>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures
                    .reviewConfigureState()
                    .copy(socksProxyEnabled = true),
            )
        every { mockViewModel.toggleSocksProxy(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        switchOnRow("Connect via Tor (Orbot)").performClick()

        // Then
        assertEquals(false, captured.captured)
    }

    @Test
    fun reviewStep_onSocksHostChange_callsViewModel() {
        // Given
        val captured = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures
                    .reviewConfigureState()
                    .copy(socksProxyEnabled = true, socksProxyHost = ""),
            )
        every { mockViewModel.updateSocksProxyHost(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("SOCKS5 Proxy Host").performScrollTo().performTextInput("orbot.local")

        // Then
        assertEquals("orbot.local", captured.captured)
    }

    @Test
    fun reviewStep_onSocksPortChange_callsViewModel() {
        // Given
        val captured = slot<String>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures
                    .reviewConfigureState()
                    .copy(socksProxyEnabled = true, socksProxyPort = ""),
            )
        every { mockViewModel.updateSocksProxyPort(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("SOCKS5 Proxy Port").performScrollTo().performTextInput("9150")

        // Then
        assertEquals("9150", captured.captured)
    }

    // ========== KISS framing guarded paths ==========

    @Test
    fun reviewStep_disablingKissFraming_reportsFalse() {
        // Given - the row, not the switch, owns the toggle (`ReviewConfigureStep.kt:317-327`)
        val captured = slot<Boolean>()
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    kissFraming = true,
                    fixedMtu = "500",
                ),
            )
        every { mockViewModel.toggleKissFraming(capture(captured)) } just Runs

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("KISS Framing (TNC / Modem)").performScrollTo().performClick()

        // Then - a row whose state is on must report the turn-off, and the field stays until the
        // ViewModel actually clears the flag
        assertEquals(false, captured.captured)
        composeTestRule.onNodeWithText("Fixed MTU (bytes)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun reviewStep_blankFixedMtu_showsHintInsteadOfRangeError() {
        // Given - blank means "let Reticulum choose", so only a typed value can be invalid. The hint is
        // resolved from the resource, the way the layer-A golden records it, rather than retyped here.
        val hint = resText(R.string.tcp_wizard_fixed_mtu_hint)
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.reviewConfigureState(
                    kissFraming = true,
                    fixedMtu = "",
                ),
            )

        composeTestRule.setContent {
            ReviewConfigureStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule
            .onNodeWithText(hint, substring = false)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("MTU must be between 500 and 262144 bytes").assertDoesNotExist()
    }

    /**
     * The `Switch` sitting on the settings row titled [title], located by geometry.
     *
     * The step stacks three switch cards with no test tags (`ReviewConfigureStep.kt:205-344`) and the
     * KISS card's switch is deliberately inert (`onCheckedChange = null`), so neither an index into
     * `isToggleable()` nor "the Nth switch" is a stable address. The title text and the switch are the
     * only two things on such a row, so the toggle whose box sits right of the title's left edge and
     * overlaps it vertically is the one being clicked — and asserting there is exactly one such node is
     * what stops this helper from quietly clicking a neighbour's switch.
     */
    private fun switchOnRow(title: String): SemanticsNodeInteraction {
        val titleNode = composeTestRule.onNodeWithText(title, substring = false)
        titleNode.performScrollTo()
        val titleBounds = titleNode.fetchSemanticsNode("row titled '$title'").boundsInRoot
        val toggles = composeTestRule.onAllNodes(isToggleable())
        val found = toggles.fetchSemanticsNodes().size
        val hits =
            (0 until found).filter { index ->
                val bounds = toggles[index].fetchSemanticsNode("toggle #$index").boundsInRoot
                bounds.left > titleBounds.left &&
                    bounds.top < titleBounds.bottom + SWITCH_ROW_TOLERANCE_PX &&
                    bounds.bottom > titleBounds.top - SWITCH_ROW_TOLERANCE_PX
            }
        assertEquals(
            "expected exactly one switch to the right of the '$title' title among $found toggleable " +
                "nodes, got indices $hits",
            1,
            hits.size,
        )
        return toggles[hits.single()]
    }

    private companion object {
        /** Slack for the row's own vertical centring when matching a title to its switch. */
        const val SWITCH_ROW_TOLERANCE_PX = 8f

        /** What `PasswordVisualTransformation` renders for the fixtures' 7-character passphrase. */
        const val MASKED_PASSPHRASE = "•••••••"
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)

    /**
     * What a field holds, as opposed to what it shows when empty: the SOCKS fields' placeholders are real
     * addresses, so only `EditableText` separates a saved proxy from a blank form.
     */
    private fun assertFieldValue(
        label: String,
        value: String,
    ) {
        composeTestRule
            .onNode(hasText(label, substring = false))
            .performScrollTo()
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(value)),
                { "'$label' must hold '$value' as its value rather than showing it as placeholder text" },
            )
    }
}
