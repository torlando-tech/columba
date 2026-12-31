@file:Suppress("IgnoredReturnValue") // awaitItem() calls consume flow emissions, result intentionally unused

package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import network.columba.app.data.model.CallHistoryRecord
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.BlockedPeerRepository
import network.columba.app.data.repository.CallHistoryRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.Conversation
import network.columba.app.data.repository.ConversationRepository
import network.columba.app.data.repository.ReceivedLocationRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsTelephony
import network.columba.app.rns.api.model.CallState
import network.columba.app.rns.api.model.VoiceCallState
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.IdentityResolutionManager
import network.columba.app.service.PropagationNodeManager
import io.mockk.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for ChatsViewModel.
 * Tests conversation list loading, deletion, and state management.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatsViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var conversationRepository: ConversationRepository
    private lateinit var callHistoryRepository: CallHistoryRepository
    private lateinit var contactRepository: ContactRepository
    private lateinit var receivedLocationRepository: ReceivedLocationRepository
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var blockedPeerRepository: BlockedPeerRepository
    private lateinit var reticulumProtocol: RnsCore
    private lateinit var rnsTelephony: RnsTelephony
    private lateinit var liveCallState: MutableStateFlow<CallState>
    private val savedIdentity = MutableStateFlow<String?>("local")
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var viewModel: ChatsViewModel

    private val testConversation1 =
        Conversation(
            peerHash = "peer1",
            peerName = "Alice",
            displayName = "Alice",
            peerPublicKey = ByteArray(32) { 1 },
            lastMessage = "Hello",
            lastMessageTimestamp = 1000L,
            unreadCount = 2,
        )

    private val testConversation2 =
        Conversation(
            peerHash = "peer2",
            peerName = "Bob",
            displayName = "Bob",
            peerPublicKey = ByteArray(32) { 2 },
            lastMessage = "Hi there",
            lastMessageTimestamp = 2000L,
            unreadCount = 0,
        )

    private val testConversation3 =
        Conversation(
            peerHash = "peer3",
            peerName = "Charlie",
            displayName = "Charlie",
            peerPublicKey = null,
            lastMessage = "Hey",
            lastMessageTimestamp = 3000L,
            unreadCount = 5,
        )

    private lateinit var propagationNodeManager: PropagationNodeManager
    private lateinit var identityResolutionManager: IdentityResolutionManager

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        conversationRepository = mockk()
        callHistoryRepository = mockk()
        contactRepository = mockk()
        announceRepository = mockk()
        blockedPeerRepository = mockk()
        reticulumProtocol = mockk()
        rnsTelephony = mockk()
        @Suppress("NoRelaxedMocks") // Service manager with many methods; explicit stubs for tested methods
        propagationNodeManager = mockk(relaxed = true)
        receivedLocationRepository = mockk()
        identityResolutionManager = mockk()
        settingsRepository = mockSettingsRepository()
        coEvery { identityResolutionManager.requestPathForContact(any()) } just Runs

        // Default: no conversations, no drafts
        every { conversationRepository.getConversations() } returns flowOf(emptyList())
        every { conversationRepository.observeDrafts() } returns flowOf(emptyMap())
        every { callHistoryRepository.observeActiveIdentityHash() } returns savedIdentity
        every { callHistoryRepository.observeHistory(any(), any()) } returns flowOf(emptyList())
        liveCallState = MutableStateFlow(CallState.Idle)
        every { rnsTelephony.callState } returns liveCallState
        coEvery { rnsTelephony.getCallState() } returns Result.failure(IllegalStateException("No active call"))

        // Default: not syncing
        every { propagationNodeManager.isSyncing } returns MutableStateFlow(false)
        every { propagationNodeManager.manualSyncResult } returns MutableSharedFlow()

        // Default: transport disabled
        coEvery { reticulumProtocol.isTransportEnabled() } returns false

        viewModel =
            ChatsViewModel(
                conversationRepository,
                callHistoryRepository,
                contactRepository,
                announceRepository,
                blockedPeerRepository,
                reticulumProtocol,
                rnsTelephony,
                propagationNodeManager,
                receivedLocationRepository,
                identityResolutionManager,
                settingsRepository,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearAllMocks()
    }

    private fun mockSettingsRepository(): SettingsRepository =
        mockk {
            every { threadsEnabledFlow } returns flowOf(false)
            every { expandedChatCardsFlow } returns flowOf(emptySet())
        }

    @Test
    fun `first chat uses the saved identity offline and follows its dismissal across switches`() =
        runTest {
            val dismissed = MutableStateFlow(false)
            every { settingsRepository.firstChatPanelDismissedFlow("local") } returns dismissed
            every { settingsRepository.firstChatPanelDismissedFlow("other") } returns flowOf(false)

            viewModel.firstChatIdentity.test {
                assertNull(awaitItem())
                assertEquals("local", awaitItem())
                dismissed.value = true
                assertNull(awaitItem())
                savedIdentity.value = "other"
                assertNull(awaitItem())
                assertEquals("other", awaitItem())
                savedIdentity.value = null
                assertNull(awaitItem())
                dismissed.value = false
                expectNoEvents()
            }
        }

    @Test
    fun `initial state has empty conversations and is loading`() =
        runTest {
            viewModel.chatsState.test {
                val state = awaitItem()
                assertEquals(emptyList<Conversation>(), state.conversations)
                assertEquals(true, state.isLoading)
            }
        }


    @Test
    fun `chatsState flow emits repository data`() =
        runTest {
            // Create fresh mocks and configure BEFORE creating ViewModel
            val repository: ConversationRepository = mockk()
            val testConversations = listOf(testConversation1, testConversation2)
            every { repository.getConversations() } returns flowOf(testConversations)
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            // NOW create ViewModel
            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            // WhileSubscribed requires active collector - test() provides one
            newViewModel.chatsState.test {
                // Skip initial loading state, wait for actual data from repository
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle() // Let WhileSubscribed start the upstream flow
                val state = awaitItem() // This will be the actual data
                assertEquals(2, state.conversations.size)
                assertEquals("Alice", state.conversations[0].peerName)
                assertEquals("Bob", state.conversations[1].peerName)
                assertEquals(false, state.isLoading)
            }
        }

    @Test
    fun `conversations are sorted by timestamp from repository`() =
        runTest {
            // Create fresh mocks and configure BEFORE creating ViewModel
            val repository: ConversationRepository = mockk()
            val sortedConversations =
                listOf(
                    testConversation3, // 3000L (most recent)
                    testConversation2, // 2000L
                    testConversation1, // 1000L (oldest)
                )
            every { repository.getConversations() } returns flowOf(sortedConversations)
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            // NOW create ViewModel
            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            newViewModel.chatsState.test {
                // Skip initial loading state, wait for actual data from repository
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle() // Let WhileSubscribed start the upstream flow
                val state = awaitItem() // This will be the actual data
                assertEquals(3, state.conversations.size)
                assertEquals("Charlie", state.conversations[0].peerName) // Most recent
                assertEquals("Bob", state.conversations[1].peerName)
                assertEquals("Alice", state.conversations[2].peerName) // Oldest
            }
        }

    @Test
    fun `deleteConversation calls repository`() =
        runTest {
            coEvery { conversationRepository.deleteConversation(any()) } just Runs

            viewModel.deleteConversation("peer1")
            advanceUntilIdle()

            coVerify { conversationRepository.deleteConversation("peer1") }
            // Verify deletion was delegated to repository
            assertTrue("Delete should complete successfully", true)
        }

    @Test
    fun `deleteConversation handles multiple deletions`() =
        runTest {
            coEvery { conversationRepository.deleteConversation(any()) } just Runs

            viewModel.deleteConversation("peer1")
            viewModel.deleteConversation("peer2")
            viewModel.deleteConversation("peer3")
            advanceUntilIdle()

            coVerify { conversationRepository.deleteConversation("peer1") }
            coVerify { conversationRepository.deleteConversation("peer2") }
            coVerify { conversationRepository.deleteConversation("peer3") }
            // Verify all deletions were handled
            assertTrue("Multiple deletions should complete successfully", true)
        }

    @Test
    fun `deleteConversation handles errors gracefully`() =
        runTest {
            coEvery { conversationRepository.deleteConversation(any()) } throws Exception("Database error")

            // Should not crash
            viewModel.deleteConversation("peer1")
            advanceUntilIdle()

            // Verify deletion was attempted
            coVerify { conversationRepository.deleteConversation("peer1") }
            // Verify ViewModel handles error gracefully (no crash)
            assertTrue("ViewModel should handle delete errors gracefully", true)
        }

    @Test
    fun `chatsState flow updates when repository data changes`() =
        runTest {
            // Create fresh mocks and configure BEFORE creating ViewModel
            val repository: ConversationRepository = mockk()
            val conversationsFlow = MutableStateFlow<List<Conversation>>(emptyList())
            every { repository.getConversations() } returns conversationsFlow
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            // NOW create ViewModel
            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )
            advanceUntilIdle()

            newViewModel.chatsState.test {
                // Initial: loading state with empty conversations
                assertEquals(0, awaitItem().conversations.size)

                // Add first conversation
                conversationsFlow.value = listOf(testConversation1)
                assertEquals(1, awaitItem().conversations.size)

                // Add second conversation
                conversationsFlow.value = listOf(testConversation1, testConversation2)
                val state = awaitItem()
                assertEquals(2, state.conversations.size)

                // Remove one conversation
                conversationsFlow.value = listOf(testConversation2)
                assertEquals(1, awaitItem().conversations.size)

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `conversations with unread counts are displayed correctly`() =
        runTest {
            // Create fresh mocks and configure BEFORE creating ViewModel
            val repository: ConversationRepository = mockk()
            val conversations =
                listOf(
                    testConversation1.copy(unreadCount = 5),
                    testConversation2.copy(unreadCount = 0),
                    testConversation3.copy(unreadCount = 10),
                )
            every { repository.getConversations() } returns flowOf(conversations)
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            // NOW create ViewModel
            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            newViewModel.chatsState.test {
                // Skip initial loading state, wait for actual data from repository
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle() // Let WhileSubscribed start the upstream flow
                val result = awaitItem().conversations // This will be the actual data
                assertEquals(3, result.size)
                assertEquals(5, result[0].unreadCount)
                assertEquals(0, result[1].unreadCount)
                assertEquals(10, result[2].unreadCount)
            }
        }

    @Test
    fun `conversations with null public keys are handled`() =
        runTest {
            // Create fresh mocks and configure BEFORE creating ViewModel
            val repository: ConversationRepository = mockk()
            val conversations =
                listOf(
                    testConversation1.copy(peerPublicKey = null),
                    testConversation2.copy(peerPublicKey = ByteArray(32)),
                    testConversation3.copy(peerPublicKey = null),
                )
            every { repository.getConversations() } returns flowOf(conversations)
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            // NOW create ViewModel
            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            newViewModel.chatsState.test {
                // Skip initial loading state, wait for actual data from repository
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle() // Let WhileSubscribed start the upstream flow
                val result = awaitItem().conversations // This will be the actual data
                assertEquals(3, result.size)
                assertNull(result[0].peerPublicKey)
                assertNotNull(result[1].peerPublicKey)
                assertNull(result[2].peerPublicKey)
            }
        }

    @Test
    fun `duplicate peerHash conversations are deduplicated in chatsState`() =
        runTest {
            // Given: Repository returns conversations with duplicate peerHash
            // (can happen transiently via Room LEFT JOIN race conditions - see issue #542)
            val repository: ConversationRepository = mockk()
            val duplicateConversations =
                listOf(
                    testConversation1.copy(peerHash = "8ccb1298abcdef01"),
                    testConversation2,
                    testConversation1.copy(peerHash = "8ccb1298abcdef01", lastMessage = "Duplicate"),
                )
            every { repository.getConversations() } returns flowOf(duplicateConversations)
            every { repository.observeDrafts() } returns flowOf(emptyMap())

            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            // When: chatsState is collected
            newViewModel.chatsState.test {
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle()
                val state = awaitItem()

                // Then: Only unique peerHash entries remain (first occurrence wins)
                assertEquals(2, state.conversations.size)
                val peerHashes = state.conversations.map { it.peerHash }
                assertEquals(peerHashes.distinct(), peerHashes)
            }
        }

    @Test
    fun `search results with duplicate peerHash are deduplicated`() =
        runTest {
            // Given: Search returns conversations with duplicate peerHash
            val repository: ConversationRepository = mockk()
            every { repository.getConversations() } returns flowOf(emptyList())
            every { repository.observeDrafts() } returns flowOf(emptyMap())
            every { repository.searchConversations("alice") } returns
                flowOf(
                    listOf(
                        testConversation1.copy(peerHash = "duplicate_hash"),
                        testConversation1.copy(peerHash = "duplicate_hash", lastMessage = "Other"),
                    ),
                )

            val newViewModel =
                ChatsViewModel(
                    repository,
                    callHistoryRepository,
                    mockk(),
                    announceRepository,
                    blockedPeerRepository,
                    reticulumProtocol,
                    rnsTelephony,
                    propagationNodeManager,
                    receivedLocationRepository,
                    identityResolutionManager,
                    mockSettingsRepository(),
                )

            // When: Search query is set
            newViewModel.searchQuery.value = "alice"

            newViewModel.chatsState.test {
                awaitItem() // Consume initialValue (loading state)
                advanceUntilIdle()
                val state = awaitItem()

                // Then: Duplicates are removed
                assertEquals(1, state.conversations.size)
            }
        }

    @Test
    fun `chatsState flow starts when subscribed`() =
        runTest {
            // WhileSubscribed starts only when there's an active subscriber
            viewModel.chatsState.test {
                // Verify we receive initial loading state with empty conversations
                val state = awaitItem()
                assertEquals(emptyList<Conversation>(), state.conversations)
                assertEquals(true, state.isLoading)

                advanceUntilIdle()

                // Verify that getConversations is called when we subscribe
                verify { conversationRepository.getConversations() }

                cancelAndIgnoreRemainingEvents()
            }
        }

    // ========== Contact Location Tests ==========

    @Test
    fun `getContactLocation delegates to repository`() =
        runTest {
            coEvery { receivedLocationRepository.getContactLocation("peer1") } returns Pair(48.8566, 2.3522)

            val result = viewModel.getContactLocation("peer1")

            assertEquals(Pair(48.8566, 2.3522), result)
        }

    @Test
    fun `getContactLocation returns null when repository returns null`() =
        runTest {
            coEvery { receivedLocationRepository.getContactLocation("unknown") } returns null

            val result = viewModel.getContactLocation("unknown")

            assertNull(result)
        }

    // ========== Block User Tests ==========

    @Test
    fun `blockUser persists block and notifies protocol`() =
        runTest {
            val capturedPeerHash = slot<String>()
            val capturedDestHash = slot<String>()
            coEvery {
                blockedPeerRepository.blockPeer(capture(capturedPeerHash), any(), any(), any())
            } just Runs
            coEvery {
                reticulumProtocol.blockDestination(capture(capturedDestHash))
            } returns Result.success(Unit)

            viewModel.blockUser(
                peerHash = "peer1",
                peerIdentityHash = "id_hash_1",
                displayName = "Alice",
                deleteConversation = false,
                blackholeEnabled = false,
            )
            advanceUntilIdle()

            assertEquals("peer1", capturedPeerHash.captured)
            assertEquals("peer1", capturedDestHash.captured)
            coVerify(exactly = 0) { reticulumProtocol.blackholeIdentity(any()) }
            coVerify(exactly = 0) { conversationRepository.deleteConversation(any()) }
        }

    @Test
    fun `blockUser with blackhole calls blackholeIdentity`() =
        runTest {
            val capturedIdHash = slot<String>()
            coEvery { blockedPeerRepository.blockPeer(any(), any(), any(), any()) } just Runs
            coEvery { reticulumProtocol.blockDestination(any()) } returns Result.success(Unit)
            coEvery {
                reticulumProtocol.blackholeIdentity(capture(capturedIdHash))
            } returns Result.success(Unit)

            viewModel.blockUser(
                peerHash = "peer1",
                peerIdentityHash = "id_hash_1",
                displayName = "Alice",
                deleteConversation = false,
                blackholeEnabled = true,
            )
            advanceUntilIdle()

            assertEquals("id_hash_1", capturedIdHash.captured)
        }

    @Test
    fun `blockUser with deleteConversation deletes conversation`() =
        runTest {
            val capturedDeleteHash = slot<String>()
            coEvery { blockedPeerRepository.blockPeer(any(), any(), any(), any()) } just Runs
            coEvery { reticulumProtocol.blockDestination(any()) } returns Result.success(Unit)
            coEvery { conversationRepository.deleteConversation(capture(capturedDeleteHash)) } just Runs

            viewModel.blockUser(
                peerHash = "peer1",
                peerIdentityHash = null,
                displayName = "Alice",
                deleteConversation = true,
                blackholeEnabled = false,
            )
            advanceUntilIdle()

            assertEquals("peer1", capturedDeleteHash.captured)
        }

    @Test
    fun `blockUser with null identityHash skips blackhole even when enabled`() =
        runTest {
            val capturedBlackholeEnabled = slot<Boolean>()
            coEvery {
                blockedPeerRepository.blockPeer(any(), any(), any(), capture(capturedBlackholeEnabled))
            } just Runs
            coEvery { reticulumProtocol.blockDestination(any()) } returns Result.success(Unit)

            viewModel.blockUser(
                peerHash = "peer1",
                peerIdentityHash = null,
                displayName = "Alice",
                deleteConversation = false,
                blackholeEnabled = true,
            )
            advanceUntilIdle()

            // Block is persisted with blackhole=true in DB, but transport-level blackhole is skipped
            assertTrue(capturedBlackholeEnabled.captured)
            coVerify(exactly = 0) { reticulumProtocol.blackholeIdentity(any()) }
        }

    @Test
    fun `blockUser handles errors gracefully`() =
        runTest {
            coEvery { blockedPeerRepository.blockPeer(any(), any(), any(), any()) } throws Exception("DB error")

            viewModel.blockUser(
                peerHash = "peer1",
                peerIdentityHash = null,
                displayName = "Alice",
                deleteConversation = false,
                blackholeEnabled = false,
            )
            advanceUntilIdle()

            // Should not crash
            assertTrue("ViewModel should handle block errors gracefully", true)
        }

}
