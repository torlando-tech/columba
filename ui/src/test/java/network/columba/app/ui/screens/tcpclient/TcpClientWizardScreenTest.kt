package network.columba.app.ui.screens.tcpclient

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import network.columba.app.ui.R
import network.columba.app.test.RecordingTcpClientWizardViewModel
import network.columba.app.test.RecordedCall
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TcpClientWizardTestFixtures
import network.columba.app.test.wizardScreen
import network.columba.app.viewmodel.TcpClientWizardStep
import network.columba.app.viewmodel.UiMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for TcpClientWizardScreen.kt.
 * Tests the main wizard orchestration including navigation and dialogs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TcpClientWizardScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    @Test
    fun saveSuccess_isConsumedBeforeCompletionNavigation() {
        val mockViewModel =
            RecordingTcpClientWizardViewModel(
                TcpClientWizardTestFixtures.reviewConfigureState().copy(saveSuccess = true),
            )
        var completionCount = 0

        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onComplete = {
                    assertTrue(mockViewModel.calls.map(RecordedCall::name).contains("consumeSaveSuccess"))
                    completionCount++
                },
            )
        }
        composeTestRule.waitForIdle()

        assertEquals(1, completionCount)
        assertEquals(listOf("consumeSaveSuccess"), mockViewModel.calls.map(RecordedCall::name))
    }

    // ========== TopAppBar Title Tests ==========

    @Test
    fun serverSelectionStep_displaysChooseServerTitle() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
        mockViewModel.proceeds = false
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then - "Choose Server" appears in TopAppBar and in step header
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
    }

    @Test
    fun reviewConfigureStep_displaysReviewSettingsTitle() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.reviewConfigureState(),
        )
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Review Settings").assertIsDisplayed()
    }

    // ========== Back Button Tests ==========

    @Test
    fun backButton_onFirstStep_callsNavigateBack() {
        // Given
        var backClicked = false
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
        mockViewModel.proceeds = false
        
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = { backClicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithContentDescription("Back").performClick()

        // Then
        assertTrue(backClicked)
    }

    @Test
    fun backButton_onSecondStep_callsPreviousStep() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.reviewConfigureState(),
        )
                
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Back").performClick()
            }

        // Then
        assertTrue("Back button click should succeed", result.isSuccess)
        assertTrue(mockViewModel.calls.any { it.name == "goToPreviousStep" })
    }

    @Test
    fun systemBack_onFirstStep_matchesToolbarBack() {
        var backClicked = false
        lateinit var backDispatcher: OnBackPressedDispatcher
        val mockViewModel =
            RecordingTcpClientWizardViewModel(TcpClientWizardTestFixtures.serverSelectionState())
        mockViewModel.proceeds = false
        
        composeTestRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            mockViewModel.wizardScreen(
                onNavigateBack = { backClicked = true },
            )
        }

        composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()

        assertTrue(backClicked)
    }

    @Test
    fun systemBack_onSecondStep_matchesToolbarBack() {
        lateinit var backDispatcher: OnBackPressedDispatcher
        val mockViewModel =
            RecordingTcpClientWizardViewModel(TcpClientWizardTestFixtures.reviewConfigureState())

        composeTestRule.setContent {
            backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
        composeTestRule.waitForIdle()

        assertEquals(listOf("goToPreviousStep"), mockViewModel.calls.map(RecordedCall::name))
    }

    // ========== BottomBar Button Tests ==========

    @Test
    fun serverSelectionStep_showsNextButton() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(
                    selectedServer = TcpClientWizardTestFixtures.testServer,
                ),
        )
                
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Next").assertIsDisplayed()
    }

    @Test
    fun reviewConfigureStep_showsSaveButton() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.reviewConfigureState(),
        )
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Save").assertIsDisplayed()
    }

    @Test
    fun nextButton_click_goesToNextStep() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(
                    selectedServer = TcpClientWizardTestFixtures.testServer,
                ),
        )
                        
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithText("Next").performClick()
            }

        // Then
        assertTrue("Next button click should succeed", result.isSuccess)
        assertTrue(mockViewModel.calls.any { it.name == "goToNextStep" })
    }

    @Test
    fun saveButton_click_callsSaveConfiguration() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.reviewConfigureState(),
        )
                
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithText("Save").performClick()
            }

        // Then
        assertTrue("Save button click should succeed", result.isSuccess)
        assertTrue(mockViewModel.calls.any { it.name == "saveConfiguration" })
    }

    @Test
    fun nextButton_disabled_whenCannotProceed() {
        // Given
        // No server selected
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
        mockViewModel.proceeds = false
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Next").assertIsNotEnabled()
    }

    // ========== Error Dialog Tests ==========

    @Test
    fun saveError_displaysErrorDialog() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.errorState("Connection failed"),
        )
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Error").assertIsDisplayed()
        composeTestRule.onNodeWithText("Connection failed").assertIsDisplayed()
    }

    @Test
    fun errorDialog_okButton_clearsError() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.errorState("Connection failed"),
        )
                
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithText("OK").performClick()
            }

        // Then
        assertTrue("OK button click should succeed", result.isSuccess)
        assertTrue(mockViewModel.calls.any { it.name == "clearSaveError" })
    }

    // ========== Saving State Tests ==========

    @Test
    fun savingState_buttonShowsLoadingIndicator() {
        // Given
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.savingState(),
        )
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then - Button should be disabled during save
        composeTestRule.onNodeWithText("Save").assertIsNotEnabled()
    }

    // ========== Launch-argument wiring (shell -> ViewModel) ==========

    @Test
    fun interfaceIdSupplied_loadsExistingInterfaceOnce() {
        // Given
        val loadedIds = mutableListOf<Long>()
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
        mockViewModel.proceeds = false
                
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},
                interfaceId = 7L,            )
        }
        composeTestRule.waitForIdle()

        // Then - the shell forwards the id it was launched with, exactly once, and stays on step 1
        assertEquals(listOf("loadExistingInterface"), mockViewModel.calls.map(RecordedCall::name))
        assertEquals(listOf(7L), mockViewModel.calls.single().args)
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
    }

    @Test
    fun interfaceIdAbsent_loadsNothing() {
        // Given
        val loadedIds = mutableListOf<Long>()
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
        mockViewModel.proceeds = false
                
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }
        composeTestRule.waitForIdle()

        // Then - a fresh wizard must not go looking for an interface to edit
        assertTrue("expected no loadExistingInterface call, got ${mockViewModel.calls}", mockViewModel.calls.isEmpty())
        composeTestRule.onNodeWithText("Next").assertIsNotEnabled()
    }

    @Test
    fun discoveredHostWithoutPortOrName_seedsTheDocumentedDefaults() {
        // Given
        val mockViewModel =
            RecordingTcpClientWizardViewModel(TcpClientWizardTestFixtures.serverSelectionState())
                        // When - launched from a discovery row that published a host and nothing else
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},
                initialHost = "192.0.2.7",            )
        }
        composeTestRule.waitForIdle()

        // Then - the documented fallbacks: the default RNS TCP port and the default interface name,
        // not a zero port or an empty name the user would only notice after saving.
        val call = mockViewModel.calls.single()
        assertEquals("setInitialValues", call.name)
        assertEquals(4242, call.args[1])
        assertEquals(resText(R.string.tcp_wizard_default_name), call.args[2])
        // Literal `null`s: an IFAC pair the screen never received must stay absent.
        assertEquals(listOf(null, null), call.args.subList(3, 5))
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
    }

    @Test
    fun discoveredInterfaceAnnouncement_passesHostPortNameAndIfacThrough() {
        // Given
        val calls = mutableListOf<String>()
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
                        // The full announced tuple, literal: if the shell dropped the IFAC pair or applied a default
        // port, nothing matches this stub and MockK fails the test with the call it actually saw.
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},
                initialHost = "rnode.example.net",
                initialPort = 4401,
                initialName = "Field RNode",
                initialIfacNetname = "columba-net",
                initialIfacNetkey = "s3cret-passphrase",            )
        }
        composeTestRule.waitForIdle()

        // Then - every announced value reaches the ViewModel unchanged: dropping the IFAC pair would
        // silently break the remote side's handshake, and a default-applied port would be a wrong port.
        // Nothing else can match the exact tuple stubbed above, so the only entry in this list is a call
        // that carried every announced value: a dropped IFAC field or a default-applied port never lands.
        val call = mockViewModel.calls.single()
        assertEquals("setInitialValues", call.name)
        assertEquals(
            listOf("rnode.example.net", 4401, "Field RNode", "columba-net", "s3cret-passphrase"),
            call.args,
        )
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
    }

    @Test
    fun interfaceIdTakesPrecedenceOverDiscoveredHost() {
        // Given - both entry modes supplied: editing an existing interface must win
        val loadedIds = mutableListOf<Long>()
        val seededHosts = mutableListOf<String>()
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.serverSelectionState(),
        )
                                
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},
                interfaceId = 3L,
                initialHost = "192.0.2.7",            )
        }
        composeTestRule.waitForIdle()

        // Then
        assertEquals(listOf("loadExistingInterface"), mockViewModel.calls.map(RecordedCall::name))
        assertEquals(listOf(3L), mockViewModel.calls.single().args)
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
    }

    // ========== Step switching and error rendering ==========

    @Test
    fun reviewConfigureStep_replacesServerSelectionBody() {
        // Given - one composition that starts on step 1, so a body left behind by the switch is visible:
        // the title alone can move while the old step stays on screen.
        val mockViewModel =
            RecordingTcpClientWizardViewModel(TcpClientWizardTestFixtures.serverSelectionState())

        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // When - step 1 really is what the user sees, and then the shell advances the way the bottom bar's
        // Next makes the ViewModel advance it
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(2)
        mockViewModel.state.value = TcpClientWizardTestFixtures.reviewConfigureState()
        composeTestRule.waitForIdle()

        // Then - step 2's chrome is on screen and step 1's body is gone, not merely behind it
        composeTestRule.onNodeWithText("Review Settings").assertIsDisplayed()
        composeTestRule.onAllNodesWithText("Choose Server").assertCountEquals(0)
        composeTestRule
            .onAllNodesWithText("Select a community server or enter custom connection details.")
            .assertCountEquals(0)
    }

    @Test
    fun saveErrorAsResource_rendersResolvedTextNotTheMessageObject() {
        // Given - a ViewModel cannot build strings, so it emits a resource id; the render site resolves it
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.errorState("unused-raw-detail").copy(
                    saveError = UiMessage.Text(R.string.tcp_wizard_bootstrap_desc),
                ),
        )
        
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = {},            )
        }

        // Then
        composeTestRule.onNodeWithText("Error").assertIsDisplayed()
        // The step behind the dialog renders this same string once as its own label, so the resolved
        // message is the second copy; an unresolved UIMessage would render its object identity here and
        // leave the count at one.
        composeTestRule.onAllNodesWithText(resText(R.string.tcp_wizard_bootstrap_desc)).assertCountEquals(2)
        composeTestRule.onNodeWithText("unused-raw-detail").assertDoesNotExist()
    }

    @Test
    fun noSaveSuccess_consumesNothingAndCompletesNothing() {
        // Given
        var completionCount = 0
        val mockViewModel = RecordingTcpClientWizardViewModel(
            TcpClientWizardTestFixtures.reviewConfigureState(),
        )
                
        // When
        composeTestRule.setContent {
            mockViewModel.wizardScreen(
                onNavigateBack = {},
                onComplete = { completionCount++ },            )
        }
        composeTestRule.waitForIdle()

        // Then - the completion effect is guarded by the one-shot flag, not by arriving on this screen
        assertEquals(0, completionCount)
        assertTrue(mockViewModel.calls.none { it.name == "consumeSaveSuccess" })
        composeTestRule.onNodeWithText("Save").assertIsDisplayed()
    }

    private fun resText(id: Int): String =
        ApplicationProvider
            .getApplicationContext<Application>()
            .getString(id)
}
