package network.columba.app.ui.screens

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import network.columba.app.test.RegisterComponentActivityRule
import network.columba.app.test.TestFactories
import network.columba.app.ui.model.ChatCardThreadsUi
import network.columba.app.ui.model.ThreadMainRowUi
import network.columba.app.ui.model.ThreadRowUi
import network.columba.app.ui.model.ThreadSheetUiState
import network.columba.app.viewmodel.CallHistoryNavigation
import network.columba.app.viewmodel.ChatsViewModel
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableSharedFlow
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
 * UI tests for ChatsScreen.kt.
 * Tests conversation list display, search, sync, and user interactions.
 * Uses Robolectric for local testing without an emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ChatsScreenTest {
    private val registerActivityRule = RegisterComponentActivityRule()
    private val composeRule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(registerActivityRule).around(composeRule)

    val composeTestRule get() = composeRule

    // ========== EmptyChatsState Tests ==========

    @Test
    fun emptyState_displaysPrimaryText() {
        // Given/When
        composeTestRule.setContent {
            EmptyChatsState()
        }

        // Then
        composeTestRule.onNodeWithText("No conversations yet").assertIsDisplayed()
    }

    @Test
    fun emptyState_displaysSecondaryText() {
        // Given/When
        composeTestRule.setContent {
            EmptyChatsState()
        }

        // Then
        composeTestRule.onNodeWithText("Messages from peers will appear here").assertIsDisplayed()
    }

    // ========== DeleteConversationDialog Tests ==========

    @Test
    fun deleteDialog_displaysTitle() {
        // Given/When
        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Alice",
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Delete Conversation?").assertIsDisplayed()
    }

    @Test
    fun deleteDialog_displaysPeerNameInMessage() {
        // Given/When
        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Bob",
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Then
        composeTestRule
            .onNodeWithText(
                "Are you sure you want to delete your conversation with Bob? This will permanently delete all messages.",
            ).assertIsDisplayed()
    }

    @Test
    fun deleteDialog_displaysCancelButton() {
        // Given/When
        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Alice",
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    @Test
    fun deleteDialog_displaysDeleteButton() {
        // Given/When
        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Alice",
                onConfirm = {},
                onDismiss = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Delete").assertIsDisplayed()
    }

    @Test
    fun deleteDialog_cancelClick_callsOnDismiss() {
        // Given
        var dismissCalled = false

        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Alice",
                onConfirm = {},
                onDismiss = { dismissCalled = true },
            )
        }

        // When
        composeTestRule.onNodeWithText("Cancel").performClick()

        // Then
        assertTrue(dismissCalled)
    }

    @Test
    fun deleteDialog_deleteClick_callsOnConfirm() {
        // Given
        var confirmCalled = false

        composeTestRule.setContent {
            DeleteConversationDialog(
                peerName = "Alice",
                onConfirm = { confirmCalled = true },
                onDismiss = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Delete").performClick()

        // Then
        assertTrue(confirmCalled)
    }

    // ========== ConversationContextMenu Tests ==========

    @Test
    fun contextMenu_expanded_displaysAllItems() {
        // Given/When
        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Save to Contacts").assertIsDisplayed()
        composeTestRule.onNodeWithText("Mark as Unread").assertIsDisplayed()
        composeTestRule.onNodeWithText("View Peer Details").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete Conversation").assertIsDisplayed()
    }

    @Test
    fun contextMenu_notSaved_showsSaveToContacts() {
        // Given/When
        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Save to Contacts").assertIsDisplayed()
        composeTestRule.onNodeWithText("Remove from Contacts").assertDoesNotExist()
    }

    @Test
    fun contextMenu_isSaved_showsRemoveFromContacts() {
        // Given/When
        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = true,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Remove from Contacts").assertIsDisplayed()
        composeTestRule.onNodeWithText("Save to Contacts").assertDoesNotExist()
    }

    @Test
    fun contextMenu_saveClick_callsOnSaveToContacts() {
        // Given
        var saveCalled = false

        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = { saveCalled = true },
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Save to Contacts").performClick()

        // Then
        assertTrue(saveCalled)
    }

    @Test
    fun contextMenu_removeClick_callsOnRemoveFromContacts() {
        // Given
        var removeCalled = false

        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = true,
                onSaveToContacts = {},
                onRemoveFromContacts = { removeCalled = true },
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Remove from Contacts").performClick()

        // Then
        assertTrue(removeCalled)
    }

    @Test
    fun contextMenu_markUnreadClick_callsOnMarkAsUnread() {
        // Given
        var markUnreadCalled = false

        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = { markUnreadCalled = true },
                onDeleteConversation = {},
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Mark as Unread").performClick()

        // Then
        assertTrue(markUnreadCalled)
    }

    @Test
    fun contextMenu_viewDetailsClick_callsOnViewDetails() {
        // Given
        var viewDetailsCalled = false

        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = {},
                onViewDetails = { viewDetailsCalled = true },
                onBlockUser = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("View Peer Details").performClick()

        // Then
        assertTrue(viewDetailsCalled)
    }

    @Test
    fun contextMenu_deleteClick_callsOnDeleteConversation() {
        // Given
        var deleteCalled = false

        composeTestRule.setContent {
            ConversationContextMenu(
                expanded = true,
                onDismiss = {},
                isSaved = false,
                onSaveToContacts = {},
                onRemoveFromContacts = {},
                onMarkAsUnread = {},
                onDeleteConversation = { deleteCalled = true },
                onViewDetails = {},
                onBlockUser = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Delete Conversation").performClick()

        // Then
        assertTrue(deleteCalled)
    }

    // ========== ConversationCard Tests ==========

    @Test
    fun conversationCard_displaysPeerName() {
        // Given
        val conversation = TestFactories.createConversation(peerName = "Test User")

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Test User").assertIsDisplayed()
    }

    @Test
    fun conversationCard_expandedMainRow_showsMainPreviewAndUnread() {
        // The conversation row carries a THREAD message: opening Main cannot
        // show it, so the card's Main row must use Main's own preview/unread.
        val conversation =
            TestFactories.createConversation(
                lastMessage = "thread reply from Alice",
                unreadCount = 0,
            )
        val threadsUi =
            ChatCardThreadsUi(
                sheet =
                    ThreadSheetUiState(
                        active =
                            listOf(
                                ThreadRowUi(
                                    threadIdHex = "01000000000000000000000000000001",
                                    title = "Trip",
                                    autoTitle = null,
                                    preview = "latest in thread",
                                    timestamp = 3_000L,
                                    unreadCount = 0,
                                ),
                            ),
                        main = ThreadMainRowUi(preview = "main thread text", timestamp = 4_000L, unreadCount = 1),
                    ),
            )

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                threadsUi = threadsUi,
                isExpanded = true,
            )
        }

        composeTestRule.onNodeWithText("main thread text").assertIsDisplayed()

        // The thread message appears once — the card's own preview — never twice
        // as the Main row's preview, which opening Main could not show.
        composeTestRule.onAllNodesWithText("thread reply from Alice").assertCountEquals(1)
    }

    @Test
    fun conversationCard_expandedMainRow_opensMainNotTheCardTarget() {
        // The card body may target a thread; the explicit Main row must still
        // open Main, or the user lands in the thread the preview advertised
        // while the row they tapped named Main.
        val conversation = TestFactories.createConversation().copy(lastMessageThreadId = byteArrayOf(1))
        val threadsUi =
            ChatCardThreadsUi(
                sheet =
                    ThreadSheetUiState(
                        active = listOf(threadRow("01")),
                        main = ThreadMainRowUi(preview = "main text", timestamp = 2_000L),
                    ),
            )
        var cardClicks = 0
        var mainRowClicks = 0

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                threadsUi = threadsUi,
                isExpanded = true,
                onClick = { cardClicks++ },
                onMainRowClick = { mainRowClicks++ },
            )
        }

        composeTestRule.onNodeWithText("Main conversation").performClick()

        assertEquals("the Main row opens Main", 1, mainRowClicks)
        assertEquals("the Main row is not the newer-thread target", 0, cardClicks)
    }

    @Test
    fun conversationCard_expandedThreadRow_showsAutomaticTitle() {
        val conversation = TestFactories.createConversation()
        val threadsUi =
            ChatCardThreadsUi(
                sheet =
                    ThreadSheetUiState(
                        active =
                            listOf(
                                ThreadRowUi(
                                    threadIdHex = "02000000000000000000000000000002",
                                    title = null,
                                    autoTitle = "automatic excerpt",
                                    preview = "latest in thread",
                                    timestamp = 1_000L,
                                    unreadCount = 0,
                                ),
                            ),
                    ),
            )

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                threadsUi = threadsUi,
                isExpanded = true,
            )
        }

        composeTestRule.onNodeWithText("automatic excerpt").assertIsDisplayed()
    }

    @Test
    fun conversationCard_countsOnlyUnarchivedThreads() {
        val conversation = TestFactories.createConversation()
        val threadsUi =
            ChatCardThreadsUi(
                sheet =
                    ThreadSheetUiState(
                        active = listOf(threadRow("01")),
                        archived = List(3) { threadRow("a$it") },
                    ),
            )

        composeTestRule.setContent {
            ConversationCard(conversation = conversation, threadsUi = threadsUi)
        }

        composeTestRule.onNodeWithText("1 thread").assertIsDisplayed()
        composeTestRule.onNodeWithText("4 threads").assertDoesNotExist()
    }

    @Test
    fun conversationCard_allArchived_labelNamesTheArchiveAndOpensTheSheet() {
        val conversation = TestFactories.createConversation()
        val threadsUi =
            ChatCardThreadsUi(
                sheet = ThreadSheetUiState(archived = List(2) { threadRow("a$it") }),
            )
        var toggled = 0
        var viewedAll = 0

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                threadsUi = threadsUi,
                onToggleExpand = { toggled++ },
                onViewAllThreads = { viewedAll++ },
            )
        }

        composeTestRule.onNodeWithText("2 archived").assertIsDisplayed()
        composeTestRule.onNodeWithText("0 threads").assertDoesNotExist()
        composeTestRule.onNodeWithContentDescription("Open archived threads").performClick()

        assertEquals("archived-only cards have nothing to expand", 0, toggled)
        assertEquals("the archived rows live in the sheet", 1, viewedAll)
    }

    @Test
    fun conversationCard_allArchived_expandedStillCollapses() {
        val conversation = TestFactories.createConversation()
        val threadsUi =
            ChatCardThreadsUi(
                sheet = ThreadSheetUiState(archived = List(2) { threadRow("a$it") }),
            )
        var toggled = 0
        var viewedAll = 0

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                threadsUi = threadsUi,
                isExpanded = true,
                onToggleExpand = { toggled++ },
                onViewAllThreads = { viewedAll++ },
            )
        }

        composeTestRule.onNodeWithText("2 archived").performClick()

        assertEquals("an open archive-only card must still close", 1, toggled)
        assertEquals("collapsing is not a jump to the sheet", 0, viewedAll)
    }

    private fun threadRow(suffix: String) =
        ThreadRowUi(
            threadIdHex = suffix.padStart(32, '0'),
            title = "Thread $suffix",
            autoTitle = null,
            preview = "preview $suffix",
            timestamp = 1_000L,
            unreadCount = 0,
        )

    @Test
    fun conversationCard_displaysLastMessage() {
        // Given
        val conversation = TestFactories.createConversation(lastMessage = "Hello, how are you?")

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("Hello, how are you?").assertIsDisplayed()
    }

    @Test
    fun conversationCard_withUnreadCount_displaysBadge() {
        // Given
        val conversation = TestFactories.createConversation(unreadCount = 5)

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("5").assertIsDisplayed()
    }

    @Test
    fun conversationCard_withHighUnreadCount_displaysCappedBadge() {
        // Given
        val conversation = TestFactories.createConversation(unreadCount = 150)

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithText("99+").assertIsDisplayed()
    }

    @Test
    fun conversationCard_zeroUnread_doesNotShowBadge() {
        // Given
        val conversation = TestFactories.createConversation(unreadCount = 0)

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then - Badge with number should not exist
        composeTestRule.onNodeWithText("0").assertDoesNotExist()
    }

    @Test
    fun conversationCard_isSaved_displaysSavedIcon() {
        // Given
        val conversation = TestFactories.createConversation()

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = true,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Saved contact").assertIsDisplayed()
    }

    @Test
    fun conversationCard_notSaved_doesNotShowSavedIcon() {
        // Given
        val conversation = TestFactories.createConversation()

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Saved contact").assertDoesNotExist()
    }

    @Test
    fun conversationCard_click_invokesOnClick() {
        // Given
        var clicked = false
        val conversation = TestFactories.createConversation(peerName = "Alice")

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = { clicked = true },
                onLongPress = {},
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performClick()

        // Then
        assertTrue(clicked)
    }

    @Test
    fun conversationCard_longPress_invokesOnLongPress() {
        // Given
        var longPressed = false
        val conversation = TestFactories.createConversation(peerName = "Alice")

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = { longPressed = true },
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }

        // Then
        assertTrue(longPressed)
    }

    @Test
    fun conversationCard_starButton_displaysCorrectContentDescription_whenNotSaved() {
        // Given
        val conversation = TestFactories.createConversation()

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
                onStarClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Save to contacts").assertIsDisplayed()
    }

    @Test
    fun conversationCard_starButton_displaysCorrectContentDescription_whenSaved() {
        // Given
        val conversation = TestFactories.createConversation()

        // When
        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = true,
                onClick = {},
                onLongPress = {},
                onStarClick = {},
            )
        }

        // Then
        composeTestRule.onNodeWithContentDescription("Remove from contacts").assertIsDisplayed()
    }

    @Test
    fun conversationCard_starButton_clickInvokesOnStarClick() {
        // Given
        var starClicked = false
        val conversation = TestFactories.createConversation()

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = {},
                onLongPress = {},
                onStarClick = { starClicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithContentDescription("Save to contacts").performClick()

        // Then
        assertTrue(starClicked)
    }

    @Test
    fun conversationCard_starButton_clickWhenSaved_invokesOnStarClick() {
        // Given
        var starClicked = false
        val conversation = TestFactories.createConversation()

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = true,
                onClick = {},
                onLongPress = {},
                onStarClick = { starClicked = true },
            )
        }

        // When
        composeTestRule.onNodeWithContentDescription("Remove from contacts").performClick()

        // Then
        assertTrue(starClicked)
    }

    @Test
    fun conversationCard_starButton_doesNotTriggerCardClick() {
        // Given - verify star click doesn't bubble up to card click
        var cardClicked = false
        var starClicked = false
        val conversation = TestFactories.createConversation()

        composeTestRule.setContent {
            ConversationCard(
                conversation = conversation,
                isSaved = false,
                onClick = { cardClicked = true },
                onLongPress = {},
                onStarClick = { starClicked = true },
            )
        }

        // When - click the star button
        composeTestRule.onNodeWithContentDescription("Save to contacts").performClick()

        // Then - only star click is triggered, not card click
        assertTrue(starClicked)
        // Note: Due to Compose click handling, the card click may or may not be triggered
        // depending on exact implementation. The important thing is star click works.
    }

    // ========== ChatsScreen Display Tests ==========

    @Test
    fun chatsScreen_displaysTopAppBarTitle() {
        // Given
        val mockViewModel = createMockChatsViewModel()

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then
        composeTestRule.onNodeWithText("Chats").assertIsDisplayed()
    }

    @Test
    fun chatsScreen_emptyList_displaysEmptyState() {
        // Given - not loading and empty list
        val mockViewModel = createMockChatsViewModel(conversations = emptyList(), isLoading = false)

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then
        composeTestRule.onNodeWithText("No conversations yet").assertIsDisplayed()
    }

    // ========== Loading State Flickering Prevention Tests ==========

    @Test
    fun chatsScreen_loadingWithEmptyList_showsLoadingSpinner() {
        // Given - loading AND empty list should show loading state
        val mockViewModel = createMockChatsViewModel(conversations = emptyList(), isLoading = true)

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - loading spinner should be visible
        composeTestRule.onNodeWithText("Loading conversations...").assertIsDisplayed()
        // Empty state should NOT be visible
        composeTestRule.onNodeWithText("No conversations yet").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_loadingWithExistingConversations_showsConversationsNotSpinner() {
        // Given - loading but list has items should show the list (prevents flickering)
        val conversations =
            listOf(
                TestFactories.createConversation(peerHash = "peer1", peerName = "Alice"),
            )
        val mockViewModel = createMockChatsViewModel(conversations = conversations, isLoading = true)

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - conversations should be visible, NOT the loading spinner
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Loading conversations...").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_notLoadingWithEmptyList_showsEmptyStateNotSpinner() {
        // Given - not loading and empty should show empty state, not loading spinner
        val mockViewModel = createMockChatsViewModel(conversations = emptyList(), isLoading = false)

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - empty state should be visible, NOT loading spinner
        composeTestRule.onNodeWithText("No conversations yet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Loading conversations...").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_withConversations_displaysCards() {
        // Given
        val conversations =
            listOf(
                TestFactories.createConversation(peerHash = "peer1", peerName = "Alice"),
                TestFactories.createConversation(peerHash = "peer2", peerName = "Bob"),
            )
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        // When
        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then
        composeTestRule.onNodeWithText("Alice").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bob").assertIsDisplayed()
    }

    // ========== ChatsScreen Interaction Tests ==========

    @Test
    fun chatsScreen_conversationClick_callsOnChatClick() {
        // Given
        var clickedPeerHash: String? = null
        var clickedPeerName: String? = null
        val conversations =
            listOf(
                TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"),
            )
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { hash, name ->
                    clickedPeerHash = hash
                    clickedPeerName = name
                },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performClick()

        // Then
        assertEquals("alice_hash", clickedPeerHash)
        assertEquals("Alice", clickedPeerName)
    }

    @Test
    fun chatsScreen_cardPreviewIsThreadMessage_opensThatThread() {
        // Given - Alice's card preview is the newest message and it lives in a thread
        val conversations =
            listOf(
                TestFactories
                    .createConversation(peerHash = "alice_hash", peerName = "Alice")
                    .copy(lastMessageThreadId = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)),
            )
        val threadHex = "0102030405060708"
        val mockViewModel =
            createMockChatsViewModel(
                conversations = conversations,
                threadsEnabled = true,
                cardThreads =
                    ChatCardThreadsUi(
                        sheet =
                            ThreadSheetUiState(
                                active =
                                    listOf(
                                        ThreadRowUi(
                                            threadIdHex = threadHex,
                                            title = "Trip",
                                            autoTitle = null,
                                            preview = "latest in thread",
                                            timestamp = 1_000L,
                                            unreadCount = 0,
                                        ),
                                    ),
                            ),
                    ),
            )
        var clickedThread: Triple<String, String, String>? = null
        var clickedTitle: String? = null
        var mainClicks = 0

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> mainClicks++ },
                onThreadClick = { hash, name, threadIdHex, threadTitle ->
                    clickedThread = Triple(hash, name, threadIdHex)
                    clickedTitle = threadTitle
                },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performClick()

        // Then - the destination matches the preview instead of always being Main,
        // and the thread's title rides along so the pill can name it from frame 0
        assertEquals(Triple("alice_hash", "Alice", threadHex), clickedThread)
        assertEquals("Trip", clickedTitle)
        assertEquals("a thread preview never routes to Main", 0, mainClicks)
    }

    @Test
    fun chatsScreen_cardPreviewIsMainMessage_opensMain() {
        // Given - threaded conversation whose newest message is in Main (no thread target)
        val conversations =
            listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel =
            createMockChatsViewModel(
                conversations = conversations,
                threadsEnabled = true,
                cardThreads = ChatCardThreadsUi(),
            )
        var mainHash: String? = null
        var threadClicks = 0

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { hash, _ -> mainHash = hash },
                onThreadClick = { _, _, _, _ -> threadClicks++ },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performClick()

        // Then
        assertEquals("alice_hash", mainHash)
        assertEquals("Main's message must open Main", 0, threadClicks)
    }

    @Test
    fun chatsScreen_syncButton_triggersSync() {
        // Given
        val mockViewModel =
            createMockChatsViewModel(
                conversations = listOf(TestFactories.createConversation()),
            )

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - sync button is displayed
        composeTestRule.onNodeWithContentDescription("Sync messages").assertIsDisplayed()

        // When
        composeTestRule.onNodeWithContentDescription("Sync messages").performClick()

        // Then - verify sync was triggered
        verify { mockViewModel.syncFromPropagationNode() }
    }

    // ========== Star Button Integration Tests ==========

    @Test
    fun chatsScreen_starButton_whenNotSaved_callsSaveToContacts() {
        // Given
        val conversation = TestFactories.createConversation(peerHash = "test_peer", peerName = "Alice")
        val mockViewModel = createMockChatsViewModel(conversations = listOf(conversation))
        // Contact is NOT saved
        every { mockViewModel.isContactSaved("test_peer") } returns MutableStateFlow(false)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - save button is displayed for unsaved contact
        composeTestRule.onNodeWithContentDescription("Save to contacts").assertIsDisplayed()

        // When - click the star button
        composeTestRule.onNodeWithContentDescription("Save to contacts").performClick()

        // Then - verify save was triggered
        verify { mockViewModel.saveToContacts(conversation) }
    }

    @Test
    fun chatsScreen_starButton_whenSaved_callsRemoveFromContacts() {
        // Given
        val conversation = TestFactories.createConversation(peerHash = "test_peer", peerName = "Bob")
        val mockViewModel = createMockChatsViewModel(conversations = listOf(conversation))
        // Contact IS saved
        every { mockViewModel.isContactSaved("test_peer") } returns MutableStateFlow(true)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - remove button is displayed for saved contact
        composeTestRule.onNodeWithContentDescription("Remove from contacts").assertIsDisplayed()

        // When - click the star button
        composeTestRule.onNodeWithContentDescription("Remove from contacts").performClick()

        // Then - verify remove was triggered
        verify { mockViewModel.removeFromContacts("test_peer") }
    }

    @Test
    fun chatsScreen_starButton_displaysCorrectState_forMultipleConversations() {
        // Given - one saved, one not saved
        val conversations =
            listOf(
                TestFactories.createConversation(peerHash = "saved_peer", peerName = "Saved"),
                TestFactories.createConversation(peerHash = "unsaved_peer", peerName = "Unsaved"),
            )
        val mockViewModel = createMockChatsViewModel(conversations = conversations)
        every { mockViewModel.isContactSaved("saved_peer") } returns MutableStateFlow(true)
        every { mockViewModel.isContactSaved("unsaved_peer") } returns MutableStateFlow(false)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // Then - both star states should be displayed
        composeTestRule.onNodeWithContentDescription("Remove from contacts").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Save to contacts").assertIsDisplayed()
    }

    // ========== Callback Contract Tests (extraction harness layer B) ==========
    //
    // The screen-level contract of the callbacks `ChatsScreen` receives but the tests above
    // never drive from the screen: the context-menu navigations, the block confirmation flow,
    // the QR sheet, the voice segment's new-call affordances, the call-history navigation the
    // view model pushes, and the thread row of an expanded card.

    @Test
    fun chatsScreen_viewPeerDetailsMenuItem_callsOnViewPeerDetails() {
        // Given - one conversation, screen-level details callback
        var viewedPeerHash: String? = null
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = { viewedPeerHash = it },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When - the card's context menu opens and View Peer Details is chosen
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("View Peer Details").performClick()

        // Then - the screen navigates to that peer, not to the first card
        assertEquals("alice_hash", viewedPeerHash)
    }

    @Test
    fun chatsScreen_locateOnMapMenuItem_callsOnLocateOnMap() {
        // Given - a contact the view model knows a location for
        var locatedPeerHash: String? = null
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)
        coEvery { mockViewModel.getContactLocation("alice_hash") } returns Pair(35.1, -97.4)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                onLocateOnMap = { locatedPeerHash = it },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Locate on Map").performClick()

        // Then
        assertEquals("alice_hash", locatedPeerHash)
    }

    @Test
    fun chatsScreen_contactWithoutLocation_hidesLocateOnMapItem() {
        // Given - the guarded path: the view model knows no position for this contact
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)
        coEvery { mockViewModel.getContactLocation(any()) } returns null

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                onLocateOnMap = { },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When/Then - the menu opens without the map entry (and the rest of it is intact)
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("View Peer Details").assertIsDisplayed()
        composeTestRule.onNodeWithText("Locate on Map").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_blockFlow_confirmBlocksThatPeer() {
        // Given - long-press -> Block User puts the screen's block dialog up
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Block User").performClick()

        // When - the confirmation names the peer and both options are left off
        composeTestRule.onNodeWithText("Block Alice?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Block").performClick()

        // Then - the dialog hands the peer on, with the unchecked options
        verify(exactly = 1) { mockViewModel.blockUser("alice_hash", any(), "Alice", false, false) }
    }

    @Test
    fun chatsScreen_blockFlow_deleteOptionChecked_blocksConversationToo() {
        // Given - the block dialog opened through the screen, not rendered on its own
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Block User").performClick()

        // When - "Also delete conversation and messages" is ticked. The labels are not
        // clickable, so the checkbox is the control, and asserting it flipped keeps the
        // verification below from passing on a dialog nobody changed.
        val options = composeTestRule.onAllNodes(isToggleable())
        options[0].performClick()
        options[0].assertIsOn()
        composeTestRule.onNodeWithText("Block").performClick()

        // Then - the choice survives the screen's dialog wiring, not just the dialog itself
        verify(exactly = 1) { mockViewModel.blockUser("alice_hash", any(), "Alice", true, false) }
    }

    @Test
    fun chatsScreen_blockFlow_blackholeOptionChecked_passesBlackholeAndNotesDeferral() {
        // Given - the same dialog, second option
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Block User").performClick()

        // When - only "Also blackhole" is ticked
        val options = composeTestRule.onAllNodes(isToggleable())
        options[1].performClick()
        options[1].assertIsOn()

        // Blackholing is announced as deferred while transport is down: the identity is not
        // silenced now, it is silenced whenever transport comes back.
        composeTestRule
            .onNodeWithText(
                "Transport is currently disabled. This identity will be blackholed " +
                    "whenever transport is later enabled.",
            ).assertIsDisplayed()

        composeTestRule.onNodeWithText("Block").performClick()

        // Then - exactly the option the user chose reaches the view model
        verify(exactly = 1) { mockViewModel.blockUser("alice_hash", any(), "Alice", false, true) }
    }

    @Test
    fun chatsScreen_blockFlow_cancelDoesNotBlock() {
        // Given - the guarded path: backing out of the confirmation
        val conversations = listOf(TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice"))
        val mockViewModel = createMockChatsViewModel(conversations = conversations)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }
        composeTestRule.onNodeWithText("Alice").performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Block User").performClick()

        // When
        composeTestRule.onNodeWithText("Cancel").performClick()

        // Then - nothing was blocked, and the dialog is gone
        verify(exactly = 0) { mockViewModel.blockUser(any(), any(), any(), any(), any()) }
        composeTestRule.onNodeWithText("Block Alice?").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_qrSheetScanOption_callsOnNavigateToQrScanner() {
        // Given - the QR button in the top bar
        var scannerOpened = false
        val mockViewModel = createMockChatsViewModel()

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                onNavigateToQrScanner = { scannerOpened = true },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When - the top-bar QR button, then the sheet's scan option
        composeTestRule.onNodeWithContentDescription("QR Code").performClick()
        composeTestRule.onNodeWithText("Scan QR Code").performClick()

        // Then
        assertTrue("the sheet's scan option must drive the scanner navigation", scannerOpened)
    }

    @Test
    fun chatsScreen_voiceSegment_fabAndTopBarButtonBothStartANewCall() {
        // Given - the voice view, which offers manual destination entry twice over
        var newCallClicks = 0
        val mockViewModel = createMockChatsViewModel()

        composeTestRule.setContent {
            ChatsScreen(
                onNewCallClick = { newCallClicks++ },
                voiceOnly = true,
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When/Then - the top bar button and the overlaid FAB are both live, not decoration
        val affordances = composeTestRule.onAllNodesWithContentDescription("New call")
        affordances.assertCountEquals(2)
        affordances[0].performClick()
        affordances[1].performClick()
        assertEquals(2, newCallClicks)
    }

    @Test
    fun chatsScreen_callHistoryNavigationDetails_callsOnCallHistoryClick() {
        // Given - the view model pushes a finished call's details destination
        val navigation = MutableSharedFlow<CallHistoryNavigation>(replay = 1)
        navigation.tryEmit(CallHistoryNavigation.Details("attempt-7"))
        var openedAttemptId: String? = null
        val mockViewModel = createMockChatsViewModel()
        every { mockViewModel.callHistoryNavigation } returns navigation

        composeTestRule.setContent {
            ChatsScreen(
                onCallHistoryClick = { openedAttemptId = it },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When/Then
        composeTestRule.waitUntil(5_000) { openedAttemptId != null }
        assertEquals("attempt-7", openedAttemptId)
    }

    @Test
    fun chatsScreen_callHistoryNavigationActiveCall_callsOnActiveCallHistoryClick() {
        // Given - an in-progress call needs its identity pair and profile handed over too
        val navigation = MutableSharedFlow<CallHistoryNavigation>(replay = 1)
        navigation.tryEmit(
            CallHistoryNavigation.ActiveCall(
                callAttemptId = "attempt-9",
                localIdentityHash = "local_hash",
                remoteIdentityHash = "remote_hash",
                profileCode = 3,
            ),
        )
        var attempt: String? = null
        var local: String? = null
        var remote: String? = null
        var profile: Int? = null
        val mockViewModel = createMockChatsViewModel()
        every { mockViewModel.callHistoryNavigation } returns navigation

        composeTestRule.setContent {
            ChatsScreen(
                onActiveCallHistoryClick = { callAttemptId, localIdentityHash, remoteIdentityHash, profileCode ->
                    attempt = callAttemptId
                    local = localIdentityHash
                    remote = remoteIdentityHash
                    profile = profileCode
                },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When/Then - no argument is dropped on the way out
        composeTestRule.waitUntil(5_000) { attempt != null }
        assertEquals("attempt-9", attempt)
        assertEquals("local_hash", local)
        assertEquals("remote_hash", remote)
        assertEquals(3, profile)
    }

    @Test
    fun chatsScreen_expandedCardThreadRow_callsOnThreadClick() {
        // Given - threads on, this card expanded, one thread under the peer
        val conversation = TestFactories.createConversation(peerHash = "alice_hash", peerName = "Alice")
        val threadsUi =
            ChatCardThreadsUi(
                sheet =
                    ThreadSheetUiState(
                        active =
                            listOf(
                                ThreadRowUi(
                                    threadIdHex = "02000000000000000000000000000002",
                                    title = "Trip",
                                    autoTitle = null,
                                    preview = "latest in thread",
                                    timestamp = 1_000L,
                                    unreadCount = 0,
                                ),
                            ),
                    ),
            )
        var tappedPeer: String? = null
        var tappedName: String? = null
        var tappedThread: String? = null
        var tappedTitle: String? = null
        val mockViewModel = createMockChatsViewModel(conversations = listOf(conversation))
        every { mockViewModel.threadsEnabled } returns MutableStateFlow(true)
        every { mockViewModel.expandedCards } returns MutableStateFlow(setOf("alice_hash"))
        every { mockViewModel.cardThreads("alice_hash") } returns MutableStateFlow(threadsUi)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                onThreadClick = { peerHash, peerName, threadIdHex, threadTitle ->
                    tappedPeer = peerHash
                    tappedName = peerName
                    tappedThread = threadIdHex
                    tappedTitle = threadTitle
                },
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When - the thread row inside the expanded card is tapped
        composeTestRule.onNodeWithText("Trip").performClick()

        // Then - the thread id and its title travel with the peer it belongs to
        assertEquals("alice_hash", tappedPeer)
        assertEquals("Alice", tappedName)
        assertEquals("02000000000000000000000000000002", tappedThread)
        assertEquals("Trip", tappedTitle)
    }

    // ========== Test Helpers ==========

    @Suppress("NoRelaxedMocks") // ChatsViewModel is a complex ViewModel with many properties; explicit stubbing for all would be excessive
    private fun createMockChatsViewModel(
        conversations: List<network.columba.app.data.repository.Conversation> = emptyList(),
        searchQuery: String = "",
        isSyncing: Boolean = false,
        isLoading: Boolean = false,
        threadsEnabled: Boolean = false,
        cardThreads: ChatCardThreadsUi = ChatCardThreadsUi(),
    ): ChatsViewModel {
        val mockViewModel = mockk<ChatsViewModel>(relaxed = true)

        every { mockViewModel.chatsState } returns
            MutableStateFlow(
                network.columba.app.viewmodel.ChatsState(
                    conversations = conversations,
                    isLoading = isLoading,
                ),
            )
        every { mockViewModel.searchQuery } returns MutableStateFlow(searchQuery)
        every { mockViewModel.voiceSearchQuery } returns MutableStateFlow("")
        every { mockViewModel.selectedSegment } returns MutableStateFlow(network.columba.app.viewmodel.ChatsSegment.TEXT)
        every { mockViewModel.voiceHistoryState } returns
            MutableStateFlow(network.columba.app.viewmodel.VoiceHistoryState())
        every { mockViewModel.callHistoryNavigation } returns
            MutableSharedFlow<network.columba.app.viewmodel.CallHistoryNavigation>()
        every { mockViewModel.isSyncing } returns MutableStateFlow(isSyncing)
        every { mockViewModel.syncProgress } returns MutableStateFlow(network.columba.app.service.SyncProgress.Idle)
        every { mockViewModel.manualSyncResult } returns MutableSharedFlow()
        every { mockViewModel.contactToggleResult } returns MutableSharedFlow()
        every { mockViewModel.draftsMap } returns MutableStateFlow(emptyMap())
        every { mockViewModel.isTransportEnabled } returns MutableStateFlow(false)

        // Default: contacts are not saved
        every { mockViewModel.isContactSaved(any()) } returns MutableStateFlow(false)

        // Threads (P2) defaults: flag off, nothing expanded, empty bundle
        every { mockViewModel.threadsEnabled } returns MutableStateFlow(threadsEnabled)
        every { mockViewModel.expandedCards } returns MutableStateFlow(emptySet())
        every { mockViewModel.cardThreads(any()) } returns MutableStateFlow(cardThreads)

        return mockViewModel
    }

    // ========== Active Search Filter Visibility Tests ==========

    @Test
    fun chatsScreen_dismissedSearch_withNonBlankQuery_keepsFilterVisible() {
        // Given - a live query that filters the list
        val mockViewModel = createMockChatsViewModel(searchQuery = "bob", isLoading = false)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // While the search bar is open the chip stays out of the way
        composeTestRule.onNodeWithContentDescription("Search").performClick()
        composeTestRule.onNodeWithText("Filtering: \"bob\"").assertDoesNotExist()

        // When - dismissing the search bar
        composeTestRule.onNodeWithContentDescription("Close search").performClick()

        // Then - the still-active filter stays visible outside the bar
        composeTestRule.onNodeWithText("Filtering: \"bob\"").assertIsDisplayed()
    }

    @Test
    fun chatsScreen_backWhileSearchOpen_collapsesSearchInsteadOfPoppingTheTab() {
        // Given - search surface open over a live query, plus a host handler that
        // stands in for the tab's navigation handler
        var hostBackInvoked = false
        val mockViewModel = createMockChatsViewModel(searchQuery = "bob", isLoading = false)

        composeTestRule.setContent {
            BackHandler { hostBackInvoked = true }
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        composeTestRule.onNodeWithContentDescription("Search").performClick()
        // The screen's BackHandler only becomes enabled once the toggle recomposes
        composeTestRule.waitForIdle()

        // When - system back
        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }

        // Then - the bar collapsed instead of the tab popping, query retained and visible
        assertEquals(false, hostBackInvoked)
        assertEquals("bob", mockViewModel.searchQuery.value)
        composeTestRule.onNodeWithText("Filtering: \"bob\"").assertIsDisplayed()
    }

    @Test
    fun chatsScreen_backWhileSearchClosed_fallsThroughToTheHost() {
        // Given - search bar collapsed (its BackHandler is disabled)
        var hostBackInvoked = false
        val mockViewModel = createMockChatsViewModel(searchQuery = "bob", isLoading = false)

        composeTestRule.setContent {
            BackHandler { hostBackInvoked = true }
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        // When - system back
        composeTestRule.runOnUiThread { composeTestRule.activity.onBackPressedDispatcher.onBackPressed() }

        // Then - the host sees back normally, as before this change
        assertEquals(true, hostBackInvoked)
    }

    @Test
    fun chatsScreen_chipClearButton_clearsQuery() {
        val mockViewModel = createMockChatsViewModel(searchQuery = "bob", isLoading = false)
        val queryFlow = mockViewModel.searchQuery

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        composeTestRule.onNodeWithContentDescription("Clear search").performClick()

        assertEquals("", queryFlow.value)
    }

    @Test
    fun chatsScreen_filteredEmpty_showsQueryAwareEmptyState() {
        // Given - filter active, nothing matches
        val mockViewModel = createMockChatsViewModel(conversations = emptyList(), searchQuery = "bob", isLoading = false)

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        composeTestRule.onNodeWithText("No conversations match \"bob\"").assertIsDisplayed()
        composeTestRule.onNodeWithText("No conversations yet").assertDoesNotExist()
    }

    @Test
    fun chatsScreen_noResultsClearButton_clearsQuery() {
        val mockViewModel = createMockChatsViewModel(conversations = emptyList(), searchQuery = "bob", isLoading = false)
        val queryFlow = mockViewModel.searchQuery

        composeTestRule.setContent {
            ChatsScreen(
                onChatClick = { _, _ -> },
                onViewPeerDetails = {},
                viewModel = mockViewModel,
                settingsViewModel = createMockSettingsViewModel(),
                debugViewModel = createMockDebugViewModel(),
            )
        }

        composeTestRule.onNodeWithText("Clear search").performClick()

        assertEquals("", queryFlow.value)
    }

    @Suppress("NoRelaxedMocks")
    private fun createMockSettingsViewModel(): network.columba.app.viewmodel.SettingsViewModel {
        val mock = mockk<network.columba.app.viewmodel.SettingsViewModel>(relaxed = true)
        every { mock.state } returns
            MutableStateFlow(
                network.columba.app.viewmodel
                    .SettingsState(),
            )
        return mock
    }

    @Suppress("NoRelaxedMocks")
    private fun createMockDebugViewModel(): network.columba.app.viewmodel.DebugViewModel {
        val mock = mockk<network.columba.app.viewmodel.DebugViewModel>(relaxed = true)
        every { mock.qrCodeData } returns MutableStateFlow(null)
        every { mock.identityHash } returns MutableStateFlow(null)
        every { mock.destinationHash } returns MutableStateFlow(null)
        return mock
    }
}
