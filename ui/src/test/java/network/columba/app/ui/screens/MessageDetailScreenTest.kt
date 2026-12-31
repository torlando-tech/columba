package network.columba.app.ui.screens

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import network.columba.app.domain.model.SignatureStatus
import network.columba.app.test.MessageDetailTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.ui.model.MessageUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * UI tests for MessageDetailScreen.
 * Tests the message details display including status, delivery method,
 * timestamp formatting, and error handling.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessageDetailScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== Loading State Tests ==========

    @Test
    fun `loading state displays loading text`() {
        val message: MessageUi? = null

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Loading...").assertIsDisplayed()
    }

    @Test
    fun `loading state displays top app bar`() {
        val message: MessageUi? = null

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Message Details").assertIsDisplayed()
    }

    // ========== Top App Bar Tests ==========

    @Test
    fun `top app bar displays correct title`() {
        val message =
            MessageDetailTestFixtures.deliveredMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Message Details").assertIsDisplayed()
    }

    @Test
    fun `back button invokes callback`() {
        var backClicked = false
        val message =
            MessageDetailTestFixtures.deliveredMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = { backClicked = true },
                message = message,
            )
        }

        composeTestRule.onNodeWithContentDescription("Back").performClick()

        assertTrue("Back callback should be invoked", backClicked)
    }

    // ========== Timestamp Card Tests ==========

    @Test
    fun `timestamp card displays sent label`() {
        val message =
            MessageDetailTestFixtures.deliveredMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        // The timestamp card has "Sent" as its title
        composeTestRule.onNodeWithText("Sent").assertIsDisplayed()
    }

    // ========== Status Card Tests - Delivered ==========

    @Test
    fun `status card delivered displays correct text`() {
        val message =
            MessageDetailTestFixtures.deliveredMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivered").assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Message was successfully delivered to recipient")
            .assertIsDisplayed()
    }

    // ========== Status Card Tests - Failed ==========

    @Test
    fun `status card failed displays correct text`() {
        val message =
            MessageDetailTestFixtures.failedMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Failed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Message delivery failed").assertIsDisplayed()
    }

    // ========== Status Card Tests - Pending ==========

    @Test
    fun `status card pending displays correct text`() {
        val message =
            MessageDetailTestFixtures.pendingMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Pending").assertIsDisplayed()
        composeTestRule.onNodeWithText("Waiting for delivery confirmation").assertIsDisplayed()
    }

    // ========== Status Card Tests - Sent (default) ==========

    @Test
    fun `status card sent displays correct text`() {
        val message =
            MessageDetailTestFixtures.sentMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Message has been sent").assertIsDisplayed()
    }

    @Test
    fun `relay storage does not imply recipient delivery`() {
        val message = MessageDetailTestFixtures.propagatedMessage().copy(status = "propagated")
        composeTestRule.setContent {
            MessageDetailScreen(messageId = "test-id", onBackClick = {}, message = message)
        }
        composeTestRule.onNodeWithText("Stored on relay network").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivery unconfirmed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivered").assertDoesNotExist()
    }

    @Test
    fun `status card unknown status makes no claim of sending`() {
        val message =
            MessageDetailTestFixtures.createMessageUi(
                    MessageDetailTestFixtures.MessageConfig(status = "unknown_status"),
            )

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Delivery unconfirmed").assertIsDisplayed()
    }

    // ========== Delivery Method Card Tests - Opportunistic ==========

    @Test
    fun `delivery method card opportunistic displays correct content`() {
        val message =
            MessageDetailTestFixtures.opportunisticMessage()

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Delivery Method").assertIsDisplayed()
        // Scroll to the text before asserting (may be off-screen)
        composeTestRule.onNodeWithText("Opportunistic").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Single packet delivery for small messages, no link required")
            .performScrollTo()
            .assertIsDisplayed()
    }

    // ========== Delivery Method Card Tests - Direct ==========

    @Test
    fun `delivery method card direct displays correct content`() {
        val message =
            MessageDetailTestFixtures.directMessage()

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Delivery Method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Direct").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Link-based delivery with retries, supports large messages")
            .performScrollTo()
            .assertIsDisplayed()
    }

    // ========== Delivery Method Card Tests - Propagated ==========

    @Test
    fun `delivery method card propagated displays correct content`() {
        val message =
            MessageDetailTestFixtures.propagatedMessage()

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Delivery Method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Propagated").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Uses a relay for offline retrieval")
            .performScrollTo()
            .assertIsDisplayed()
    }

    // ========== Delivery Method Card Tests - Unknown Method ==========

    @Test
    fun `delivery method card unknown method displays capitalized text`() {
        val message =
            MessageDetailTestFixtures.createMessageUi(
                    MessageDetailTestFixtures.MessageConfig(
                        status = "delivered",
                        deliveryMethod = "custom_method",
                    ),
            )

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Delivery Method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Custom_method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Unknown delivery method").performScrollTo().assertIsDisplayed()
    }

    // ========== Delivery Method Card Visibility Tests ==========

    @Test
    fun `delivery method card not displayed when delivery method is null`() {
        val message =
            MessageDetailTestFixtures.messageWithNoDeliveryMethod()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Delivery Method").assertDoesNotExist()
    }

    // ========== Error Details Card Tests ==========

    @Test
    fun `error details card displayed when status failed and error message exists`() {
        val errorMessage = "Connection timeout after 30 seconds"
        val message =
            MessageDetailTestFixtures.failedMessage(errorMessage = errorMessage)

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Error Details").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText(errorMessage).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `error details card not displayed when status failed but error message is null`() {
        val message =
            MessageDetailTestFixtures.failedWithoutErrorMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Error Details").assertDoesNotExist()
    }

    @Test
    fun `error details card not displayed when status failed but error message is blank`() {
        val message =
            MessageDetailTestFixtures.createMessageUi(
                    MessageDetailTestFixtures.MessageConfig(
                        status = "failed",
                        errorMessage = "   ",
                    ),
            )

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Error Details").assertDoesNotExist()
    }

    @Test
    fun `error details card not displayed when status is not failed`() {
        val message =
            MessageDetailTestFixtures.createMessageUi(
                    MessageDetailTestFixtures.MessageConfig(
                        status = "delivered",
                        errorMessage = "Some error",
                    ),
            )

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Error Details").assertDoesNotExist()
    }

    // ========== ViewModel Integration Tests ==========

    @Test
    fun `screen calls loadMessage on launch`() {
        val testMessageId = "test-message-id"
        var loadedMessageId: String? = null

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = testMessageId,
                onBackClick = {},
                message = null,
                onLoadMessage = { loadedMessageId = it },
            )
        }

        composeTestRule.waitForIdle()

        assertEquals(testMessageId, loadedMessageId)
    }

    // ========== State Transition Tests ==========

    @Test
    fun `screen updates UI when message state changes`() {
        var messageFlow by mutableStateOf<MessageUi?>(MessageDetailTestFixtures.pendingMessage())

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = messageFlow,
            )
        }

        composeTestRule.onNodeWithText("Pending").assertIsDisplayed()

        messageFlow = MessageDetailTestFixtures.deliveredMessage()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Delivered").assertIsDisplayed()
    }

    // ========== Card Count Verification Tests ==========

    @Test
    fun `screen displays correct number of cards for delivered message`() {
        val message =
            MessageDetailTestFixtures.deliveredMessage()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        // Should show 3 cards (Timestamp, Status, Delivery Method)
        composeTestRule.onNodeWithText("Sent").assertIsDisplayed()
        composeTestRule.onNodeWithText("Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivery Method").assertIsDisplayed()
        composeTestRule.onNodeWithText("Error Details").assertDoesNotExist()
    }

    @Test
    fun `screen displays correct number of cards for failed message with error`() {
        val message =
            MessageDetailTestFixtures.failedMessage("Network error")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        // Should show 4 cards (Timestamp, Status, Delivery Method, Error Details)
        composeTestRule.onNodeWithText("Sent").assertIsDisplayed()
        composeTestRule.onNodeWithText("Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivery Method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Error Details").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `screen displays correct number of cards for message without delivery method`() {
        val message =
            MessageDetailTestFixtures.messageWithNoDeliveryMethod()

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        // Should show 2 cards (Timestamp, Status)
        composeTestRule.onNodeWithText("Sent").assertIsDisplayed()
        composeTestRule.onNodeWithText("Status").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivery Method").assertDoesNotExist()
        composeTestRule.onNodeWithText("Error Details").assertDoesNotExist()
    }

    // ========== Hop Count Card Tests ==========

    @Test
    fun `hop count card displays Direct for zero hops`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0)

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Hop Count").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Direct").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Message received directly from sender").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `hop count card displays singular hop for one hop`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 1)

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Hop Count").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("1 hop").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Message traveled through 1 relay").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `hop count card displays plural hops for multiple hops`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 3)

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Hop Count").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("3 hops").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Message traveled through 3 relays").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `hop count card not displayed when hop count is null`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = null)

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Hop Count").assertDoesNotExist()
    }

    // ========== Receiving Interface Card Tests ==========

    @Test
    fun `receiving interface card displays Local Network for AutoInterface`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = "AutoInterface")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Local Network").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("AutoInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `receiving interface card displays TCP for TCPClient`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = "TCPClientInterface")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("TCP/IP").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("TCPClientInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `receiving interface card displays Bluetooth for BLE interface`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = "AndroidBleInterface")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Bluetooth").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("AndroidBleInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `receiving interface card displays LoRa Radio for RNode`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = "RNodeInterface")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("LoRa Radio").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("RNodeInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `receiving interface card displays Serial for serial interface`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = "SerialInterface")

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Serial").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("SerialInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `receiving interface card displays truncated name for unknown interface`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(
                    hopCount = 0,
                    interfaceName = "CustomUnknownInterfaceWithVeryLongName",
            )

        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }

        composeTestRule.onNodeWithText("Received Via").performScrollTo().assertIsDisplayed()
        // Should truncate to first 30 characters for content text
        composeTestRule
            .onNodeWithText("CustomUnknownInterfaceWithVery")
            .performScrollTo()
            .assertIsDisplayed()
        // Subtitle shows the full interface name (interface type)
        composeTestRule
            .onNodeWithText("CustomUnknownInterfaceWithVeryLongName")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `receiving interface card not displayed when interface is null`() {
        val message =
            MessageDetailTestFixtures.receivedMessage(hopCount = 0, interfaceName = null)

        composeTestRule.setContent {
            MessageDetailScreen(
                messageId = "test-id",
                onBackClick = {},
                message = message,
            )
        }

        composeTestRule.onNodeWithText("Received Via").assertDoesNotExist()
    }

    // ========== Received Branch Tests (harness extension, issue 083) ==========
    //
    // Everything below renders only for isFromMe == false: the dual timestamp cards, the
    // sender-clock note, the signature card, and the metric cards (interface, RSSI, SNR)
    // that the propagation-fetched case relies on. None of this was covered before.

    private fun renderMessage(message: network.columba.app.ui.model.MessageUi) {
        composeTestRule.setContent {
            MaterialTheme {
                MessageDetailScreen(
                    messageId = "test-id",
                    onBackClick = {},
                    message = message,
                )
            }
        }
    }

    @Test
    fun `received message shows Received card and sender-claimed card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedAt = MessageDetailTestFixtures.TEST_TIMESTAMP + 60_000L,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Received").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Sent by Sender").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Status").assertDoesNotExist()
    }

    @Test
    fun `received message flags sender clock skew when timestamps differ`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedAt = MessageDetailTestFixtures.TEST_TIMESTAMP + 60_000L,
                ),
            ),
        )

        composeTestRule
            .onNodeWithText("Sender's local time (may differ from yours)")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `received message hides clock-skew note when claimed time equals received time`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedAt = MessageDetailTestFixtures.TEST_TIMESTAMP,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Sent by Sender").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Sender's local time (may differ from yours)")
            .assertDoesNotExist()
    }

    @Test
    fun `received message with unknown sender key renders signature card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    signatureStatus = SignatureStatus.SOURCE_UNKNOWN,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Signature").performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithText("Sender identity unknown")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `received message without signature status renders no signature card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(isFromMe = false, status = "received"),
            ),
        )

        composeTestRule.onNodeWithText("Signature").assertDoesNotExist()
    }

    @Test
    fun `propagation-fetched received message still renders delivery method card`() {
        // Hop count, interface and signal metrics are all null for propagation fetches; the
        // method card is the only content below the two timestamps and must not be skipped.
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    deliveryMethod = "propagated",
                ),
            ),
        )

        composeTestRule.onNodeWithText("Delivery Method").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Propagated").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `received message with rssi renders signal strength card with band`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedRssi = -65,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Signal Strength").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Good (-65 dBm)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `received message with snr renders signal quality card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    isFromMe = false,
                    status = "received",
                    receivedSnr = 2.5f,
                ),
            ),
        )

        composeTestRule.onNodeWithText("Signal Quality").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Fair (2.5 dB)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `received message without signal metrics renders no signal cards`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(isFromMe = false, status = "received"),
            ),
        )

        composeTestRule.onNodeWithText("Signal Strength").assertDoesNotExist()
        composeTestRule.onNodeWithText("Signal Quality").assertDoesNotExist()
    }

    @Test
    fun `sent message with interface renders sent-via card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    status = "delivered",
                    deliveryMethod = "direct",
                    sentInterface = "AutoInterface",
                ),
            ),
        )

        composeTestRule.onNodeWithText("Sent Via").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("AutoInterface").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `sent message without interface renders no sent-via card`() {
        renderMessage(
            MessageDetailTestFixtures.createMessageUi(
                MessageDetailTestFixtures.MessageConfig(
                    status = "delivered",
                    deliveryMethod = "direct",
                ),
            ),
        )

        composeTestRule.onNodeWithText("Sent Via").assertDoesNotExist()
    }
}
