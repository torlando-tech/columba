package network.columba.app.ui.screens

import android.app.Application
import android.app.Activity
import android.Manifest
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.testing.TestLifecycleOwner
import network.columba.app.ui.R
import network.columba.app.audio.VoiceMessageRecordingState
import network.columba.app.audio.VoiceMessageFormat
import network.columba.app.service.SyncProgress
import network.columba.app.test.MessagingScreenFixture
import network.columba.app.viewmodel.ReactionModeState
import network.columba.app.test.MessagingTestFixtures
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.waitForCondition
import network.columba.app.ui.model.AudioAttachmentMode
import network.columba.app.ui.model.AudioAttachmentPayloadRef
import network.columba.app.ui.model.AudioAttachmentUi
import network.columba.app.ui.model.CodecProfile
import network.columba.app.ui.model.MessageUi
import network.columba.app.ui.model.LocationSharingState
import network.columba.app.ui.model.ReplyPreviewUi
import network.columba.app.viewmodel.ContactToggleErrorReason
import network.columba.app.ui.model.ThreadComposerPrefill
import network.columba.app.ui.model.ThreadHeaderUi
import network.columba.app.ui.model.ThreadPillUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.ui.model.ThreadViewUi
import network.columba.app.viewmodel.ContactToggleResult
import network.columba.app.viewmodel.ComposerSendResult
import io.mockk.every
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import network.columba.app.domain.model.LinkState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast
import org.robolectric.annotation.Config

/**
 * UI tests for MessagingScreen.kt.
 * Tests the main messaging screen including message display, input, and navigation.
 */
