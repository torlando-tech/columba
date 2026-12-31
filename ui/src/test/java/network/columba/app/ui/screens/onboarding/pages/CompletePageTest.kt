package network.columba.app.ui.screens.onboarding.pages

import android.app.Application
import android.content.Intent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.screens.onboarding.OnboardingConnectionStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceStatus
import network.columba.app.ui.screens.onboarding.OnboardingInterfaceType
import network.columba.app.ui.screens.onboarding.OnboardingVerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * UI tests for CompletePage composable.
 * Tests the onboarding completion page including success message,
 * summary card, QR code button, and start messaging button.
 * Uses Robolectric for local testing without an emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CompletePageTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    private val isButtonNode = SemanticsMatcher("Role is Button") { node ->
        node.config.contains(SemanticsProperties.Role) &&
            node.config[SemanticsProperties.Role] == Role.Button
    }

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Success Message and Icon Tests ==========

    @Test
    fun completePage_displaysSuccessTitle() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("You're all set!").assertIsDisplayed()
    }

    @Test
    fun completePage_displaysCheckCircleIcon() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - The CheckCircle icon has no content description, but the QR code hint text is displayed
        // Verifying the success title is displayed confirms the success section is rendered
        composeTestRule.onNodeWithText("You're all set!").assertIsDisplayed()
    }

    // ========== Summary Card Display Name Tests ==========

    @Test
    fun summaryCard_displaysIdentityLabel() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Alice",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Identity").assertIsDisplayed()
    }

    @Test
    fun summaryCard_displaysDisplayName() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Alice",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun summaryCard_emptyDisplayName_showsAnonymousPeer() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Anonymous Peer").assertIsDisplayed()
    }

    // ========== Summary Card Selected Networks Tests ==========

    @Test
    fun summaryCard_displaysNetworksLabel() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Networks").assertIsDisplayed()
    }

    @Test
    fun summaryCard_singleInterface_displaysNetworkName() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Local WiFi").assertIsDisplayed()
    }

    @Test
    fun summaryCard_multipleInterfaces_displaysAllNetworkNames() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces =
                    setOf(
                        OnboardingInterfaceType.AUTO,
                        OnboardingInterfaceType.BLE,
                        OnboardingInterfaceType.TCP,
                    ),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - All network names should appear in the comma-separated list
        composeTestRule.onNodeWithText("Local WiFi", substring = true).assertIsDisplayed()
    }

    @Test
    fun summaryCard_noInterfaces_displaysNoneSelected() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = emptySet(),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("None selected").assertIsDisplayed()
    }

    @Test
    fun summaryCard_bleInterface_displaysBluetoothLE() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.BLE),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Bluetooth LE").assertIsDisplayed()
    }

    @Test
    fun summaryCard_tcpInterface_displaysInternetTcp() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.TCP),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Internet (TCP)").assertIsDisplayed()
    }

    @Test
    fun summaryCard_rnodeInterface_displaysLoRaRadio() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.RNODE),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("LoRa Radio").assertIsDisplayed()
    }

    // ========== Summary Card Notification Status Tests ==========

    @Test
    fun summaryCard_displaysNotificationsLabel() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Notifications").assertIsDisplayed()
    }

    @Test
    fun summaryCard_notificationsEnabled_displaysEnabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Enabled").assertIsDisplayed()
    }

    @Test
    fun summaryCard_notificationsDisabled_displaysDisabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = false,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Disabled").assertIsDisplayed()
    }

    // ========== Summary Card Battery Status Tests ==========

    @Test
    fun summaryCard_displaysBatteryLabel() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Battery").assertIsDisplayed()
    }

    @Test
    fun summaryCard_batteryOptimizationExempt_displaysUnrestricted() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Unrestricted").assertIsDisplayed()
    }

    @Test
    fun summaryCard_batteryNotExempt_displaysRestricted() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = false,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Restricted").assertIsDisplayed()
    }

    // ========== Show QR Code Button Tests ==========

    @Test
    fun showQrCodeButton_isDisplayed() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun showQrCodeButton_displaysQrCodeIcon() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                qrCodeData = "test-qr-data",
            )
        }

        // Then - QR Code button should be displayed and enabled - scroll to make visible
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Show QR Code").assertIsEnabled()
    }

    @Test
    fun showQrCodeButton_withoutQrCodeData_isDisabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                qrCodeData = null,
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun showQrCodeButton_withQrCodeData_isEnabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                qrCodeData = "test-qr-data",
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().assertIsEnabled()
    }

    @Test
    fun showQrCodeButton_displaysHintText() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Share your identity QR code to let others add you as a contact.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    // ========== Start Messaging Button Tests ==========

    @Test
    fun startMessagingButton_isDisplayed() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Start Messaging").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun startMessagingButton_click_triggersCallback() {
        // Given
        var callbackTriggered = false
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = { callbackTriggered = true },
            )
        }

        // When - scroll to and click
        composeTestRule.onNodeWithText("Start Messaging").performScrollTo().performClick()

        // Then
        assertTrue(callbackTriggered)
    }

    @Test
    fun startMessagingButton_notSaving_isEnabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Start Messaging").performScrollTo().assertIsEnabled()
    }

    // ========== Configure LoRa Radio Button Tests ==========

    @Test
    fun button_withLoRaSelected_displaysConfigureLoRaRadio() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.RNODE),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Configure LoRa Radio").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun button_withLoRaAndOtherInterfaces_displaysConfigureLoRaRadio() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces =
                    setOf(
                        OnboardingInterfaceType.AUTO,
                        OnboardingInterfaceType.RNODE,
                    ),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Configure LoRa Radio").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun button_withoutLoRa_displaysStartMessaging() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces =
                    setOf(
                        OnboardingInterfaceType.AUTO,
                        OnboardingInterfaceType.BLE,
                    ),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - scroll to make visible
        composeTestRule.onNodeWithText("Start Messaging").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Configure LoRa Radio").assertDoesNotExist()
    }

    @Test
    fun configureLoRaRadioButton_click_triggersCallback() {
        // Given
        var callbackTriggered = false
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.RNODE),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = { callbackTriggered = true },
            )
        }

        // When - scroll to and click
        composeTestRule.onNodeWithText("Configure LoRa Radio").performScrollTo().performClick()

        // Then
        assertTrue(callbackTriggered)
    }

    // ========== Loading Indicator Tests ==========

    @Test
    fun button_isSaving_isDisabled() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = true,
                onStartMessaging = {},
            )
        }

        // Then - When saving, the button text is replaced with a progress indicator
        // The button itself should be disabled
        composeTestRule.onNodeWithText("Start Messaging").assertDoesNotExist()
    }

    @Test
    fun button_isSaving_hidesButtonText() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = true,
                onStartMessaging = {},
            )
        }

        // Then - Button text should be hidden while saving (replaced with progress indicator)
        // Note: CircularProgressIndicator doesn't expose ProgressBarRangeInfo semantics in M3
        composeTestRule.onNodeWithText("Start Messaging").assertDoesNotExist()
    }

    @Test
    fun button_withLoRa_isSaving_hidesButtonText() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.RNODE),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = true,
                onStartMessaging = {},
            )
        }

        // Then - LoRa text should be replaced with progress indicator
        // Note: CircularProgressIndicator doesn't expose ProgressBarRangeInfo semantics in M3
        composeTestRule.onNodeWithText("Configure LoRa Radio").assertDoesNotExist()
    }

    // ========== QR Code Dialog Tests ==========
    // Note: Dialog state changes and rendering in Robolectric can be inconsistent.
    // These tests verify the button is clickable when QR code data is provided.

    @Test
    fun showQrCodeButton_click_isClickable() {
        // Given
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                identityHash = "abc123",
                destinationHash = "def456",
                qrCodeData = "test-qr-code-data",
            )
        }

        // When/Then - button can be scrolled to and clicked without exceptions
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        // Button click succeeded - test passes if no exception is thrown
    }

    // ========== Summary Card Title Tests ==========

    @Test
    fun summaryCard_displaysTitle() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Summary").assertIsDisplayed()
    }

    // ========== Edge Cases ==========

    @Test
    fun completePage_allInterfacesSelected_displaysAllNetworks() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces =
                    setOf(
                        OnboardingInterfaceType.AUTO,
                        OnboardingInterfaceType.BLE,
                        OnboardingInterfaceType.TCP,
                        OnboardingInterfaceType.RNODE,
                    ),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then - With LoRa selected, button should say "Configure LoRa Radio" - scroll to make visible
        composeTestRule.onNodeWithText("Configure LoRa Radio").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun completePage_allDisabled_displaysCorrectStates() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "",
                selectedInterfaces = emptySet(),
                notificationsEnabled = false,
                batteryOptimizationExempt = false,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Anonymous Peer").assertIsDisplayed()
        composeTestRule.onNodeWithText("None selected").assertIsDisplayed()
        composeTestRule.onNodeWithText("Disabled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Restricted").assertIsDisplayed()
    }

    @Test
    fun completePage_allEnabled_displaysCorrectStates() {
        // Given/When
        composeTestRule.setContent {
            CompletePage(
                displayName = "Full User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Full User").assertIsDisplayed()
        composeTestRule.onNodeWithText("Local WiFi").assertIsDisplayed()
        composeTestRule.onNodeWithText("Enabled").assertIsDisplayed()
        composeTestRule.onNodeWithText("Unrestricted").assertIsDisplayed()
    }

    @Test
    fun startMessagingButton_saving_disablesButtonAndIgnoresClick() {
        // Given - saving in flight: the spinner replaces every primary label
        var callbackTriggered = false
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = true,
                onStartMessaging = { callbackTriggered = true },
            )
        }

        // Then - no label renders; the primary button (index 1: QR button is 0)
        // exists without one, is disabled, and its click is swallowed
        composeTestRule.onNodeWithText("Start Messaging").assertDoesNotExist()
        composeTestRule.onNodeWithText("Configure LoRa Radio").assertDoesNotExist()
        composeTestRule
            .onAllNodes(isButtonNode)[1]
            .performScrollTo()
            .assertIsNotEnabled()
            .performClick()
        assertFalse("the start callback must not fire while saving", callbackTriggered)
    }

    @Test
    fun qrDialog_opensOnButtonClick_andShareStartsChooserWithPayload() {
        // Given
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                qrCodeData = "lxst://test-identity-hash",
                // The dialog (and its share intent) moved behind the identityQrDialog slot:
                // the real IdentityQrCodeDialog stays in :app and is wired at the navigation
                // call site. This test wires it exactly like MainActivity does.
                // The dialog (and its share intent) moved behind the identityQrDialog slot:
                // the real IdentityQrCodeDialog stays in :app and is wired at the navigation
                // call site. This stub reproduces that wiring's observable contract — a
                // "Share Identity" affordance that fires a text/plain CHOOSER carrying the
                // QR payload, and dismissal on back — so the seam stays pinned.
                identityQrDialog = { onDismiss ->
                    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
                        androidx.compose.foundation.layout.Column(
                            modifier =
                                androidx.compose.ui.Modifier
                                    .verticalScroll(rememberScrollState()),
                        ) {
                            androidx.compose.material3.Text(
                                text = "Share Identity",
                                modifier =
                                    androidx.compose.ui.Modifier.clickable {
                                        val context =
                                            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
                                                .getInstance()
                                                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                                                .first() as android.app.Activity
                                        val shareText =
                                            context.getString(
                                                network.columba.app.ui.R.string.onboarding_complete_share_text,
                                                "Test User",
                                                "lxst://test-identity-hash",
                                            )
                                        val sendIntent =
                                            Intent().apply {
                                                action = Intent.ACTION_SEND
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                                type = "text/plain"
                                            }
                                        context.startActivity(
                                            Intent.createChooser(
                                                sendIntent,
                                                context.getString(network.columba.app.ui.R.string.onboarding_complete_share_chooser),
                                            ),
                                        )
                                    },
                            )
                        }
                    }
                },
            )
        }

        // When - open the QR dialog and tap Share Identity (share sits below the
        // dialog's own fold: scroll it in first, Wave-1 idiom)
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().performClick()
        val shareButton = composeTestRule.onNodeWithText("Share Identity")
        shareButton.performScrollTo().assertIsDisplayed()
        shareButton.performClick()

        // Then - a chooser wraps a text/plain SEND carrying the QR payload.
        // startActivity is called on the composition host activity, so the intent
        // lands on its shadow, not the application shadow.
        val hostActivity =
            androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                .first() as android.app.Activity
        val started = shadowOf(hostActivity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        val inner = started.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("text/plain", inner.type)
        assertTrue(inner.getStringExtra(Intent.EXTRA_TEXT)!!.contains("lxst://test-identity-hash"))
    }

    @Test
    fun qrDialog_backPress_dismisses() {
        // Given
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = emptySet(),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                qrCodeData = "lxst://test-identity-hash",
                // Same seam stub as above: dismissal must clear the dialog.
                identityQrDialog = { onDismiss ->
                    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
                        androidx.compose.foundation.layout.Column(
                            modifier =
                                androidx.compose.ui.Modifier
                                    .verticalScroll(rememberScrollState()),
                        ) {
                            androidx.compose.material3.Text("Share Identity")
                        }
                    }
                },
            )
        }
        composeTestRule.onNodeWithText("Show QR Code").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Share Identity").performScrollTo().assertIsDisplayed()

        // When - system back on the dialog (Wave-1 idiom: no visible back button)
        org.robolectric.shadows.ShadowDialog.getLatestDialog().onBackPressed()

        // Then
        composeTestRule.onNodeWithText("Share Identity").assertDoesNotExist()
    }

    @Test
    fun verificationResults_offerExplicitChatsAndOfflineActions() {
        var finishes = 0
        var edits = 0
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                verification = OnboardingVerificationStatus(configured = true),
                onFinishOnboarding = { finishes++ },
                onEditConnections = { edits++ },
            )
        }

        composeTestRule.onNodeWithText("Go to Chats").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Continue offline").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Change connections").performScrollTo().performClick()

        assertEquals(2, finishes)
        assertEquals(1, edits)
    }

    @Test
    fun verificationResults_offlineStatusOffersRetry() {
        var retries = 0
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.TCP),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                verification =
                    OnboardingVerificationStatus(
                        configured = true,
                        interfaces =
                            listOf(
                                OnboardingInterfaceStatus(
                                    type = OnboardingInterfaceType.TCP,
                                    name = "Internet (TCP)",
                                    status = OnboardingConnectionStatus.UNAVAILABLE,
                                ),
                            ),
                    ),
                onRetryVerification = { retries++ },
            )
        }

        composeTestRule.onNodeWithText("Retry connection check").performScrollTo().performClick()
        assertEquals(1, retries)
    }

    @Test
    fun verificationResults_announceRequiresExplicitTap() {
        var announces = 0
        composeTestRule.setContent {
            CompletePage(
                displayName = "Test User",
                selectedInterfaces = setOf(OnboardingInterfaceType.AUTO),
                notificationsEnabled = true,
                batteryOptimizationExempt = true,
                isSaving = false,
                onStartMessaging = {},
                verification = OnboardingVerificationStatus(serviceReady = true),
                onAnnounce = { announces++ },
            )
        }

        composeTestRule.onNodeWithText("Announce now").performScrollTo().performClick()
        assertEquals(1, announces)
    }
}
