package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import network.columba.app.data.model.TcpCommunityServer
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.viewmodel.TcpClientWizardViewModel
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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
 * UI tests for ServerSelectionStep.kt.
 * Tests the server selection screen with community servers and custom option.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ServerSelectionStepTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Header Tests ==========

    @Test
    fun serverSelectionStep_displaysHeader() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Choose Server").assertIsDisplayed()
    }

    @Test
    fun serverSelectionStep_displaysDescription() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule
            .onNodeWithText("Select a community server or enter custom connection details.")
            .assertIsDisplayed()
    }

    // ========== Server List Tests ==========

    @Test
    fun serverSelectionStep_displaysCommunityServers() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Test Server").assertIsDisplayed()
        composeTestRule.onNodeWithText("test.example.com:4242").assertIsDisplayed()
        composeTestRule.onNodeWithText("Another Server").assertIsDisplayed()
        composeTestRule.onNodeWithText("another.example.com:5000").assertIsDisplayed()
    }

    @Test
    fun serverSelectionStep_displaysCustomOption() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithText("Custom").assertIsDisplayed()
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    // ========== Selection Tests ==========

    @Test
    fun serverCard_selected_showsCheckIcon() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(
                    selectedServer = TcpClientWizardTestFixtures.testServer,
                ),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Selected").assertIsDisplayed()
    }

    @Test
    fun serverCard_onClick_callsSelectServer() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers
        val serverSlot = slot<TcpCommunityServer>()
        every { mockViewModel.selectServer(capture(serverSlot)) } just Runs

        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Test Server").performClick()

        // Then
        verify { mockViewModel.selectServer(any()) }
        assertTrue("selectServer should have been called", serverSlot.isCaptured)
        assertEquals(TcpClientWizardTestFixtures.testServer, serverSlot.captured)
    }

    @Test
    fun customSettingsCard_onClick_callsEnableCustomMode() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers
        var enableCustomModeCalled = false
        every { mockViewModel.enableCustomMode() } answers { enableCustomModeCalled = true }

        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // When
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then
        verify { mockViewModel.enableCustomMode() }
        assertTrue("enableCustomMode should have been called", enableCustomModeCalled)
    }

    @Test
    fun customMode_selected_showsCheckIcon() {
        // Given
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(isCustomMode = true),
            )
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        // When
        composeTestRule.setContent {
            ServerSelectionStep(viewModel = mockViewModel)
        }

        // Then - Check icon on Custom card
        composeTestRule.onNodeWithContentDescription("Selected").assertIsDisplayed()
    }

    // ========== Guarded paths: which row reports itself selected ==========

    @Test
    fun nothingSelected_noRowShowsCheckIcon() {
        // Given - step one with no selection of any kind
        val mockViewModel = stubbedViewModel()

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }

        // Then - both `if (isSelected)` branches are off; the indicator is this step's only selection feedback,
        // so a state that never renders it would leave the user with no way to tell what is active
        composeTestRule.onNodeWithContentDescription("Selected").assertDoesNotExist()
    }

    @Test
    fun serverSelected_onlyTheSelectedServerCardShowsCheckIcon() {
        // Given - the second community server is the selected one
        val mockViewModel =
            stubbedViewModel(selectedServer = TcpClientWizardTestFixtures.anotherTestServer)

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }

        // Then - exactly one indicator, and it belongs to the row whose state matched. The pre-existing test
        // only asserted that some indicator was on screen, which a regression drawing it on every card
        // (or on the wrong one) would also satisfy.
        composeTestRule.onAllNodesWithContentDescription("Selected").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription("Selected")[0].assert(hasText("Another Server"))
    }

    @Test
    fun customModeSelected_onlyTheCustomCardShowsCheckIcon() {
        // Given - custom entry selected, no community server
        val mockViewModel = stubbedViewModel(isCustomMode = true)

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }

        // Then - the indicator sits on the custom card, and `state.selectedServer == server` stays false for
        // every community row: the two selection states are independent branches, not one flag
        composeTestRule.onAllNodesWithContentDescription("Selected").assertCountEquals(1)
        composeTestRule.onAllNodesWithContentDescription("Selected")[0].assert(hasText("Custom"))
    }

    // ========== Callback routing ==========

    @Test
    fun tappingServerCard_selectsThatServerOnly() {
        // Given
        val mockViewModel = stubbedViewModel()
        val captured = slot<TcpCommunityServer>()
        every { mockViewModel.selectServer(capture(captured)) } just Runs

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }
        composeTestRule.onNodeWithText("Another Server").performClick()

        // Then - the argument is the tapped row's server, and the manual-entry branch is untouched
        verify(exactly = 1) { mockViewModel.selectServer(capture(captured)) }
        assertEquals(TcpClientWizardTestFixtures.anotherTestServer, captured.captured)
        verify(exactly = 0) { mockViewModel.enableCustomMode() }
    }

    @Test
    fun tappingCustomCard_entersCustomModeWithoutSelectingAServer() {
        // Given
        val mockViewModel = stubbedViewModel()

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then - the press landed on the manual-entry card, which is the only row carrying that description,
        // and the community-server branch stayed shut: `enableCustomMode` is a fire-and-forget call with no
        // payload to capture, so the row it came from is what distinguishes this from a stray click
        verify(exactly = 1) { mockViewModel.enableCustomMode() }
        verify(exactly = 0) { mockViewModel.selectServer(any()) }
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    @Test
    fun emptyServerList_customCardStillEntersCustomMode() {
        // Given - a build or a future catalog change leaves no community servers
        val mockViewModel = stubbedViewModel(servers = emptyList())

        // When
        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then - the manual path is still on screen and still wired
        verify(exactly = 1) { mockViewModel.enableCustomMode() }
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    // ========== State input: the step reflects the ViewModel, not its first value ==========

    @Test
    fun stateFlowEmitsSelection_showsIndicatorOnTheSelectedRow() {
        // Given - the seam the wizard drives: selecting a server is the ViewModel's job, so the step must
        // follow the flow it was handed rather than the value that happened to be current at first frame
        val stateFlow = MutableStateFlow(TcpClientWizardTestFixtures.serverSelectionState())
        val mockViewModel = mockk<TcpClientWizardViewModel>()
        every { mockViewModel.state } returns stateFlow
        every { mockViewModel.getCommunityServers() } returns TcpClientWizardTestFixtures.testServers

        composeTestRule.setContent { ServerSelectionStep(viewModel = mockViewModel) }
        composeTestRule.onNodeWithContentDescription("Selected").assertDoesNotExist()

        // When
        stateFlow.value =
            TcpClientWizardTestFixtures.serverSelectionState(
                selectedServer = TcpClientWizardTestFixtures.anotherTestServer,
            )
        composeTestRule.waitForIdle()

        // Then
        composeRule.onAllNodesWithContentDescription("Selected").assertCountEquals(1)
        composeRule
            .onAllNodesWithContentDescription("Selected")[0]
            .assert(hasText(TcpClientWizardTestFixtures.anotherTestServer.name))
    }

    /**
     * A strict ViewModel stubbed on exactly the members this step uses — `state`, `getCommunityServers()`,
     * `selectServer()`, `enableCustomMode()` — so a step that grew a new dependency fails here rather than
     * rendering against a default. Both callbacks are stubbed in every test: an unstubbed one would raise a
     * MockK exception from inside the click handler instead of reporting the contract that broke.
     */
    private fun stubbedViewModel(
        selectedServer: TcpCommunityServer? = null,
        isCustomMode: Boolean = false,
        servers: List<TcpCommunityServer> = TcpClientWizardTestFixtures.testServers,
    ): TcpClientWizardViewModel {
        val viewModel = mockk<TcpClientWizardViewModel>()
        every { viewModel.state } returns
            MutableStateFlow(
                TcpClientWizardTestFixtures.serverSelectionState(
                    selectedServer = selectedServer,
                    isCustomMode = isCustomMode,
                ),
            )
        every { viewModel.getCommunityServers() } returns servers
        every { viewModel.selectServer(any()) } just Runs
        every { viewModel.enableCustomMode() } just Runs
        return viewModel
    }
}