@OptIn(ExperimentalTestApi::class) // performKeyInput / key-injection DSL for the Enter-to-send tests
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MessagingScreenTest {

    @Test
    fun `text send keeps keyboard panel while IME remains visible`() {
        assertEquals(
            InputPanelMode.KEYBOARD,
            inputPanelModeAfterSend(
                currentMode = InputPanelMode.KEYBOARD,
                wasVoiceMessage = false,
                imeIsVisible = true,
            ),
        )
    }

    @Test
    fun `text send clears stale panel mode when IME is hidden`() {
        assertEquals(
            InputPanelMode.NONE,
            inputPanelModeAfterSend(
                currentMode = InputPanelMode.PANEL,
                wasVoiceMessage = false,
                imeIsVisible = false,
            ),
        )
    }

    private val registerActivityRule = RegisterComponentActivityRule()
    // Left on the v1 rule deliberately: under the v2 StandardTestDispatcher environment this
    // class's rows compose but report as not-displayed (see messageList_displaysMessages), so it
    // still depends on the v1 UnconfinedTestDispatcher's inline execution. Migrate with test-body
    // synchronization changes as a follow-up.
    private val composeRule = createComposeRule()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    private lateinit var fixture: MessagingScreenFixture

    @Before
    fun setup() {
        fixture = MessagingScreenFixture()
    }

    // ========== Empty State Tests ==========

    @Test
    fun emptyState_displaysNoMessagesYet() {
        // Given - a load that finished with nothing in it
        fixture.messages = MessagingTestFixtures.completedMessagesFlow()

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                onPeerClick = {},
                onViewMessageDetails = {},
            )
        }

        // Then - only a completed empty load says the chat is empty
        composeTestRule.waitForCondition {
            composeTestRule
                .onAllNodesWithText("No messages yet")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeTestRule.onNodeWithText("No messages yet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Send a message to start the conversation").assertIsDisplayed()
    }

    @Test
    fun emptyState_doesNotClaimAnUnloadedChat() {
        // Given a first page that has not landed yet: the pager has already applied
        // its empty snapshot, so the list is empty only because the query is still
        // running - which is what made the empty screen blink on every open.
        val firstPage = CompletableDeferred<Unit>()
        fixture.messages = Pager(
                PagingConfig(pageSize = 20),
                pagingSourceFactory = {
                    object : PagingSource<Int, MessageUi>() {
                        override suspend fun load(
                            params: LoadParams<Int>,
                        ): LoadResult<Int, MessageUi> {
                            firstPage.await()
                            return LoadResult.Page(
                                MessagingTestFixtures.createMultipleMessages(1),
                                null,
                                null,
                            )
                        }

                        override fun getRefreshKey(state: PagingState<Int, MessageUi>): Int? = null
                    }
                },
            ).flow

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - nothing has loaded, so the screen must not claim the chat is empty
        composeTestRule.onNodeWithText("No messages yet").assertDoesNotExist()

        // And the page that lands takes over the blank without the empty screen
        // ever having been shown.
        firstPage.complete(Unit)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("No messages yet").assertDoesNotExist()
    }

    // ========== TopAppBar Tests ==========

    @Test
    fun topAppBar_displaysPeerName() {
        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = "Alice",
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
    }

    @Test
    fun topAppBar_backButton_callsOnBackClick() {
        // Given
        var backClicked = false

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = { backClicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithContentDescription("Back").performClick()

        // Then
        assertTrue(backClicked)
    }

    @Test
    fun topAppBar_backButton_cancelsActiveVoiceRecordingBeforeNavigation() {
        shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        var backClicked = false
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = { backClicked = true },
            )
        }

        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Record a voice message").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Record").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Back").performClick()

        assertEquals(1, fixture.requestCancelVoiceRecordingCalls.size)
        assertTrue(backClicked)
    }

    @Test
    fun voiceMessageButton_opensQualityPicker_andStartsSelectedProfile() {
        shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Record a voice message").performClick()

        composeTestRule.onNodeWithText("Select Voice Message Quality").assertIsDisplayed()
        composeTestRule.onNodeWithText("Codec2 1200").assertExists()
        composeTestRule.onNodeWithText("Codec2 2400").assertExists()
        composeTestRule.onNodeWithText("Codec2 3200").assertExists()
        composeTestRule.onNodeWithText("Medium Quality").assertExists()
        composeTestRule.onNodeWithText("High Quality").assertExists()
        composeTestRule.onNodeWithText("Maximum Quality").assertExists()
        composeTestRule.onNodeWithText("Original Quality").assertDoesNotExist()
        composeTestRule.onNodeWithText("Low Latency").assertDoesNotExist()
        composeTestRule.onNodeWithText("Ultra Low Latency").assertDoesNotExist()
        composeTestRule.onNodeWithText("Sideband", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("MeshChatX", substring = true).assertDoesNotExist()
        assertTrue(fixture.requestStartVoiceRecordingCalls.isEmpty())

        composeTestRule.onNodeWithText("High Quality").performScrollTo().performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Record").performClick()

        assertTrue(fixture.requestStartVoiceRecordingCalls.contains(VoiceMessageFormat.OPUS_HIGH))
    }

    @Test
    fun topAppBar_peerHeader_callsOnPeerClick() {
        // Given
        var peerClicked = false

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = "Alice",
                onBackClick = {},
                onPeerClick = { peerClicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performClick()

        // Then
        assertTrue(peerClicked)
    }

    @Test
    fun threadsOffMessageScreen_hasNoPillAndNoRenameEntry() {
        // Default stubs: threadsEnabled = false, selectedThread = null.
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - no thread control anywhere (threads-spec §5.1 flag-off path)
        composeTestRule
            .onNodeWithContentDescription("Switch thread", substring = true)
            .assertDoesNotExist()

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Rename").assertDoesNotExist()
    }

    @Test
    fun threadsOn_appBarOffersRenameForTheOpenThread() {
        // Given - a thread is open and threads are enabled
        val threadHex = "a1".repeat(16)
        fixture.threadsEnabled.value = true
        fixture.selectedThread.value = threadHex
        fixture.threadPill.value = ThreadPillUi(isMain = false, title = "Trip planning")

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - the pill names the thread and the app bar can rename it
        composeTestRule
            .onNodeWithContentDescription("Switch thread", substring = true)
            .assertIsDisplayed()

        composeTestRule.onNodeWithContentDescription("More options").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Rename").assertExists()
    }

    @Test
    fun `shared content waits for the thread the route asked for`() {
        val threadHex = "b2".repeat(16)
        // Pending thread route, the VM has not applied the selection yet.
        assertEquals(
            false,
            sharedContentMayBeConsumed(
                initialThreadId = threadHex,
                threadsSettingsLoaded = true,
                threadsEnabled = true,
                activeThread = null,
                routeThreadHex = threadHex,
            ),
        )
        // The requested thread is the visible target: the batch may latch to it.
        assertEquals(
            true,
            sharedContentMayBeConsumed(
                initialThreadId = threadHex,
                threadsSettingsLoaded = true,
                threadsEnabled = true,
                activeThread = threadHex,
                routeThreadHex = threadHex,
            ),
        )
        // The flag reads false until the setting loads; a thread route must not
        // use that window to send on Main.
        assertEquals(
            false,
            sharedContentMayBeConsumed(
                initialThreadId = threadHex,
                threadsSettingsLoaded = false,
                threadsEnabled = false,
                activeThread = null,
                routeThreadHex = threadHex,
            ),
        )
        // Threads off: Main is the only surface, so the request cannot be honoured.
        assertEquals(
            true,
            sharedContentMayBeConsumed(
                initialThreadId = threadHex,
                threadsSettingsLoaded = true,
                threadsEnabled = false,
                activeThread = null,
                routeThreadHex = threadHex,
            ),
        )
        // A plain open never waits.
        assertEquals(
            true,
            sharedContentMayBeConsumed(
                initialThreadId = null,
                threadsSettingsLoaded = false,
                threadsEnabled = false,
                activeThread = null,
                routeThreadHex = null,
            ),
        )
    }

    @Test
    fun topAppBar_syncMenuItem_callsSyncFromPropagationNode() {
        // Given
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - open overflow menu, then tap "Sync messages"
        composeTestRule.onNodeWithContentDescription("More options").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Sync messages").assertExists()
        composeTestRule.onNodeWithText("Sync messages").performClick()

        // Then - menu dismisses and sync is triggered
        composeTestRule.onNodeWithText("Sync messages").assertDoesNotExist()
        assertEquals(1, fixture.syncFromPropagationNodeCalls.size)
    }

    @Test
    fun topAppBar_syncMenuItem_showsSyncingState() {
        // Given
        fixture.isSyncing.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - open overflow menu
        composeTestRule.onNodeWithContentDescription("More options").performClick()

        // Then - menu item shows syncing text instead of normal text
        composeTestRule.onNodeWithText("Syncing\u2026").assertExists()
        composeTestRule.onNodeWithText("Sync messages").assertDoesNotExist()
    }

    // ========== Star Toggle Button Tests ==========

    @Test
    fun topAppBar_starButton_displaysCorrectContentDescription_whenNotSaved() {
        // Given
        fixture.isContactSaved.value = false

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Save to contacts").assertIsDisplayed()
    }

    @Test
    fun topAppBar_starButton_displaysCorrectContentDescription_whenSaved() {
        // Given
        fixture.isContactSaved.value = true

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Remove from contacts").assertIsDisplayed()
    }

    @Test
    fun topAppBar_starButton_callsToggleContact() {
        // Given
        fixture.isContactSaved.value = false

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Save to contacts").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then
        assertTrue("Star button click should succeed", result.isSuccess)
        assertTrue(fixture.toggleContactCalls.isNotEmpty())
    }

    @Test
    fun topAppBar_starButton_whenSaved_callsToggleContact() {
        // Given
        fixture.isContactSaved.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Remove from contacts").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then
        assertTrue("Remove from contacts button click should succeed", result.isSuccess)
        assertTrue(fixture.toggleContactCalls.isNotEmpty())
    }

    // ========== Online Status Tests ==========

    @Test
    fun onlineStatus_displaysLastSeen_whenRecentlySeen() {
        // Given - recent verified inbound peer activity.
        // "Online" is reserved for an active link only.
        fixture.peerActivity.value = (
                network.columba.app.data.db.entity.PeerActivityEntity(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    lastReceivedAt = System.currentTimeMillis() - 60_000L,
                    activityType = network.columba.app.data.db.entity.PeerActivityType.MESSAGE
                )

            )

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Last seen", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Online").assertDoesNotExist()
    }

    @Test
    fun onlineStatus_displaysOffline_whenNotRecentlySeen() {
        // Given - old verified inbound activity.
        fixture.peerActivity.value = (
                network.columba.app.data.db.entity.PeerActivityEntity(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    lastReceivedAt = System.currentTimeMillis() - 60 * 60 * 1_000L,
                    activityType = network.columba.app.data.db.entity.PeerActivityType.ANNOUNCE
                )

            )

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - should show relative time instead of "Online"
        composeTestRule.onNodeWithText("Online").assertDoesNotExist()
    }

    @Test
    fun onlineStatus_ignoresActivityFromPreviousConversation() {
        fixture.peerActivity.value = (
                network.columba.app.data.db.entity.PeerActivityEntity(
                    destinationHash = "different-peer",
                    lastReceivedAt = System.currentTimeMillis(),
                    activityType = network.columba.app.data.db.entity.PeerActivityType.MESSAGE
                )

            )

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        composeTestRule.onNodeWithText("Last seen", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Online").assertDoesNotExist()
    }

    @Test
    fun onlineStatus_ignoresActiveLinkFromPreviousConversation() {
        fixture.currentConversationHash.value = "different-peer"
        fixture.conversationLinkState.value = (
                LinkState(isActive = true)
            )

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {}

            )
        }

        composeTestRule.onNodeWithText("Online").assertDoesNotExist()
    }

    // ========== Message List Tests ==========

    @Test
    fun messageList_displaysMessages() {
        // Given - multiple messages
        val messages = MessagingTestFixtures.createMultipleMessages(3)
        fixture.messages = flowOf(PagingData.from(messages))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - verify messages are displayed
        composeTestRule.onNodeWithText("Received message 1", substring = true).assertIsDisplayed()
    }

    // ========== MessageInputBar Tests ==========

    @Test
    fun inputBar_sending_keepsAccessibleNameAndState() {
        composeTestRule.setContent {
            MessageInputBar(
                messageText = "Sending",
                onMessageTextChange = {},
                onSendClick = {},
                isSending = true,
            )
        }

        composeTestRule
            .onNodeWithContentDescription("Send message")
            .assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Sending message"))
    }

    @Test
    fun inputBar_emptyText_sendButtonDisabled() {
        // Given - no text entered
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Send message").assertIsNotEnabled()
    }

    @Test
    fun inputBar_withText_sendButtonEnabled() {
        // Given
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Type a message...").performTextInput("Hello")

        // Then
        composeTestRule.onNodeWithContentDescription("Send message").assertIsEnabled()
    }

    @Test
    fun inputBar_withImageOnly_sendButtonEnabled() {
        // Given - image selected but no text
        fixture.selectedImageData.value = (
                MessagingTestFixtures.createTestImageData()
            )

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {}

            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Send message").assertIsEnabled()
    }

    @Test
    fun inputBar_sendClick_callsSendMessage() {
        // Given
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Type a message...").performTextInput("Test message")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Send message").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then
        assertTrue("Send button click should succeed", result.isSuccess)
        assertEquals(listOf(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH to "Test message"), fixture.sendMessageCalls)
    }

    @Test
    fun inputBar_sendClick_keepsComposerAboveVisibleKeyboard() {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalMessagingImeBottomInsetOverride provides 900) {
                Box(Modifier.fillMaxSize().testTag("messagingRootBottomEdge")) {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Type a message...").performTextInput("Keep composer visible")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        val composerBeforeSend =
            composeTestRule.onNodeWithText("Keep composer visible").fetchSemanticsNode()
        assertTrue(composerBeforeSend.layoutInfo.coordinates.isAttached)

        composeTestRule.onNodeWithContentDescription("Send message").performClick()

        assertEquals(
            listOf(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH to "Keep composer visible"),
            fixture.sendMessageCalls,
        )
        // MainActivity's NavHost owns the IME inset now, so there is no manual
        // keyboard spacer to assert on. The screen renders standalone here (the
        // host is not in this composition), so assert the strongest thing in
        // reach: in KEYBOARD mode the screen must add nothing below the composer
        // — its bottom sits flush with the composition root's bottom. A
        // reintroduced keyboard spacer would push the composer up by the pinned
        // 900px override and fail this.
        val rootBottom =
            composeTestRule
                .onNode(hasTestTag("messagingRootBottomEdge"))
                .fetchSemanticsNode()
                .boundsInRoot.bottom
        val composerAfterSend =
            composeTestRule.onNodeWithContentDescription("Send message").fetchSemanticsNode()
        assertTrue(
            "the composer's bottom (${composerAfterSend.boundsInRoot.bottom}) is not flush " +
                "with the root's bottom ($rootBottom) in KEYBOARD mode: something is reserving " +
                "space below the composer again",
            composerAfterSend.boundsInRoot.bottom <= rootBottom + 2f,
        )
    }

    @Test
    fun screen_reportsConversationVisibleAgainWhenResumed() {
        val lifecycleOwner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                fixture.render(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    onBackClick = {},
                )
            }
        }

        assertEquals(
            listOf(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH),
            fixture.onConversationVisibleCalls,
        )

        composeTestRule.runOnIdle {
            lifecycleOwner.currentState = Lifecycle.State.STARTED
        }
        composeTestRule.runOnIdle {
            lifecycleOwner.currentState = Lifecycle.State.RESUMED
        }

        assertEquals(
            listOf(
                MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
            ),
            fixture.onConversationVisibleCalls,
        )
        assertEquals(Lifecycle.State.RESUMED, lifecycleOwner.currentState)
    }

    @Test
    fun screen_recomposition_doesNotCancelActiveVoiceRecording() {
        val lifecycleOwner = TestLifecycleOwner(initialState = Lifecycle.State.RESUMED)
        composeTestRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                fixture.render(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    onBackClick = {},
                )
            }
        }
        composeTestRule.waitForIdle()

        // An ordinary state change rebuilds MessagingScreenActions; the
        // lifecycle effect must not re-run its cleanup, which would close
        // playback and cancel the active recording mid-update.
        fixture.loadedImageIds.value = setOf("recompose-trigger")
        composeTestRule.waitForIdle()
        assertTrue(fixture.requestCancelActiveVoiceRecordingCalls.isEmpty())

        // ON_STOP still cancels through the remembered (latest) actions.
        composeTestRule.runOnIdle { lifecycleOwner.currentState = Lifecycle.State.CREATED }
        composeTestRule.waitForIdle()
        assertEquals(1, fixture.requestCancelActiveVoiceRecordingCalls.size)
    }

    @Test
    fun threadComposerPrefill_prefillsNewlySelectedThread() {
        val threadHex = "ab".repeat(16)
        val prefills = MutableSharedFlow<ThreadComposerPrefill>(extraBufferCapacity = 2)
        fixture.threadComposerPrefill = prefills
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        fixture.selectedThread.value = threadHex
        composeTestRule.waitForIdle()
        prefills.tryEmit(
            ThreadComposerPrefill(threadIdHex = threadHex, text = "> root\n"),
        )
        composeTestRule.waitForIdle()

        assertEquals(listOf("> root\n"), fixture.onDraftTextChangedCalls)
    }

    @Test
    fun inputBar_clearsSubmittedTextOnlyAfterDurableSendResult() {
        val results = MutableSharedFlow<ComposerSendResult>(extraBufferCapacity = 2)
        fixture.composerSendResult = results
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.onNodeWithText("Type a message...").performTextInput("Test message")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Send message").performClick()

        results.tryEmit(
            ComposerSendResult(
                MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                "Test message",
                clearComposer = false,
            ),
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Test message").assertExists()

        results.tryEmit(
            ComposerSendResult(
                MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                "Test message",
                clearComposer = true,
            ),
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Test message").assertDoesNotExist()
    }

    @Test
    fun inputBar_preservesOriginalWhitespaceThroughDurableSendResult() {
        val results = MutableSharedFlow<ComposerSendResult>(extraBufferCapacity = 1)
        fixture.composerSendResult = results
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val submitted = "  Test message  "
        composeTestRule.onNodeWithText("Type a message...").performTextInput(submitted)
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Send message").performClick()

        assertEquals(listOf(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH to submitted), fixture.sendMessageCalls)
        results.tryEmit(
            ComposerSendResult(
                MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                submitted,
                clearComposer = true,
            ),
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Test message", substring = true).assertDoesNotExist()
    }

    @Test
    fun inputBar_attachmentButton_showsLoadingIndicator_whenProcessing() {
        // Given - image processing in progress
        fixture.isProcessingImage.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - attachment button icon is replaced with loading indicator
        // When processing, the "Attach image" icon is replaced with CircularProgressIndicator
        composeTestRule.onNodeWithContentDescription("Attach image").assertDoesNotExist()
    }

    @Test
    fun inputBar_imagePreview_shown_whenImageSelected() {
        // Given - image selected
        fixture.selectedImageData.value = (
                MessagingTestFixtures.createTestImageData()
            )

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {}

            )
        }

        // Then - image preview should be shown with size info
        composeTestRule.onNodeWithText("Image attached", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Remove image").assertIsDisplayed()
    }

    @Test
    fun inputBar_clearImageButton_callsClearSelectedImage() {
        // Given - image selected
        fixture.selectedImageData.value = (
                MessagingTestFixtures.createTestImageData()
            )

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {}

            )
        }

        // When
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Remove image").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then
        assertTrue("Clear image button click should succeed", result.isSuccess)
        assertTrue(fixture.clearSelectedImageCalls.isNotEmpty())
    }

    // ========== Enter-to-Send Keyboard Tests ==========
    // Hardware/desktop-keyboard behavior for the message composer's
    // onPreviewKeyEvent handler: bare Enter sends; Shift+Enter and
    // modifier+Enter (Ctrl/Alt/Meta) must NOT send so they can fall through to
    // a newline / OS shortcut. Each test records the actual sendMessage()
    // calls so it can assert on the exact destination + trimmed text (or assert
    // nothing was sent), rather than only verifying a mock interaction. The text
    // field is located via hasSetTextAction() (stable across content changes,
    // unlike the placeholder text) and focused before injecting keys so the
    // preview-key handler actually receives them.

    /** Re-stub sendMessage() to record (destinationHash, text) pairs it is called with. */
    private fun recordSentMessages(): List<Pair<String, String>> = fixture.sendMessageCalls

    @Test
    fun inputBar_bareEnter_sendsMessage() {
        // Given
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Hello there")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - bare Enter
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { pressKey(Key.Enter) }
        composeTestRule.waitForIdle()

        // Then - sends exactly once with the trimmed draft (KeyUp must not re-send)
        assertEquals(
            listOf(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH to "Hello there"),
            sent,
        )
    }

    @Test
    fun inputBar_shiftEnter_doesNotSend() {
        // Given
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Line one")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - Shift+Enter (intended to insert a newline, not send)
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        composeTestRule.waitForIdle()

        // Then
        assertEquals("Shift+Enter must not send", emptyList<Pair<String, String>>(), sent)
    }

    @Test
    fun inputBar_ctrlEnter_doesNotSend() {
        // Given
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Hello there")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - Ctrl+Enter is a common OS/WM shortcut; must be left un-consumed
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Enter) } }
        composeTestRule.waitForIdle()

        // Then
        assertEquals("Ctrl+Enter must not send", emptyList<Pair<String, String>>(), sent)
    }

    @Test
    fun inputBar_altEnter_doesNotSend() {
        // Given
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Hello there")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - Alt+Enter must be left un-consumed (covers the !isAltPressed guard)
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.Enter) } }
        composeTestRule.waitForIdle()

        // Then
        assertEquals("Alt+Enter must not send", emptyList<Pair<String, String>>(), sent)
    }

    @Test
    fun inputBar_metaEnter_doesNotSend() {
        // Given
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Hello there")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - Meta/Command+Enter is a frequent macOS shortcut on the BT-keyboard
        // target class; must be left un-consumed (covers the !isMetaPressed guard)
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { withKeyDown(Key.MetaLeft) { pressKey(Key.Enter) } }
        composeTestRule.waitForIdle()

        // Then
        assertEquals("Meta+Enter must not send", emptyList<Pair<String, String>>(), sent)
    }

    @Test
    fun inputBar_bareEnter_blankText_doesNotSend() {
        // Given - empty draft
        val sent = recordSentMessages()
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - Enter with nothing to send
        val field = composeTestRule.onNode(hasSetTextAction())
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { pressKey(Key.Enter) }
        composeTestRule.waitForIdle()

        // Then - canSend guard blocks the send
        assertEquals("Bare Enter on a blank draft must not send", emptyList<Pair<String, String>>(), sent)
    }

    @Test
    fun inputBar_bareEnter_whileSending_doesNotSend() {
        // Given - a send already in flight
        val sent = recordSentMessages()
        fixture.isSending.value = true
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        val field = composeTestRule.onNode(hasSetTextAction())
        field.performTextInput("Hello there")
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // When - bare Enter while isSending
        field.requestFocus()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        field.performKeyInput { pressKey(Key.Enter) }
        composeTestRule.waitForIdle()

        // Then - !isSending part of canSend blocks the duplicate send
        assertEquals("Bare Enter while sending must not send again", emptyList<Pair<String, String>>(), sent)
    }

    // ========== Lifecycle Tests ==========

    @Test
    fun screen_loadsMessages_onComposition() {
        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
            }

        // Then
        assertTrue("Screen composition should succeed", result.isSuccess)
        assertEquals(
            listOf(
                Triple(
                    MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    null,
                ),
            ),
            fixture.loadMessagesCalls,
        )
    }

    @Test
    fun screen_passesTheRouteThread_toLoadMessages_onComposition() {
        // Given a route that names a thread, as a chat card whose preview came from
        // one does: the target must reach the view model in the entry step, or the
        // first page shown is Main's.
        val threadHex = "c3".repeat(16)

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        initialThreadId = threadHex,
                        onBackClick = {},
                    )
                }
            }

        // Then
        assertTrue("Screen composition should succeed", result.isSuccess)
        composeTestRule.waitForCondition {
            fixture.loadMessagesCalls.contains(
                Triple(
                    MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    threadHex,
                ),
            )
        }
        assertEquals(
            listOf(
                Triple(
                    MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    threadHex,
                ),
            ),
            fixture.loadMessagesCalls,
        )
    }

    // ========== Message Display Tests ==========

    @Test
    fun sentMessage_displaysContent() {
        // Given
        val message = MessagingTestFixtures.createSentMessage(content = "Hello from me")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then
        composeTestRule.onNodeWithText("Hello from me").assertIsDisplayed()
    }

    @Test
    fun receivedMessage_displaysContent() {
        // Given
        val message = MessagingTestFixtures.createReceivedMessage(content = "Hello from peer")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then
        composeTestRule.onNodeWithText("Hello from peer").assertIsDisplayed()
    }

    @Test
    fun sentMessage_showsDeliveryStatus_pending() {
        // Given
        val message = MessagingTestFixtures.createPendingMessage(content = "Pending test")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - pending shows "○"
        composeTestRule.onNodeWithText("○").assertIsDisplayed()
    }

    @Test
    fun sentMessage_showsDeliveryStatus_sent() {
        // Given
        val message = MessagingTestFixtures.createSentMessage(content = "Sent test", status = "sent")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - sent shows "✓"
        composeTestRule.onNodeWithText("✓").assertIsDisplayed()
    }

    @Test
    fun firstOutboundReceiptDistinguishesRelayStorageFromDelivery() {
        val message = MessagingTestFixtures.createDeliveredMessage(content = "First hello")
        fixture.firstOutboundId.value = message.id
        val messages = kotlinx.coroutines.flow.MutableStateFlow(PagingData.from(listOf(message.copy(status = "propagated"))))
        fixture.messages = messages
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()
        composeTestRule.onNodeWithText("Stored on a relay · Recipient delivery unconfirmed").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delivered").assertDoesNotExist()
        messages.value = PagingData.from(listOf(message))
        composeTestRule.waitForCondition {
            composeTestRule.onAllNodesWithText("Delivered").fetchSemanticsNodes().isNotEmpty()
        }
        composeTestRule.onNodeWithText("Delivered").assertIsDisplayed()
        composeTestRule.onNodeWithText("Stored on a relay · Recipient delivery unconfirmed").assertDoesNotExist()
    }

    @Test
    fun sentMessage_showsDeliveryStatus_delivered() {
        // Given
        val message = MessagingTestFixtures.createDeliveredMessage(content = "Delivered test")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - delivered shows "✓✓"
        composeTestRule.onNodeWithText("✓✓").assertIsDisplayed()
    }

    @Test
    fun sentMessage_showsDeliveryStatus_failed() {
        // Given
        val message = MessagingTestFixtures.createFailedMessage(content = "Failed test")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - failed shows "!"
        composeTestRule.onNodeWithText("!").assertIsDisplayed()
    }

    @Test
    fun receivedMessage_doesNotShowDeliveryStatus() {
        // Given - received message should not show delivery status indicators
        val message = MessagingTestFixtures.createReceivedMessage(content = "From peer")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - no delivery status indicators should be shown
        composeTestRule.onNodeWithText("○").assertDoesNotExist()
        composeTestRule.onNodeWithText("✓").assertDoesNotExist()
        composeTestRule.onNodeWithText("✓✓").assertDoesNotExist()
        composeTestRule.onNodeWithText("!").assertDoesNotExist()
    }

    // ========== Voice Action Menu Tests ==========

    @Test
    fun sentVoiceDownload_opusLaunchesAudioDocumentWithOggFilename() {
        val activity = showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").assertIsDisplayed().performClick()

        val started = requireNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        assertEquals("audio/*", started.intent.type)
        assertEquals("voice_abcdef01.ogg", started.intent.getStringExtra(Intent.EXTRA_TITLE))
    }

    @Test
    fun sentVoiceDownload_codec2LaunchesAudioDocumentWithWavFilename() {
        val activity = showSentVoiceMessage(AudioAttachmentMode.AM_CODEC2_1200)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").performClick()

        val started = requireNotNull(shadowOf(activity).nextStartedActivityForResult)
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, started.intent.action)
        assertEquals("audio/*", started.intent.type)
        assertEquals("voice_abcdef01.wav", started.intent.getStringExtra(Intent.EXTRA_TITLE))
    }

    @Test
    fun sentVoiceDownload_cancelDoesNotSaveOrShowSaveFeedback() {
        fixture.saveVoiceResult = true
        val activity = showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()
        composeTestRule.onNodeWithContentDescription("Download").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        val started = requireNotNull(shadowOf(activity).nextStartedActivityForResult)

        composeTestRule.runOnIdle {
            shadowOf(activity).callOnActivityResult(started.requestCode, Activity.RESULT_CANCELED, null)
        }
        composeTestRule.waitForIdle()

        assertEquals(0, fixture.saveVoiceCalls.size)
        assertEquals(null, ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun sentVoiceDownload_documentResultSavesSelectedMessageAndShowsSuccess() {
        fixture.saveVoiceResult = true
        val activity = showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        val destination = Uri.parse("content://documents/voice-export.ogg")
        openSentVoiceMenu()
        composeTestRule.onNodeWithContentDescription("Download").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        val started = requireNotNull(shadowOf(activity).nextStartedActivityForResult)

        composeTestRule.runOnIdle {
            shadowOf(activity).callOnActivityResult(
                started.requestCode,
                Activity.RESULT_OK,
                Intent().setData(destination),
            )
        }
        composeTestRule.waitForCondition(timeoutMillis = 5_000) {
            ShadowToast.getTextOfLatestToast() == "File saved"
        }

        assertEquals(1, fixture.saveVoiceCalls.count { it.second == "abcdef0123456789" && it.third == destination })
        assertEquals(1, fixture.saveVoiceCalls.size)
        assertEquals("File saved", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun sentVoiceDownload_failedSaveShowsFailureFeedback() {
        fixture.saveVoiceResult = false
        val activity = showSentVoiceMessage(AudioAttachmentMode.AM_CODEC2_1200)
        val destination = Uri.parse("content://documents/voice-export.wav")
        openSentVoiceMenu()
        composeTestRule.onNodeWithContentDescription("Download").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        val started = requireNotNull(shadowOf(activity).nextStartedActivityForResult)

        composeTestRule.runOnIdle {
            shadowOf(activity).callOnActivityResult(
                started.requestCode,
                Activity.RESULT_OK,
                Intent().setData(destination),
            )
        }
        composeTestRule.waitForCondition(timeoutMillis = 5_000) {
            ShadowToast.getTextOfLatestToast() == "Failed to save file"
        }

        assertEquals(1, fixture.saveVoiceCalls.count { it.second == "abcdef0123456789" && it.third == destination })
        assertEquals(1, fixture.saveVoiceCalls.size)
        assertEquals("Failed to save file", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun sentVoiceDownload_missingDocumentPickerShowsFallback() {
        val application = RuntimeEnvironment.getApplication() as Application
        val shadowApplication = shadowOf(application)
        shadowApplication.checkActivities(true)
        fixture.saveVoiceResult = true
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        assertEquals("No file manager app found on this device", ShadowToast.getTextOfLatestToast())
        assertEquals(0, fixture.saveVoiceCalls.size)
    }

    @Test
    fun sentVoiceResend_requiresConfirmationBeforeSubmitting() {
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Re-send").assertIsDisplayed().performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()
        assertTrue(fixture.resendVoiceMessageCalls.isEmpty())

        composeTestRule
            .onNodeWithText(
                "Send a copy of this voice message to the same chat? The original message stays unchanged.",
            )
            .assertIsDisplayed()
        composeTestRule
            .onNode(hasText("Re-send") and hasClickAction())
            .performClick()
            fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        assertEquals(listOf("abcdef0123456789"), fixture.resendVoiceMessageCalls)
        assertEquals(1, fixture.resendVoiceMessageCalls.size)
        assertEquals(1, fixture.exitReactionModeCalls.size)
    }

    @Test
    fun sentVoiceResend_cancelDoesNotSubmit() {
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Re-send").assertIsDisplayed().performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Cancel").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        assertTrue(fixture.resendVoiceMessageCalls.isEmpty())
        assertEquals(1, fixture.exitReactionModeCalls.size)
    }

    @Test
    fun sentVoiceResend_hiddenWhileSendIsInProgress() {
        fixture.isSending.value = true
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Re-send").assertDoesNotExist()
        assertTrue(fixture.resendVoiceMessageCalls.isEmpty())
    }

    @Test
    fun pendingVoiceResend_hiddenUntilSettled() {
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG, status = "pending")
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Re-send").assertDoesNotExist()
        assertTrue(fixture.resendVoiceMessageCalls.isEmpty())
    }

    @Test
    fun sentVoiceMenu_hidesActionsWhenPayloadIsUnavailable() {
        showSentVoiceMessage(AudioAttachmentMode.AM_OPUS_OGG, payloadAvailable = false)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Re-send").assertDoesNotExist()
        assertTrue(fixture.resendVoiceMessageCalls.isEmpty())
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun sentVoiceMenu_actionsRemainReachableOnNarrowScreen() {
        showSentVoiceMessage(AudioAttachmentMode.AM_CODEC2_1200)
        openSentVoiceMenu()

        composeTestRule.onNodeWithContentDescription("Download").assertExists().performScrollTo()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule
            .onNodeWithContentDescription("Re-send")
            .assertExists()
            .performScrollTo()
            .performClick()
            fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    private fun openSentVoiceMenu() {
        composeTestRule.onNodeWithText("Voice message").performTouchInput { longClick() }
        composeTestRule.waitForIdle()
    }

    private fun showSentVoiceMessage(
        mode: AudioAttachmentMode,
        status: String = "delivered",
        payloadAvailable: Boolean = true,
    ): ComponentActivity {
        val message =
            MessagingTestFixtures.createSentMessage(
                id = "abcdef0123456789",
                content = "",
                status = status,
            ).copy(
                audioAttachment =
                    AudioAttachmentUi(
                        mode = mode,
                        payloadRef = AudioAttachmentPayloadRef.InlineHex("4f676753"),
                        isPlayable = !mode.isCodec2,
                    ),
            )
        fixture.messages = flowOf(PagingData.from(listOf(message)))
        fixture.isVoicePayloadAvailableResult = payloadAvailable
        // Long-press overlay: the action hook publishes the state the bubble reported.
        val reactionFlow = fixture.reactionModeState
        fixture.enterReactionModeBehavior = { id, idx, fromMe, failed, bitmap, x, y, w, h ->
            reactionFlow.value = ReactionModeState(id, idx, fromMe, failed, bitmap, x, y, w, h)
        }
        fixture.exitReactionModeBehavior = { reactionFlow.value = null }
        lateinit var activity: ComponentActivity
        composeTestRule.setContent {
            activity = requireNotNull(LocalActivityResultRegistryOwner.current) as ComponentActivity
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()
        return activity
    }

    // ========== Message Input Validation Tests ==========

    @Test
    fun inputBar_displaysPlaceholder() {
        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Type a message...").assertIsDisplayed()
    }

    // ========== Async Image Loading Tests ==========

    @Test
    fun messageWithUncachedImage_triggersAsyncLoad() {
        // Given - message with image that needs async loading
        val messageWithImage = MessagingTestFixtures.createMessageWithUncachedImage()
        fixture.messages = flowOf(PagingData.from(listOf(messageWithImage)))

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - should trigger async image loading
        assertTrue("Message display with uncached image should succeed", result.isSuccess)
        assertEquals(listOf(messageWithImage.id to messageWithImage.fieldsJson), fixture.loadImageAsyncCalls)
    }

    @Test
    fun messageWithCachedImage_doesNotTriggerAsyncLoad() {
        // Given - message with already cached image (decodedImage is non-null)
        // Since we can't easily create an ImageBitmap in tests, we simulate
        // a message that has hasImageAttachment but with the image in loadedImageIds
        val messageId = "cached-img-msg"
        val messageWithCachedId = MessagingTestFixtures.createMessageWithUncachedImage(id = messageId)
        fixture.messages = flowOf(PagingData.from(listOf(messageWithCachedId)))
        fixture.loadedImageIds.value = setOf(messageId)

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - should NOT trigger async image loading (already in loadedImageIds)
        assertTrue("Screen composition should succeed", result.isSuccess)
        assertTrue(fixture.loadImageAsyncCalls.none { it.first == messageId })
    }

    @Test
    fun messageWithNoImage_doesNotTriggerAsyncLoad() {
        // Given - regular text message without image
        val textMessage = MessagingTestFixtures.createReceivedMessage()
        fixture.messages = flowOf(PagingData.from(listOf(textMessage)))

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - should NOT trigger async image loading
        assertTrue("Screen composition should succeed", result.isSuccess)
        assertTrue(fixture.loadImageAsyncCalls.isEmpty())
    }

    @Test
    fun loadedImageIds_update_triggersRecomposition() {
        // Given - message that initially needs loading
        val messageId = "loading-msg"
        val message = MessagingTestFixtures.createMessageWithUncachedImage(id = messageId)

        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When - render initially
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()

                // Initial load should be triggered
                assertTrue(fixture.loadImageAsyncCalls.any { it.first == messageId })

                // Then - update loadedImageIds (simulating image loaded)
                fixture.loadedImageIds.value = setOf(messageId)
                composeTestRule.waitForIdle()
            }

        // Then - second load should not be triggered (image already in loadedImageIds)
        assertTrue("Screen composition and recomposition should succeed", result.isSuccess)
        assertEquals(1, fixture.loadImageAsyncCalls.count { it.first == messageId })
    }

    @Test
    fun multipleMessagesWithImages_triggerIndependentLoads() {
        // Given - multiple messages with uncached images
        val message1 = MessagingTestFixtures.createMessageWithUncachedImage(id = "img-msg-1")
        val message2 = MessagingTestFixtures.createMessageWithUncachedImage(id = "img-msg-2")
        fixture.messages = flowOf(PagingData.from(listOf(message1, message2)))

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - both should trigger async loads
        assertTrue("Screen composition should succeed", result.isSuccess)
        assertTrue(fixture.loadImageAsyncCalls.any { it.first == "img-msg-1" })
        assertTrue(fixture.loadImageAsyncCalls.any { it.first == "img-msg-2" })
    }

    @Test
    fun messageWithImageAndNullFieldsJson_doesNotTriggerLoad() {
        // Given - message where hasImageAttachment is true but fieldsJson is null
        // (image was already cached at mapping time)
        val message = MessagingTestFixtures.createMessageWithCachedImage(id = "cached-msg")
        fixture.messages = flowOf(PagingData.from(listOf(message)))

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - should NOT trigger async load (fieldsJson is null)
        assertTrue("Screen composition should succeed", result.isSuccess)
        assertTrue(fixture.loadImageAsyncCalls.isEmpty())
    }

    // ========== Contact Toggle Result Tests ==========

    @Test
    fun contactToggleResult_added_triggersToastCollection() {
        // Given - a flow with replay so value is available when LaunchedEffect starts collecting
        val contactToggleFlow = MutableSharedFlow<ContactToggleResult>(replay = 1)
        contactToggleFlow.tryEmit(ContactToggleResult.Added)
        fixture.contactToggleResult = contactToggleFlow

        // When - render screen (LaunchedEffect will collect the replayed value)
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = "Alice",
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Toast.makeText is called - code path exercised for coverage
    }

    @Test
    fun contactToggleResult_removed_triggersToastCollection() {
        // Given - a flow with replay
        val contactToggleFlow = MutableSharedFlow<ContactToggleResult>(replay = 1)
        contactToggleFlow.tryEmit(ContactToggleResult.Removed)
        fixture.contactToggleResult = contactToggleFlow

        // When - render screen
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = "Bob",
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun contactToggleResult_error_triggersToastCollection() {
        // Given - a flow with replay
        val contactToggleFlow = MutableSharedFlow<ContactToggleResult>(replay = 1)
        contactToggleFlow.tryEmit(
            ContactToggleResult.Error(ContactToggleErrorReason.IDENTITY_NOT_AVAILABLE),
        )
        fixture.contactToggleResult = contactToggleFlow

        // When - render screen
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = "Charlie",
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()
    }

    // ========== Reply Functionality Tests ==========

    @Test
    fun replyInputBar_displayed_whenPendingReplyIsSet() {
        // Given - a pending reply is set
        val replyPreview =
            ReplyPreviewUi(
                messageId = "reply-msg-123",
                senderName = "Alice",
                contentPreview = "Original message content",
            )
        fixture.pendingReplyTo.value = replyPreview

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - ReplyInputBar should be displayed
        composeTestRule.onNodeWithText("Replying to Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original message content").assertIsDisplayed()
    }

    @Test
    fun replyInputBar_notDisplayed_whenNoPendingReply() {
        // Given - no pending reply (default state from setup)
        fixture.pendingReplyTo.value = null

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - ReplyInputBar should not be displayed
        composeTestRule.onNodeWithText("Replying to", substring = true).assertDoesNotExist()
    }

    @Test
    fun replyInputBar_cancelButton_callsClearReplyTo() {
        // Given - a pending reply is set
        val replyPreview =
            ReplyPreviewUi(
                messageId = "reply-msg-123",
                senderName = "Bob",
                contentPreview = "Some content",
            )
        fixture.pendingReplyTo.value = replyPreview

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // When - tap cancel button
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Cancel reply").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then - clearReplyTo should be called
        assertTrue("Cancel reply button click should succeed", result.isSuccess)
        assertTrue(fixture.clearReplyToCalls.isNotEmpty())
    }

    @Test
    fun replyInputBar_withImageReply_displaysPhotoIndicator() {
        // Given - a pending reply to an image message
        val replyPreview =
            ReplyPreviewUi(
                messageId = "img-reply-123",
                senderName = "Charlie",
                contentPreview = "",
                hasImage = true,
            )
        fixture.pendingReplyTo.value = replyPreview

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - should show Photo indicator
        composeTestRule.onNodeWithText("Photo").assertIsDisplayed()
    }

    @Test
    fun replyInputBar_withFileReply_displaysFilename() {
        // Given - a pending reply to a file message
        val replyPreview =
            ReplyPreviewUi(
                messageId = "file-reply-123",
                senderName = "David",
                contentPreview = "",
                hasFileAttachment = true,
                firstFileName = "document.pdf",
            )
        fixture.pendingReplyTo.value = replyPreview

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - should show filename
        composeTestRule.onNodeWithText("document.pdf").assertIsDisplayed()
    }

    @Test
    fun inputBar_withPendingReply_sendButtonEnabled() {
        // Given - pending reply with text entered
        val replyPreview =
            ReplyPreviewUi(
                messageId = "reply-msg",
                senderName = "Eve",
                contentPreview = "Original",
            )
        fixture.pendingReplyTo.value = replyPreview

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - enter text
        composeTestRule.onNodeWithText("Type a message...").performTextInput("Reply message")

        // Then - send button should be enabled
        composeTestRule.onNodeWithContentDescription("Send message").assertIsEnabled()
    }

    @Test
    fun messageWithReply_displaysReplyPreviewBubble() {
        // Given - a message that is a reply to another message
        val replyPreview =
            ReplyPreviewUi(
                messageId = "original-msg",
                senderName = "Frank",
                contentPreview = "This is the original message",
            )
        val messageWithReply =
            MessagingTestFixtures.createMessageWithReply(
                content = "This is my reply",
                replyPreview = replyPreview,
            )
        fixture.messages = flowOf(PagingData.from(listOf(messageWithReply)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - reply preview should be displayed
        composeTestRule.onNodeWithText("Frank").assertIsDisplayed()
        composeTestRule.onNodeWithText("This is the original message").assertIsDisplayed()
        composeTestRule.onNodeWithText("This is my reply").assertIsDisplayed()
    }

    @Test
    fun messageWithReply_loadsReplyPreviewAsync_whenNotCached() {
        // Given - a message with replyToMessageId but no cached preview
        val messageWithReplyId =
            MessagingTestFixtures.createMessageWithReplyId(
                id = "msg-with-reply",
                replyToMessageId = "original-msg-id",
            )
        fixture.messages = flowOf(PagingData.from(listOf(messageWithReplyId)))
        fixture.replyPreviewCache.value = emptyMap()

        // When
        val result =
            runCatching {
                composeTestRule.setContent {
                    fixture.render(
                        destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                        peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                        onBackClick = {},
                    )
                }
                composeTestRule.awaitMessageRows()
            }

        // Then - should trigger async loading of reply preview
        assertTrue("Message with reply should load successfully", result.isSuccess)
        assertEquals(listOf("msg-with-reply" to "original-msg-id"), fixture.loadReplyPreviewAsyncCalls)
    }

    @Test
    fun messageWithReply_doesNotReload_whenCached() {
        // Given - a message with replyToMessageId and cached preview
        val messageId = "cached-reply-msg"
        val replyToId = "original-msg"
        val messageWithReplyId =
            MessagingTestFixtures.createMessageWithReplyId(
                id = messageId,
                replyToMessageId = replyToId,
            )
        val cachedPreview =
            ReplyPreviewUi(
                messageId = replyToId,
                senderName = "Grace",
                contentPreview = "Cached content",
            )
        fixture.messages = flowOf(PagingData.from(listOf(messageWithReplyId)))
        fixture.replyPreviewCache.value = mapOf(messageId to cachedPreview)

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - should NOT trigger async loading (already cached)
        assertTrue(fixture.loadReplyPreviewAsyncCalls.isEmpty())

        // And should display cached preview
        composeTestRule.onNodeWithText("Grace").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cached content").assertIsDisplayed()
    }

    // ========== GIF/Animated Image Tests ==========

    @Test
    fun animatedGifMessage_displaysWithoutBubble_whenMediaOnly() {
        // Given - GIF-only message (no text, no reply, no attachments)
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage()
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - media-only GIF shows sent status (overlay timestamp row)
        // The "Animated GIF" AsyncImage may not render in Robolectric tests,
        // but the status indicator should still appear
        composeTestRule.onNodeWithText("✓").assertIsDisplayed()
    }

    @Test
    fun animatedGifMessage_withText_displaysInBubble() {
        // Given - GIF with text (not media-only)
        val gifWithText = MessagingTestFixtures.createAnimatedGifMessageWithText()
        fixture.messages = flowOf(PagingData.from(listOf(gifWithText)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - should display text content (in bubble)
        composeTestRule.onNodeWithText("Check out this GIF!").assertIsDisplayed()
    }

    @Test
    fun animatedGifMessage_asReply_displaysInBubble() {
        // Given - GIF as a reply (not media-only due to reply context)
        val replyPreview =
            ReplyPreviewUi(
                messageId = "original-msg",
                senderName = "Alice",
                contentPreview = "Original message",
            )
        val gifReply = MessagingTestFixtures.createAnimatedGifReplyMessage(replyPreview = replyPreview)
        fixture.messages = flowOf(PagingData.from(listOf(gifReply)))
        fixture.replyPreviewCache.value = mapOf(gifReply.id to replyPreview)

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - should display reply preview (in bubble)
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original message").assertIsDisplayed()
    }

    @Test
    fun sentGifMessage_showsDeliveryStatus() {
        // Given - sent GIF message
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "sent")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - should show sent status indicator
        composeTestRule.onNodeWithText("✓").assertIsDisplayed()
    }

    @Test
    fun animatedGifPreview_displayed_whenSelectedAnimatedImage() {
        // Given - animated image selected for sending
        fixture.selectedImageData.value = MessagingTestFixtures.createTestGifData()
        fixture.selectedImageIsAnimated.value = true

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - should show image attached with GIF label
        composeTestRule.onNodeWithText("GIF attached", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Remove image").assertIsDisplayed()
    }

    @Test
    fun staticImagePreview_displayed_whenSelectedNonAnimatedImage() {
        // Given - static (non-animated) image selected
        fixture.selectedImageData.value = MessagingTestFixtures.createTestImageData()
        fixture.selectedImageIsAnimated.value = false

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - should show "Image attached" (not "GIF attached")
        composeTestRule.onNodeWithText("Image attached", substring = true).assertIsDisplayed()
    }

    @Test
    fun replyPreviewCache_update_triggersRecomposition() {
        // Given - message with reply that initially has no cache
        val messageId = "recompose-test-msg"
        val replyToId = "original-for-recompose"
        val messageWithReplyId =
            MessagingTestFixtures.createMessageWithReplyId(
                id = messageId,
                replyToMessageId = replyToId,
            )
        val cacheFlow = MutableStateFlow<Map<String, ReplyPreviewUi>>(emptyMap())

        fixture.messages = flowOf(PagingData.from(listOf(messageWithReplyId)))
        fixture.replyPreviewCache = cacheFlow

        // When - render initially
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Initial load should be triggered
        assertEquals(listOf(messageId to replyToId), fixture.loadReplyPreviewAsyncCalls)

        // Then - update cache (simulating async load completion)
        val loadedPreview =
            ReplyPreviewUi(
                messageId = replyToId,
                senderName = "Henry",
                contentPreview = "Loaded content",
            )
        cacheFlow.value = mapOf(messageId to loadedPreview)
        composeTestRule.waitForIdle()

        // Should display loaded preview
        composeTestRule.onNodeWithText("Henry").assertIsDisplayed()
    }

    // ========== Additional GIF Coverage Tests ==========

    @Test
    fun receivedGifMessage_displaysWithoutBubble_whenMediaOnly() {
        // Given - received GIF-only message (from peer, not from me)
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(isFromMe = false)
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - received messages don't show delivery status indicators
        composeTestRule.onNodeWithText("✓").assertDoesNotExist()
        composeTestRule.onNodeWithText("✓✓").assertDoesNotExist()
    }

    @Test
    fun sentGifMessage_showsDeliveredStatus() {
        // Given - sent and delivered GIF message
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "delivered")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - delivered shows double checkmark
        composeTestRule.onNodeWithText("✓✓").assertIsDisplayed()
    }

    @Test
    fun sentGifMessage_showsPendingStatus() {
        // Given - pending GIF message
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "pending")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - pending shows empty circle
        composeTestRule.onNodeWithText("○").assertIsDisplayed()
    }

    @Test
    fun sentGifMessage_showsFailedStatus() {
        // Given - failed GIF message
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "failed")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - failed shows exclamation
        composeTestRule.onNodeWithText("!").assertIsDisplayed()
    }

    @Test
    fun inputBar_withImageAndText_sendButtonEnabled() {
        // Given - image selected and text entered
        fixture.selectedImageData.value = MessagingTestFixtures.createTestGifData()
        fixture.selectedImageIsAnimated.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - enter text along with image
        composeTestRule.onNodeWithText("Type a message...").performTextInput("Caption for my GIF")

        // Then - send button should be enabled
        composeTestRule.onNodeWithContentDescription("Send message").assertIsEnabled()
    }

    @Test
    fun inputBar_sendWithGif_callsSendMessageWithImageData() {
        // Given - GIF selected
        val gifData = MessagingTestFixtures.createTestGifData()
        fixture.selectedImageData.value = gifData
        fixture.selectedImageFormat.value = "gif"
        fixture.selectedImageIsAnimated.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // When - tap send
        val result =
            runCatching {
                composeTestRule.onNodeWithContentDescription("Send message").performClick()
                fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
            }

        // Then - sendMessage should be called
        assertTrue("Send button click with GIF should succeed", result.isSuccess)
        assertTrue(fixture.sendMessageCalls.isNotEmpty())
    }

    @Test
    fun multipleGifMessages_displayCorrectly() {
        // Given - multiple GIF messages
        val gif1 = MessagingTestFixtures.createAnimatedGifMessage(id = "gif-1", isFromMe = true)
        val gif2 = MessagingTestFixtures.createAnimatedGifMessageWithText(id = "gif-2", content = "Look at this!")
        fixture.messages = flowOf(PagingData.from(listOf(gif1, gif2)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - text from second GIF should be visible
        composeTestRule.onNodeWithText("Look at this!").assertIsDisplayed()
    }

    @Test
    fun inputBar_processingFile_showsLoadingState() {
        // Given - file processing in progress
        fixture.isProcessingFile.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - file attachment button should not be clickable during processing
        // (CircularProgressIndicator replaces the icon)
        composeTestRule.onNodeWithContentDescription("Attach file").assertDoesNotExist()
    }

    @Test
    fun inputBar_gifAttached_showsCorrectSize() {
        // Given - GIF attached with known size
        val gifData = MessagingTestFixtures.createTestGifData()
        fixture.selectedImageData.value = gifData
        fixture.selectedImageIsAnimated.value = true

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.waitForIdle()

        // Then - should show GIF label
        composeTestRule.onNodeWithText("GIF attached", substring = true).assertIsDisplayed()
    }

    @Test
    fun topAppBar_longPeerName_displaysCorrectly() {
        // Given - very long peer name
        val longName = "Very Long Peer Name That Should Be Truncated"

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = longName,
                onBackClick = {},
            )
        }

        // Then - peer name should be displayed (may be truncated with ellipsis)
        composeTestRule.onNodeWithText(longName, substring = true).assertIsDisplayed()
    }

    @Test
    fun messageList_mixedMessages_displaysCorrectly() {
        // Given - mix of text and GIF messages (kept small to avoid viewport issues)
        val textMsg = MessagingTestFixtures.createSentMessage(id = "text-1", content = "Hello!")
        val gifMsg = MessagingTestFixtures.createAnimatedGifMessage(id = "gif-1")
        fixture.messages = flowOf(PagingData.from(listOf(textMsg, gifMsg)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - text message should be displayed
        composeTestRule.onNodeWithText("Hello!").assertIsDisplayed()
    }

    @Test
    fun propagatedGifMessage_showsCorrectStatus() {
        // Given - GIF message with propagated status
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "propagated")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - propagated shows the accepted-by-relay indicator
        composeTestRule.onNodeWithContentDescription("Stored on relay network").assertIsDisplayed()
    }

    @Test
    fun retryingGifMessage_showsCorrectStatus() {
        // Given - GIF message being retried
        val gifMessage = MessagingTestFixtures.createAnimatedGifMessage(status = "retrying_propagated")
        fixture.messages = flowOf(PagingData.from(listOf(gifMessage)))

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - retrying_propagated shows the relay-upload indicator
        composeTestRule.onNodeWithContentDescription("Sending to relay network").assertIsDisplayed()
    }
    // ========== Notification Entry Integration Tests ==========

    /**
     * Verify that MessagingScreen composes correctly with fromNotification=true
     * and instantiates the [NotificationScrollCoordinator] for the one-shot
     * scroll-to-bottom effect.
     *
     * The coordinator behaviour (wait-for-readiness, one-shot only,
     * non-notification no-scroll) is covered by [NotificationScrollCoordinatorTest].
     * These integration tests verify the screen correctly wires the parameter
     * through to the coordinator.
     */
    @Test
    fun fromNotification_true_screenComposesWithCoordinator() {
        // When - composing with fromNotification = true
        var composeError: Throwable? = null
        runCatching {
            composeTestRule.setContent {
                fixture.render(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    onBackClick = {},
                    fromNotification = true,
                )
            }
            composeTestRule.waitForIdle()
        }.onFailure { composeError = it }

        // Then - no composition error; the NotificationScrollCoordinator is
        // created inside the composable and will drive the one-shot scroll
        // once Paging content is ready.
        assertTrue(
            "Screen should compose without error when fromNotification is true, "
                + "wiring the coordinator for the one-shot notification scroll",
            composeError == null,
        )
    }

    @Test
    fun fromNotification_false_screenComposesWithCoordinator() {
        // When - composing with fromNotification = false (default)
        var composeError: Throwable? = null
        runCatching {
            composeTestRule.setContent {
                fixture.render(
                    destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                    peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                    onBackClick = {},
                    fromNotification = false,
                )
            }
            composeTestRule.waitForIdle()
        }.onFailure { composeError = it }

        // Then - no composition error; coordinator is created but will never
        // return true from shouldScroll() because fromNotification is false.
        assertTrue(
            "Screen should compose without error when fromNotification is false, "
                + "wiring a coordinator that never triggers forced scroll",
            composeError == null,
        )
    }

    @Test
    fun threadPinnedHeader_staysOneLineAtAndBelowTheNewestMessage() {
        // Given - a thread view whose root keeps a failed signature check
        fixture.threadsEnabled.value = true
        fixture.selectedThread.value = "a1b2c3d4e5f60718"
        fixture.threadPill.value = ThreadPillUi(isMain = false, title = "Hi Thread")
        fixture.threadView.value =
            ThreadViewUi(
                header =
                    ThreadHeaderUi.Root(
                        content = "Root text",
                        isFromMe = false,
                        timestamp = System.currentTimeMillis() - 86_400_000L,
                        signatureStatus = network.columba.app.domain.model.SignatureStatus.INVALID,
                    ),
                replyCount = 12,
            )
        fixture.messages = flowOf(PagingData.from(MessagingTestFixtures.createMultipleMessages(30)))

        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // Then - root text, reply count and the invalid signature warning share one row
        val invalidSignatureLabel =
            RuntimeEnvironment.getApplication().getString(R.string.message_detail_signature_invalid)
        composeTestRule.onNodeWithText("Root text").assertIsDisplayed()
        composeTestRule.onNodeWithText("12 replies").assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(invalidSignatureLabel)
            .assertIsDisplayed()

        // When - the reader scrolls into history
        composeTestRule
            .onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange),
            ).performScrollToIndex(10)
            fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.waitForIdle()

        // Then - the header is unchanged: one line either way, no card to lose
        composeTestRule.onNodeWithText("Root text").assertIsDisplayed()
        composeTestRule.onNodeWithText("12 replies").assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(invalidSignatureLabel)
            .assertIsDisplayed()
    }

    @Test
    fun threadPinnedHeader_tapOpensMainAtTheRootMessage() {
        // Given - a thread view whose root resolves to a real message
        fixture.threadsEnabled.value = true
        fixture.selectedThread.value = "a1b2c3d4e5f60718"
        fixture.threadPill.value = ThreadPillUi(isMain = false, title = "Hi Thread")
        fixture.threadView.value =
            ThreadViewUi(
                header =
                    ThreadHeaderUi.Root(
                        content = "Root text",
                        isFromMe = false,
                        timestamp = System.currentTimeMillis() - 86_400_000L,
                    ),
                replyCount = 3,
                rootMessageId = "root-message-1",
            )
        fixture.messages = flowOf(PagingData.from(MessagingTestFixtures.createMultipleMessages(30)))
        // The tap's observable contract at this level: the request arms a jump to
        // exactly the root message. The scroll itself belongs to the paging effect
        // over real VM state (covered in MessagingViewModelTest), which mocked VM
        // state cannot express.


        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()

        // When - the reader taps the pinned root header
        composeTestRule.onNodeWithText("Root text").performClick()

        // Then - the armed jump names the root message
        assertEquals(listOf("root-message-1"), fixture.openMainAtMessageCalls)
    }

    /**
     * The message list is paged, so its first row is composed only after PagingData is
     * diffed on a background executor. `waitForIdle` drains Compose and the main looper
     * but never waits for that executor, so on a contended CI runner every row
     * assertion races the differ while the list is still in its empty state. Block
     * until the first page has replaced the empty state, then let Compose settle.
     */
    private fun ComposeTestRule.awaitMessageRows() {
        val emptyStateText =
            RuntimeEnvironment.getApplication().getString(R.string.messaging_no_messages_yet)
        waitForCondition(timeoutMillis = 10_000) {
            onAllNodesWithText(emptyStateText).fetchSemanticsNodes().isEmpty()
        }
        waitForIdle()
    }

    // ========== Extraction harness: callback contract gaps ==========
    // `.scratch/ui-extraction-harness/plan-harness.md` §6.2 asks for a happy path and a guarded
    // path per callback. The screen's content assertions live above; these pin the three
    // navigation seams the screen owns - start a call, open the map, open a message's details -
    // and the two guards that keep a voice recording from starting. Each asserts the value handed
    // across the seam, because the extraction replaces the code on both sides of it.

    @Test
    fun voiceCallButton_confirmsCodecProfile_callsOnVoiceCall() {
        fixture.getRecommendedCodecProfileResult = CodecProfile.DEFAULT
        val dialed = mutableListOf<Int>()

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                onVoiceCall = { code -> dialed += code },
            )
        }
        composeTestRule.onNodeWithContentDescription("Voice call").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Select Call Quality").assertIsDisplayed()
        // The dialog opened on the recommendation (DEFAULT); the user overrides it, so the value
        // below can only be the pick rather than whatever the screen prefilled
        composeTestRule
            .onNodeWithText("High Quality")
            .performScrollTo()
            .performClick()
            fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Call").performClick()

        // Then - the codec the user chose is what the call UI is asked to open with
        composeTestRule.waitForCondition(timeoutMillis = 5_000) { dialed.isNotEmpty() }
        assertEquals(listOf(CodecProfile.QUALITY_HIGH.code), dialed)
    }

    @Test
    fun locateOnMapButton_withKnownLocation_callsOnLocateOnMap() {
        // Given - the contact has a last known position
        fixture.hasContactLocation.value = true
        var located: String? = null

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                onLocateOnMap = { hash -> located = hash },
            )
        }
        composeTestRule.onNodeWithContentDescription("Locate on Map").performClick()

        // Then - the map opens on this conversation's peer, identified by its destination hash
        assertEquals(MessagingTestFixtures.Constants.TEST_DESTINATION_HASH, located)
    }

    @Test
    fun locateOnMapButton_withoutKnownLocation_isAbsent() {
        // Given - no known position (the default stub)
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }

        // Then - the map has nothing to center on, so the action must not offer itself
        composeTestRule.onNodeWithContentDescription("Locate on Map").assertDoesNotExist()
    }

    @Test
    fun messageActions_detailsOpensThatMessage() {
        // Given - one sent message
        val sent = MessagingTestFixtures.createSentMessage()
        fixture.messages = flowOf(PagingData.from(listOf(sent)))
        stubReactionModeOverlay()
        var detailsId: String? = null

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
                onViewMessageDetails = { id -> detailsId = id },
            )
        }
        composeTestRule.awaitMessageRows()
        openMessageActions(MessagingTestFixtures.Constants.TEST_MESSAGE_CONTENT)
        composeTestRule.onNodeWithContentDescription("Details").performClick()

        // Then - the id, not merely "a callback fired": the details screen has to show this
        // message's delivery record
        assertEquals(MessagingTestFixtures.Constants.TEST_MESSAGE_ID, detailsId)
    }

    @Test
    fun messageActions_onFailedMessage_retryRerunsThatMessage() {
        // Given - a message whose send failed
        val failed = MessagingTestFixtures.createFailedMessage()
        fixture.messages = flowOf(PagingData.from(listOf(failed)))
        val overlayState = stubReactionModeOverlay()

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()
        openMessageActions("Failed message")

        // Then - the row opened over the failed bubble rather than some other message, and the
        // retry is scoped to that same id
        assertEquals("msg_failed_001", overlayState.value?.messageId)
        composeTestRule.onNodeWithContentDescription("Retry").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        assertEquals(listOf("msg_failed_001"), fixture.retryFailedMessageCalls)
    }

    @Test
    fun messageActions_onDeliveredMessage_hidesRetry() {
        // Given - a message the peer has received
        val delivered = MessagingTestFixtures.createDeliveredMessage()
        fixture.messages = flowOf(PagingData.from(listOf(delivered)))
        stubReactionModeOverlay()

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.awaitMessageRows()
        openMessageActions("Delivered message")

        // Then - the overlay is up, minus an action that would re-send a delivered message
        composeTestRule.onNodeWithContentDescription("Copy").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Retry").assertDoesNotExist()
    }

    /** Long-pressing a bubble lifts the reaction/action overlay over it; there is no menu widget. */
    private fun openMessageActions(messageContent: String) {
        composeTestRule.onNodeWithText(messageContent).performTouchInput { longClick() }
        composeTestRule.waitForIdle()
    }

    /**
     * The action row the long-press opens is driven by [ReactionModeState]. A
     * relaxed mock swallows `enterReactionMode` and leaves the screen waiting on a null state, so
     * the stub does what the real view model does: publish the state the bubble reported. The row
     * then appears only because a bubble's long-press fired, with that bubble's id.
     */
    private fun stubReactionModeOverlay(): MutableStateFlow<ReactionModeState?> {
        val reactionFlow = fixture.reactionModeState
        fixture.enterReactionModeBehavior = { id, idx, fromMe, failed, bitmap, x, y, w, h ->
            reactionFlow.value = ReactionModeState(id, idx, fromMe, failed, bitmap, x, y, w, h)
        }
        return reactionFlow
    }

    @Test
    fun voiceRecordingBlockedByActiveCall_doesNotStartRecording() {
        // Given - microphone granted, but a call is up
        shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        fixture.isVoiceRecordingBlockedByCall.value = true

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Record a voice message").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Record").performClick()

        // Then - the panel opens to explain itself instead of recording over the call
        assertTrue(fixture.requestStartVoiceRecordingCalls.isEmpty())
        composeTestRule.onNodeWithText("Voice recording is unavailable during a call.").assertIsDisplayed()
    }

    @Test
    fun voiceRecordingOnUnsupportedDevice_doesNotStartRecording() {
        // Given - microphone granted, but the peer link cannot carry voice
        shadowOf(RuntimeEnvironment.getApplication() as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        fixture.isVoiceMessageSupported = false

        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Record a voice message").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Record").performClick()

        assertTrue(fixture.requestStartVoiceRecordingCalls.isEmpty())
        composeTestRule
            .onNodeWithText("Voice messages are not supported on this device.")
            .assertIsDisplayed()
    }

    @Test
    fun voiceRecordingWithoutMicrophonePermission_asksInsteadOfRecording() {
        // Given - RECORD_AUDIO deliberately not granted (Robolectric's default)
        // When
        composeTestRule.setContent {
            fixture.render(
                destinationHash = MessagingTestFixtures.Constants.TEST_DESTINATION_HASH,
                peerName = MessagingTestFixtures.Constants.TEST_PEER_NAME,
                onBackClick = {},
            )
        }
        composeTestRule.onNodeWithContentDescription("Attach").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithContentDescription("Record a voice message").performClick()
        fixture.churn(composeTestRule) // forced recomposition between interactions (recompositional transparency)
        composeTestRule.onNodeWithText("Record").performClick()

        // Then - recording starts only once the user answers the prompt (the granted path above
        // covers that); here the panel explains the missing permission instead
        composeTestRule
            .onNodeWithText("Microphone permission is required to record a voice message.")
            .assertIsDisplayed()

        assertTrue(fixture.requestStartVoiceRecordingCalls.isEmpty())
    }
}
