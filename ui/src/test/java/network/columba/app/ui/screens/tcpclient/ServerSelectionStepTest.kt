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
import network.columba.app.test.RecordingTcpClientWizardViewModel
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.RecordedCall
import network.columba.app.test.serverSelectionStep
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
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
        }

        // Then
        composeTestRule.onNodeWithText("Choose Server").assertIsDisplayed()
    }

    @Test
    fun serverSelectionStep_displaysDescription() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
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
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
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
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
        }

        // Then
        composeTestRule.onNodeWithText("Custom").assertIsDisplayed()
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    // ========== Selection Tests ==========

    @Test
    fun serverCard_selected_showsCheckIcon() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(
                    selectedServer = TcpClientWizardTestFixtures.testServer,
                ),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Selected").assertIsDisplayed()
    }

    @Test
    fun serverCard_onClick_callsSelectServer() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
        }

        // When
        composeTestRule.onNodeWithText("Test Server").performClick()

        // Then
        assertTrue("selectServer should have been called", mockViewModel.calls.any { it.name == "selectServer" })
        assertEquals(
            TcpClientWizardTestFixtures.testServer,
            mockViewModel.calls.first { it.name == "selectServer" }.args.single(),
        )
    }

    @Test
    fun customSettingsCard_onClick_callsEnableCustomMode() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )

        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
        }

        // When
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then
        assertTrue(
            "enableCustomMode should have been called",
            mockViewModel.calls.any { it.name == "enableCustomMode" },
        )
    }

    @Test
    fun customMode_selected_showsCheckIcon() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(isCustomMode = true),
        )

        // When
        composeTestRule.setContent {
            mockViewModel.serverSelectionStep()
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
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }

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
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }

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
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }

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
        // When
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }
        composeTestRule.onNodeWithText("Another Server").performClick()

        // Then - the argument is the tapped row's server, and the manual-entry branch is untouched
        assertEquals(1, mockViewModel.calls.size)
        assertEquals("selectServer", mockViewModel.calls.single().name)
        assertEquals(TcpClientWizardTestFixtures.anotherTestServer, mockViewModel.calls.single().args.single())
    }

    @Test
    fun tappingCustomCard_entersCustomModeWithoutSelectingAServer() {
        // Given
        val mockViewModel = stubbedViewModel()

        // When
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then - the press landed on the manual-entry card, which is the only row carrying that description,
        // and the community-server branch stayed shut: `enableCustomMode` is a fire-and-forget call with no
        // payload to capture, so the row it came from is what distinguishes this from a stray click
        assertEquals(listOf("enableCustomMode"), mockViewModel.calls.map { it.name })
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    @Test
    fun emptyServerList_customCardStillEntersCustomMode() {
        // Given - a build or a future catalog change leaves no community servers
        val mockViewModel = stubbedViewModel(servers = emptyList())

        // When
        composeTestRule.setContent { mockViewModel.serverSelectionStep() }
        composeTestRule.onNodeWithText("Custom").performClick()

        // Then - the manual path is still on screen and still wired
        assertEquals(listOf("enableCustomMode"), mockViewModel.calls.map { it.name })
        composeTestRule.onNodeWithText("Enter server details manually").assertIsDisplayed()
    }

    // ========== State input: the step reflects the ViewModel, not its first value ==========

    @Test
    fun stateFlowEmitsSelection_showsIndicatorOnTheSelectedRow() {
        // Given - the seam the wizard drives: selecting a server is the ViewModel's job, so the step must
        // follow the flow it was handed rather than the value that happened to be current at first frame
        val mockViewModel =
            RecordingTcpClientWizardViewModel(TcpClientWizardTestFixtures.serverSelectionState())

        composeTestRule.setContent { mockViewModel.serverSelectionStep() }
        composeTestRule.onNodeWithContentDescription("Selected").assertDoesNotExist()

        // When
        mockViewModel.state.value =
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
    ): RecordingTcpClientWizardViewModel =
        RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(
                selectedServer = selectedServer,
                isCustomMode = isCustomMode,
            ),
        ).apply { communityServers = servers }
}
