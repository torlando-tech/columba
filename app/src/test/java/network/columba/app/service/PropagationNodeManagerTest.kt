package network.columba.app.service

import app.cash.turbine.test
import network.columba.app.R
import network.columba.app.data.db.entity.ContactEntity
import network.columba.app.data.db.entity.PreferredPropagationNodeEntity
import network.columba.app.data.repository.AnnounceRepository
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.PreferredPropagationNodeRepository
import network.columba.app.viewmodel.UiMessage
import network.columba.app.repository.AutomaticRelayHealth
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.NetworkRestriction
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.PropagationState
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.host.manager.CurrentTransport
import network.columba.app.service.manager.InterfaceTransportObserver
import network.columba.app.test.TestFactories
import network.columba.app.util.HexUtils.toHexString
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.msgpack.core.MessagePack
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.time.Duration.Companion.seconds

/**
 * Unit tests for PropagationNodeManager.
 *
 * Tests cover:
 * - Lifecycle (start/stop)
 * - selectBestRelay - One-shot auto-selection (via enableAutoSelect/onRelayDeleted)
 * - setManualRelay - Manual relay selection
 * - enableAutoSelect - Switch back to auto mode
 * - clearRelay - Clear selection
 * - onRelayDeleted - Handle deleted relay with auto-select choice
 * - syncWithPropagationNode - Periodic sync with auto-select retry
 * - triggerSync - Manual sync
 * - getAlternativeRelay - Failover relay selection
 * - setManualRelayByHash - Manual relay by hash entry
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PropagationNodeManagerTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScheduler get() = testDispatcher.scheduler
    private lateinit var testScope: TestScope
    // Clock the manager uses for "now" + the recheck delay. Tied to the test scheduler so a
    // single advanceTimeBy(ms) both ages out a recorded failure (now() moves) AND fires the
    // scheduled recheck delay — keeping the manager's time and the coroutine clock consistent.
    private val clock = MutableTestClock()

    private lateinit var settingsRepository: SettingsRepository
    private lateinit var contactRepository: ContactRepository
    private lateinit var announceRepository: AnnounceRepository
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsLxmf: RnsLxmf
    private lateinit var preferredRepository: PreferredPropagationNodeRepository
    private lateinit var transportObserver: InterfaceTransportObserver
    private lateinit var manager: PropagationNodeManager
    private lateinit var myRelayFlow: MutableStateFlow<ContactEntity?>
    private lateinit var autoSelectFlow: MutableStateFlow<Boolean>
    private lateinit var networkStatusFlow: MutableStateFlow<NetworkStatus>
    private lateinit var propagationStateFlow: MutableSharedFlow<PropagationState>
    private lateinit var preferredListFlow: MutableStateFlow<List<PreferredPropagationNodeEntity>>
    private lateinit var transportFlow: MutableStateFlow<CurrentTransport>

    private val testDestHash = TestFactories.TEST_DEST_HASH
    private val testDestHash2 = TestFactories.TEST_DEST_HASH_2
    private val testDestHash3 = TestFactories.TEST_DEST_HASH_3

    private fun mockPreferredRelayWrites() {
        val deleted = mutableMapOf<String, MutableSet<String>>()
        coEvery { settingsRepository.deletedPreferredRelays(any()) } answers { deleted[firstArg<String>()].orEmpty() }
        coEvery { settingsRepository.setPreferredRelayDeleted(any(), any(), any()) } answers {
            val entries = deleted.getOrPut(firstArg()) { mutableSetOf() }
            val hash = secondArg<String>()
            entries.removeAll { it.endsWith(":$hash") }
            thirdArg<Long?>()?.let { entries.add("$it:$hash") }
            Unit
        }
        coEvery { contactRepository.commitPreferredRelay("local", any(), any(), any(), any()) } answers {
            if (myRelayFlow.value?.destinationHash != secondArg<String?>()) {
                false
            } else {
                myRelayFlow.value = TestFactories.createContactEntity(destinationHash = thirdArg(), isMyRelay = true)
                true
            }
        }
    }

    private fun mockAutomaticRelayWrites() {
        mockPreferredRelayWrites()
        coEvery { contactRepository.commitAutomaticRelay("local", any(), any(), any()) } answers {
            val expected = secondArg<String?>()
            if (myRelayFlow.value?.destinationHash != expected) {
                false
            } else {
                myRelayFlow.value = TestFactories.createContactEntity(destinationHash = thirdArg(), isMyRelay = true)
                true
            }
        }

        coEvery { contactRepository.clearAutomaticRelay("local", any()) } answers {
            if (myRelayFlow.value?.destinationHash == secondArg<String>()) myRelayFlow.value = null
        }
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        testScope = TestScope(testDispatcher)
        // The clock the manager sees advances in lockstep with the test scheduler.
        clock.scheduler = testDispatcher.scheduler

        settingsRepository = mockk()
        contactRepository = mockk()
        announceRepository = mockk()
        rnsCore = mockk()
        rnsLxmf = mockk()
        preferredRepository = mockk()
        transportObserver = mockk()

        // Initialize mutable flows for reactive testing
        myRelayFlow = MutableStateFlow<ContactEntity?>(null)
        autoSelectFlow = MutableStateFlow(true)
        networkStatusFlow = MutableStateFlow<NetworkStatus>(NetworkStatus.READY)
        propagationStateFlow = MutableSharedFlow(replay = 1, extraBufferCapacity = 1)
        // Default: empty preferred list (legacy mode) + wifi transport.
        preferredListFlow = MutableStateFlow(emptyList())
        transportFlow = MutableStateFlow(CurrentTransport.WIFI_LIKE)

        // Mock networkStatus flow
        every { rnsCore.networkStatus } returns networkStatusFlow

        // Mock propagationStateFlow for sync completion observation
        every { rnsLxmf.propagationStateFlow } returns propagationStateFlow
        coEvery { rnsLxmf.getPropagationState() } returns Result.success(PropagationState.IDLE)

        coEvery { contactRepository.activeIdentityHash() } returns "local"
        coEvery { settingsRepository.automaticRelayHistory(any()) } returns emptyMap()
        coEvery { settingsRepository.saveAutomaticRelayHealth(any()) } just Runs
        coEvery { rnsLxmf.cancelMessageSync() } returns Result.success(Unit)

        // Default settings mocks
        coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
        coEvery { settingsRepository.getManualPropagationNode() } returns null
        coEvery { settingsRepository.getLastPropagationNode() } returns null
        coEvery { settingsRepository.saveLastPropagationNode(any()) } just Runs
        coEvery { settingsRepository.saveAutoSelectPropagationNode(any()) } just Runs
        coEvery { settingsRepository.saveManualPropagationNode(any()) } just Runs
        coEvery { settingsRepository.getLastSyncTimestamp() } returns null
        coEvery { settingsRepository.getAutoRetrieveEnabled() } returns false
        coEvery { settingsRepository.getRetrievalIntervalSeconds() } returns 30
        every { settingsRepository.autoSelectPropagationNodeFlow } returns autoSelectFlow
        every { settingsRepository.retrievalIntervalSecondsFlow } returns flowOf(30)
        every { settingsRepository.autoRetrieveEnabledFlow } returns flowOf(false)
        coEvery { settingsRepository.saveLastSyncTimestamp(any()) } just Runs
        every { settingsRepository.sortMessagesBySentTime } returns flowOf(false)

        // Default repository mocks
        every { announceRepository.getAnnouncesByTypes(any()) } returns flowOf(emptyList())
        every { announceRepository.getTopPropagationNodes(any()) } returns flowOf(emptyList())
        coEvery { announceRepository.getNodeTypeCounts() } returns emptyList()
        // A configured relay in production has a stored announce; default to an eligible
        // lxmd announce so legacy startup reconciliation keeps it. Tests that exercise a
        // missing announce override this with an explicit null.
        coEvery { announceRepository.getAnnounce(any()) } returns TestFactories.createAnnounce()
        coEvery { contactRepository.hasContact(any()) } returns false
        coEvery { contactRepository.addContactFromAnnounce(any(), any()) } returns Result.success(Unit)
        coEvery { contactRepository.clearMyRelay() } just Runs
        every { contactRepository.getMyRelayFlow() } returns myRelayFlow
        coEvery { rnsLxmf.setOutboundPropagationNode(any()) } returns Result.success(Unit)

        // Preferred-node list defaults: empty list (legacy mode) on wifi transport.
        every { preferredRepository.observeEnabled() } returns preferredListFlow
        // preferredRelayHashes (Node Details "In priority list" affordance) reads
        // observeOrdered(); default to an empty list so the property's stateIn collector
        // has an answer at construction.
        every { preferredRepository.observeOrdered() } returns flowOf(emptyList())
        coEvery { preferredRepository.count() } returns 0
        coEvery { preferredRepository.findByHash(any()) } returns null
        // Unreachable-failure record/clear: default to "not in list / no-op" so sync handlers
        // that classify a failure never hit an unstubbed mock. Individual tests override
        // contains() and recordFailure() when they assert the failure record.
        coEvery { preferredRepository.contains(any()) } returns false
        coEvery { preferredRepository.recordFailure(any(), any(), any(), any()) } just Runs
        coEvery { preferredRepository.clearFailure(any()) } just Runs
        // Default: no node is currently unreachable (failover not engaged).
        every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } returns false
        every { transportObserver.currentTransport } returns transportFlow

        // Mock setAsMyRelay to update the myRelayFlow (simulate database update)
        coEvery { contactRepository.setAsMyRelay(any(), any()) } answers {
            val destHash = firstArg<String>()
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = destHash, isMyRelay = true)
        }

        mockAutomaticRelayWrites()

        // Mock clearMyRelay to update the myRelayFlow
        coEvery { contactRepository.clearMyRelay() } answers {
            myRelayFlow.value = null
        }

        manager =
            PropagationNodeManager(
                settingsRepository = settingsRepository,
                contactRepository = contactRepository,
                announceRepository = announceRepository,
                rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                preferredPropagationNodeRepository = preferredRepository,
                transportObserver = transportObserver,
                scope = testScope.backgroundScope,
                defaultDispatcher = testDispatcher,
                timeProvider = clock,
            )
    }

    @After
    fun tearDown() {
        // Stop the manager to cancel any running coroutines (if initialized)
        if (::manager.isInitialized) {
            manager.stop()
        }
        // `scope = testScope.backgroundScope` (setup): this TestScope is built in @Before and no
        // runTest ever enters it, so nothing owns it. stop() only cancels the jobs the manager
        // tracked; its stateIn collectors and any untracked launch stay in that backgroundScope,
        // and a failure raised in a TestScope nobody entered goes straight to the fork-global
        // exception collector, to be blamed on whichever runTest starts next. Cancel it here,
        // while the stubs those coroutines call are still in place.
        testScope.backgroundScope.cancel()
        // No wait needed: PropagationNodeManager dispatches only through the injected
        // testDispatcher (no Dispatchers.IO/Default in the class), so the Thread.sleep(100) that
        // used to sit here let nothing run - these coroutines only move when the scheduler is
        // advanced, and nothing advances it after the test returns.
        Dispatchers.resetMain()
        clearAllMocks()
    }

    // ========== Lifecycle Tests ==========

    @Test
    fun `start - can be called without error`() =
        runTest {
            // Given: Propagation nodes available
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(announce))

            // When: start() is called
            manager.start()

            // Then: No exception thrown
            // Note: start() launches coroutines in backgroundScope which are async
            // The actual auto-selection logic is tested through selectBestRelay tests
            // We verify that stop() can be called after start()
            manager.stop()
        }

    @Test
    fun `start - auto-selects relay on startup when auto mode and no relay`() =
        runTest {
            // Given: Auto-select enabled, no relay configured, propagation node available
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Startup Relay",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))

            // Keep currentRelayState active (WhileSubscribed needs collector for upstream to run)
            manager.currentRelayState.test(timeout = 5.seconds) {
                // When: start() is called
                manager.start()

                // Wait for relay state to become Loaded (which unblocks the startup auto-select)
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                advanceUntilIdle()

                // Then: Should auto-select the relay
                val hashSlot = slot<String>()
                coVerify { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
                assertEquals(testDestHash, hashSlot.captured)

                cancelAndConsumeRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start - does not auto-select when auto mode disabled`() =
        runTest {
            // Given: Auto-select disabled
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
            autoSelectFlow.value = false

            // When
            val result = runCatching { manager.start() }
            advanceUntilIdle()

            // Then: Should complete successfully but NOT set any relay
            assertTrue("start() should complete without exception", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            manager.stop()
        }

    @Test
    fun `start - keeps eligible relay already configured`() =
        runTest {
            // Given: Auto-select enabled, relay already configured, and its announce is eligible
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val existingAnnounce = TestFactories.createAnnounce(destinationHash = testDestHash)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns existingAnnounce

            // When
            manager.start()
            runCurrent()

            // Then: The eligible existing relay is kept; no replacement or clear is written.
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
            manager.stop()
        }

    @Test
    fun `start - replaces ineligible relay with eligible candidate`() =
        runTest {
            // Given: Auto-select enabled, existing relay announce is ineligible, eligible candidate exists
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val ineligibleExisting =
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            val eligibleCandidate =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 3)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns ineligibleExisting
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(eligibleCandidate))

            // When
            manager.start()
            runCurrent()

            // Then: The ineligible relay is replaced by the eligible candidate.
            val hashSlot = slot<String>()
            coVerify(exactly = 1) { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash2, hashSlot.captured)
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
            manager.stop()
        }

    @Test
    fun `start - clears ineligible relay when no eligible candidate exists`() =
        runTest {
            // Given: Auto-select enabled, existing relay ineligible, no eligible candidate
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val ineligibleExisting =
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            val ineligibleCandidate =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    hops = 2,
                    appData = TestFactories.createPropagationNodeAppData(legacyFlag = true),
                )
            coEvery { announceRepository.getAnnounce(testDestHash) } returns ineligibleExisting
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleCandidate))

            // When
            manager.start()
            runCurrent()

            // Then: No replacement is selected and the ineligible relay is cleared.
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            coVerify(exactly = 1) { contactRepository.clearAutomaticRelay("local", any()) }
            assertNull(myRelayFlow.value)
            manager.stop()
        }

    @Test
    fun `start - reconciliation does not overwrite a manual relay chosen during announce reads`() =
        runTest {
            var autoSelect = true
            coEvery { settingsRepository.getAutoSelectPropagationNode() } answers { autoSelect }
            coEvery { settingsRepository.saveAutoSelectPropagationNode(any()) } answers {
                autoSelect = firstArg<Boolean>()
            }
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val readStarted = CompletableDeferred<Unit>()
            val releaseRead = CompletableDeferred<Unit>()
            coEvery { announceRepository.getAnnounce(testDestHash) } coAnswers {
                readStarted.complete(Unit)
                releaseRead.await()
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            }
            val eligibleCandidate =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 1)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(eligibleCandidate))

            manager.start()
            runCurrent()
            assertTrue("startup reconciliation should suspend on announce read", readStarted.isCompleted)

            // User chooses a manual relay while startup reconciliation is still reading.
            manager.setManualRelay(testDestHash3)
            releaseRead.complete(Unit)
            runCurrent()

            // Stale reconciliation must neither replace nor clear the newer manual choice.
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), testDestHash2, any()) }
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
            manager.stop()
        }

    @Test
    fun `enableAutoSelect - reconciliation does not overwrite a manual relay chosen during announce reads`() =
        runTest {
            var autoSelect = false
            coEvery { settingsRepository.getAutoSelectPropagationNode() } answers { autoSelect }
            coEvery { settingsRepository.saveAutoSelectPropagationNode(any()) } answers {
                autoSelect = firstArg<Boolean>()
            }
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val readStarted = CompletableDeferred<Unit>()
            val releaseRead = CompletableDeferred<Unit>()
            coEvery { announceRepository.getAnnounce(testDestHash) } coAnswers {
                readStarted.complete(Unit)
                releaseRead.await()
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            }
            val eligibleCandidate =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 1)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(eligibleCandidate))

            val enableJob = launch { manager.enableAutoSelect() }
            runCurrent()
            assertTrue("enableAutoSelect reconciliation should suspend on announce read", readStarted.isCompleted)

            // User chooses a manual relay while reconciliation is still reading.
            manager.setManualRelay(testDestHash3)
            releaseRead.complete(Unit)
            runCurrent()
            enableJob.join()

            // Stale reconciliation must neither replace nor clear the newer manual choice.
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), testDestHash2, any()) }
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
        }

    @Test
    fun `stop - cancels announce observer`() =
        runTest {
            // Given: Manager started
            manager.start()
            advanceUntilIdle()

            // When
            manager.stop()
            advanceUntilIdle()

            // Then: Observer should be cancelled (no crash, state preserved)
            // Further announces should not trigger selection
        }

    @Test
    fun `start - loads lastSyncTimestamp from settings`() =
        runTest {
            // Given: Last sync timestamp exists in settings
            val savedTimestamp = 1234567890L
            coEvery { settingsRepository.getLastSyncTimestamp() } returns savedTimestamp

            // When
            manager.start()

            // Wait for the timestamp to be loaded (it's done via scope.launch)
            manager.lastSyncTimestamp.test(timeout = 5.seconds) {
                // Skip initial null
                var value = awaitItem()
                if (value == null) {
                    value = awaitItem()
                }
                // Then: lastSyncTimestamp StateFlow should have the saved value
                assert(value == savedTimestamp) {
                    "lastSyncTimestamp should be loaded from settings, expected $savedTimestamp but got $value"
                }
                cancelAndConsumeRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start - observeRelayChanges syncs to Python on relay update`() =
        runTest {
            // Given: Manager started
            val result = runCatching { manager.start() }
            advanceUntilIdle()

            // When: Relay is updated (simulating database change)
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            runCurrent()
            assertTrue("start() should complete successfully", result.isSuccess)
            coVerify {
                rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(testDestHash)) })
            }

            manager.stop()
        }

    @Test
    fun `start - observeRelayChanges clears Python on relay removal`() =
        runTest {
            // Given: Manager started with a relay configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            val result = runCatching { manager.start() }

            // Keep both currentRelayState AND currentRelay active throughout test
            // With WhileSubscribed(5000L), we need active collectors on both for changes to propagate
            // through the full chain to observeRelayChanges
            manager.currentRelay.test(timeout = 5.seconds) {
                // Wait for initial relay to be processed
                var relay = awaitItem()
                while (relay == null) {
                    relay = awaitItem()
                }

                // Verify initial sync happened and allow coroutines to complete
                advanceUntilIdle()
                coVerify { rnsLxmf.setOutboundPropagationNode(any()) }
                io.mockk.clearMocks(rnsCore, rnsLxmf, answers = false, recordedCalls = true, verificationMarks = true)

                // When: Relay is removed (while collector is active)
                myRelayFlow.value = null

                // Wait for currentRelay to emit null
                relay = awaitItem()
                while (relay != null) {
                    relay = awaitItem()
                }

                // Allow observeRelayChanges coroutine to process the null emission
                advanceUntilIdle()

                // Then: Should clear Python layer
                assertTrue("start() should complete successfully", result.isSuccess)
                coVerify { rnsLxmf.setOutboundPropagationNode(null) }

                cancelAndConsumeRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start - startup auto-select respects autoSelect setting`() =
        runTest {
            // Given: Auto-select is disabled
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
            autoSelectFlow.value = false

            val announce =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    nodeType = "PROPAGATION_NODE",
                    hops = 1,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(announce))

            // When: Start with auto-select disabled
            val result = runCatching { manager.start() }
            advanceUntilIdle()

            // Then: Should NOT auto-select relay (auto-select is disabled)
            assertTrue("start() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }

            manager.stop()
        }

    // ========== selectBestRelay Tests (via enableAutoSelect) ==========

    @Test
    fun `selectBestRelay - picks nearest by hop count`() =
        runTest {
            // Given: Multiple propagation nodes with different hop counts
            val nearNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Near Node",
                    hops = 1,
                )
            val farNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "Far Node",
                    hops = 5,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(farNode, nearNode))

            // When: enableAutoSelect triggers selectBestRelay
            manager.enableAutoSelect()
            advanceUntilIdle()

            // Then: Should select nearest relay (1 hop), not the far one
            val hashSlot = slot<String>()
            coVerify { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash, hashSlot.captured)
        }

    @Test
    fun `selectBestRelay - excludes specified hash`() =
        runTest {
            // Given: Two relays, one to exclude
            val excludedNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Excluded Node",
                    hops = 1,
                )
            val remainingNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "Remaining Node",
                    hops = 3,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(excludedNode, remainingNode))

            // When: onRelayDeleted with excludeHash
            manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
            advanceUntilIdle()

            // Then: Should select remaining node (excluded node skipped)
            val hashSlot = slot<String>()
            coVerify { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash2, hashSlot.captured)
        }

    @Test
    fun `selectBestRelay - no-op when no propagation nodes available`() =
        runTest {
            // Given: No propagation nodes
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(emptyList())

            // When
            val result = runCatching { manager.enableAutoSelect() }
            advanceUntilIdle()

            // Then: Should complete successfully but NOT set any relay (nothing available)
            assertTrue("enableAutoSelect() should complete without exception", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
        }

    @Test
    fun `selectBestRelay - adds contact if not exists`() =
        runTest {
            // Given: Propagation node exists but contact does not
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "New Relay",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))
            coEvery { contactRepository.hasContact(testDestHash) } returns false

            // When
            manager.enableAutoSelect()
            advanceUntilIdle()

            // The atomic operation receives the announce key for a missing contact.
            val hashSlot = slot<String>()
            coVerify { contactRepository.commitAutomaticRelay("local", null, capture(hashSlot), node.publicKey) }
            assertEquals(testDestHash, hashSlot.captured)
            coVerify { contactRepository.commitAutomaticRelay("local", any(), testDestHash, any()) }
        }

    @Test
    fun `selectBestRelay - does not add contact if already exists`() =
        runTest {
            // Given: Propagation node exists and contact already exists
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Existing Relay",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))
            coEvery { contactRepository.hasContact(testDestHash) } returns true

            // When
            manager.enableAutoSelect()
            advanceUntilIdle()

            // Then: Should NOT add contact, but should set as relay
            coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }
            val hashSlot = slot<String>()
            coVerify { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash, hashSlot.captured)
        }

    @Test
    fun `selectBestRelay - aborts if the transaction rejects stale ownership`() =
        runTest {
            // The database rejects a stale selection after the final manager check.
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Flaky Relay",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.commitAutomaticRelay(any(), any(), any(), any()) } returns false

            // When
            manager.enableAutoSelect()
            advanceUntilIdle()

            assertNull(myRelayFlow.value)
            coVerify(exactly = 1) { contactRepository.commitAutomaticRelay("local", null, testDestHash, any()) }
        }

    // ========== selectBestRelay eligibility tests ==========

    @Test
    fun `selectBestRelay - picks nearest eligible and skips closer ineligible`() =
        runTest {
            val ineligibleNear =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 1,
                    appData = TestFactories.createPropagationNodeAppData(legacyFlag = true),
                )
            val eligibleFar =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 5)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleNear, eligibleFar))

            manager.enableAutoSelect()
            advanceUntilIdle()

            val hashSlot = slot<String>()
            coVerify(exactly = 1) { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash2, hashSlot.captured)
        }

    @Test
    fun `selectBestRelay - rejects each ineligible appData criterion`() =
        runTest {
            val rejectedAppData =
                listOf(
                    TestFactories.createPropagationNodeAppData(legacyFlag = true),
                    TestFactories.createPropagationNodeAppData(implementationName = null),
                    TestFactories.createPropagationNodeAppData(version = null),
                    TestFactories.createPropagationNodeAppData(implementationName = "lxmf"),
                    TestFactories.createPropagationNodeAppData(version = "1.2.99"),
                    TestFactories.createPropagationNodeAppData(version = "1.3.0-rc1"),
                    TestFactories.createPropagationNodeAppData(version = "not-a-version"),
                    oldLayoutPropagationAppData(),
                    nonMapMetadataPropagationAppData(),
                    byteArrayOf(0x97.toByte()),
                    byteArrayOf(0x80.toByte()),
                    null,
                )
            for (appData in rejectedAppData) {
                val node =
                    TestFactories.createAnnounce(
                        destinationHash = testDestHash,
                        hops = 1,
                        appData = appData,
                    )
                every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                    flowOf(listOf(node))

                manager.enableAutoSelect()
                advanceUntilIdle()

                coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
                coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }
                assertNull(myRelayFlow.value)
            }
        }

    @Test
    fun `selectBestRelay - no eligible candidate sets no relay`() =
        runTest {
            val ineligible =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 1,
                    appData = TestFactories.createPropagationNodeAppData(version = "1.2.99"),
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligible))

            manager.enableAutoSelect()
            advanceUntilIdle()

            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            assertNull(myRelayFlow.value)
        }

    // ========== setManualRelay Tests ==========

    @Test
    fun `setManualRelay - disables auto-select`() =
        runTest {
            // Given: Set up announce data
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Manual Relay",
                )

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoSelectPropagationNode(false) }
        }

    @Test
    fun `setManualRelay - saves manual node`() =
        runTest {
            // Given: Set up announce data
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Manual Relay",
                )

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(testDestHash) }
        }

    @Test
    fun `setManualRelay - updates current relay state`() =
        runTest {
            // Given: Set up announce data
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Manual Relay",
                    hops = 2,
                )

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then: Should set as relay in database
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelay - configures protocol via database update`() =
        runTest {
            // Given: Set up announce data
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Manual Relay",
                )

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then: Should set as relay in database (protocol update happens via observeRelayChanges)
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelay - sets as my relay in contacts`() =
        runTest {
            // Given: Set up announce data
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Manual Relay",
                )

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelay - adds contact if not exists and announce available`() =
        runTest {
            // Given: Contact does not exist but announce is available
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            val announce = TestFactories.createAnnounce()
            coEvery { announceRepository.getAnnounce(testDestHash) } returns announce

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.addContactFromAnnounce(testDestHash, announce.publicKey) }
        }

    @Test
    fun `setManualRelay - does not add contact if already exists`() =
        runTest {
            // Given: Contact already exists
            coEvery { contactRepository.hasContact(testDestHash) } returns true
            val announce = TestFactories.createAnnounce()
            coEvery { announceRepository.getAnnounce(testDestHash) } returns announce

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then: Should NOT add contact
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }

            // But should still set as relay
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelay - no announce creates a pending contact so the relay is backed`() =
        runTest {
            // Given: Contact does not exist AND announce is not available.
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { announceRepository.getAnnounce(testDestHash) } returns null
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            // Then: a PENDING contact is created (so the active relay has a backing contact
            // and the relay observer can sync it), not an announce contact.
            assertTrue("setManualRelay() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }
            coVerify(exactly = 1) { contactRepository.addPendingContact(testDestHash, null) }

            // And the relay is still set.
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelay - accepts ineligible announce appData`() =
        runTest {
            val ineligibleAnnounce =
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns ineligibleAnnounce

            val result = runCatching { manager.setManualRelay(testDestHash) }
            advanceUntilIdle()

            assertTrue("setManualRelay() should accept an ineligible announce", result.isSuccess)
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    // ========== enableAutoSelect Tests ==========

    @Test
    fun `enableAutoSelect - clears manual node`() =
        runTest {
            // When
            val result = runCatching { manager.enableAutoSelect() }
            advanceUntilIdle()

            // Then
            assertTrue("enableAutoSelect() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(null) }
        }

    @Test
    fun `enableAutoSelect - enables auto-select setting`() =
        runTest {
            // When
            val result = runCatching { manager.enableAutoSelect() }
            advanceUntilIdle()

            // Then
            assertTrue("enableAutoSelect() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoSelectPropagationNode(true) }
        }

    @Test
    fun `enableAutoSelect - selects nearest node`() =
        runTest {
            // Given: Multiple propagation nodes available
            val nearNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Near Node",
                    hops = 1,
                )
            val farNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "Far Node",
                    hops = 5,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(farNode, nearNode))
            coEvery { announceRepository.getAnnounce(testDestHash) } returns nearNode
            coEvery { announceRepository.getAnnounce(testDestHash2) } returns farNode

            // When
            val result = runCatching { manager.enableAutoSelect() }
            advanceUntilIdle()

            // Then: Should set nearest as relay in database
            assertTrue("enableAutoSelect() should complete successfully", result.isSuccess)
            coVerify { contactRepository.commitAutomaticRelay("local", any(), testDestHash, any()) }
        }

    @Test
    fun `enableAutoSelect - no propagation nodes does not set relay`() =
        runTest {
            // Given: No propagation nodes
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(emptyList())

            // When
            val result = runCatching { manager.enableAutoSelect() }
            advanceUntilIdle()

            // Then: Should not set any relay (nothing to select from)
            assertTrue("enableAutoSelect() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
        }

    @Test
    fun `enableAutoSelect - keeps eligible existing relay`() =
        runTest {
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(destinationHash = testDestHash)
            val closerCandidate =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 1)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(closerCandidate))

            manager.enableAutoSelect()
            advanceUntilIdle()

            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
        }

    @Test
    fun `enableAutoSelect - replaces ineligible existing relay with eligible candidate`() =
        runTest {
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    appData = TestFactories.createPropagationNodeAppData(version = "1.2.99"),
                )
            val eligibleCandidate =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 2)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(eligibleCandidate))

            manager.enableAutoSelect()
            advanceUntilIdle()

            val hashSlot = slot<String>()
            coVerify(exactly = 1) { contactRepository.commitAutomaticRelay("local", any(), capture(hashSlot), any()) }
            assertEquals(testDestHash2, hashSlot.captured)
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
        }

    @Test
    fun `enableAutoSelect - clears ineligible existing relay when no eligible candidate exists`() =
        runTest {
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(destinationHash = testDestHash, appData = null)
            val ineligibleCandidate =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    appData = TestFactories.createPropagationNodeAppData(implementationName = "lxmf"),
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleCandidate))

            manager.enableAutoSelect()
            advanceUntilIdle()

            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            coVerify(exactly = 1) { contactRepository.clearAutomaticRelay("local", any()) }
            assertNull(myRelayFlow.value)
        }

    // ========== clearRelay Tests ==========

    @Test
    fun `clearRelay - clears current state`() =
        runTest {
            // Given: Relay is set via manual selection
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Relay",
                    hops = 1,
                )
            manager.setManualRelay(testDestHash)
            advanceUntilIdle()

            // When
            val result = runCatching { manager.clearRelay() }
            advanceUntilIdle()

            // Then: Should clear relay in database
            assertTrue("clearRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.clearMyRelay() }
        }

    @Test
    fun `clearRelay - clears my relay in contacts`() =
        runTest {
            // When
            val result = runCatching { manager.clearRelay() }
            advanceUntilIdle()

            // Then
            assertTrue("clearRelay() should complete successfully", result.isSuccess)
            coVerify { contactRepository.clearMyRelay() }
        }

    @Test
    fun `clearRelay - clears manual node setting`() =
        runTest {
            // When
            val result = runCatching { manager.clearRelay() }
            advanceUntilIdle()

            // Then
            assertTrue("clearRelay() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(null) }
        }

    // ========== onRelayDeleted Tests ==========

    @Test
    fun `onRelayDeleted - clears manual node setting`() =
        runTest {
            // When: Relay deleted with autoSelectNew=true
            val result = runCatching { manager.onRelayDeleted(autoSelectNew = true) }
            advanceUntilIdle()

            // Then: Manual node setting should be cleared
            assertTrue("onRelayDeleted() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(null) }
        }

    @Test
    fun `onRelayDeleted - autoSelectNew true enables auto-select and picks relay`() =
        runTest {
            // Given: A propagation node available
            val newNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "New Node",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(newNode))

            // When
            val result = runCatching { manager.onRelayDeleted(autoSelectNew = true) }
            advanceUntilIdle()

            // Then: Should enable auto-select and set new relay
            assertTrue("onRelayDeleted() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoSelectPropagationNode(true) }
            coVerify { contactRepository.commitAutomaticRelay("local", any(), testDestHash2, any()) }
        }

    @Test
    fun `deletion reapplies unchanged preferred policy and skips deleted and incompatible nodes`() = runTest {
        preferredListFlow.value = listOf(
            preferredNode(testDestHash, "ANY"),
            preferredNode(testDestHash2, "CELLULAR_ONLY"),
            preferredNode(testDestHash3, "WIFI_ONLY"),
        )
        coEvery { preferredRepository.count() } returns 3
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            myRelayFlow.value = null
            manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
            runCurrent()
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 1) { contactRepository.commitPreferredRelay("local", null, testDestHash, any(), any()) }
            coVerify { rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(testDestHash3)) }) }
        }
    }

    @Test
    fun `set active now restores deleted preferred relay across transport change and restart`() = runTest {
        preferredListFlow.value = listOf(preferredNode(testDestHash, "ANY"), preferredNode(testDestHash2, "ANY"))
        coEvery { preferredRepository.count() } returns 2
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            myRelayFlow.value = null
            manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            manager.setManualRelay(testDestHash)
            transportFlow.value = CurrentTransport.CELLULAR
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
        }
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
        }
    }

    @Test
    fun `manual hash selection clears only the selected marker and does not immediately rerun priority order`() = runTest {
        preferredListFlow.value = listOf(preferredNode(testDestHash, "ANY"), preferredNode(testDestHash2, "ANY"))
        coEvery { preferredRepository.count() } returns 2
        coEvery { contactRepository.hasContact(testDestHash2) } returns true
        settingsRepository.setPreferredRelayDeleted("local", testDestHash2, 0)
        settingsRepository.setPreferredRelayDeleted("local", testDestHash3, 3)
        settingsRepository.setPreferredRelayDeleted("other", testDestHash2, 0)
        withRunningManager {
            runCurrent()
            manager.setManualRelayByHash(testDestHash2, null)
            runCurrent()
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            assertEquals(setOf("3:$testDestHash3"), settingsRepository.deletedPreferredRelays("local"))
            assertEquals(setOf("0:$testDestHash2"), settingsRepository.deletedPreferredRelays("other"))
        }
    }

    @Test
    fun `deletion falls back to announces when only the deleted preferred node matches`() = runTest {
        preferredListFlow.value = listOf(preferredNode(testDestHash, "ANY"), preferredNode(testDestHash2, "ANY"))
        every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
            firstArg<PreferredPropagationNodeEntity>().destinationHash == testDestHash2
        }
        automaticRetrieval(testDestHash, testDestHash2, testDestHash3)
        manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
        assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
    }

    @Test
    fun `automatic replacement still recovers on the next scheduled retrieval after deletion`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2, testDestHash3)
        preferredListFlow.value = listOf(preferredNode(testDestHash, "ANY"))
        coEvery { preferredRepository.count() } returns 1
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(completed))
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            myRelayFlow.value = null
            manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            advanceTimeBy(5_001)
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            assertEquals("no_path", history.getValue(testDestHash2).reason)
            assertEquals("complete", history.getValue(testDestHash3).reason)
            transportFlow.value = CurrentTransport.CELLULAR
            runCurrent()
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            preferredListFlow.value = listOf(preferredNode(testDestHash, "ANY").copy(id = 2))
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
        }
    }

    @Test
    fun `identity switch during preferred contact read cannot redirect deletion replacement`() = runTest {
        preferredListFlow.value = listOf(preferredNode(testDestHash2, "ANY"))
        coEvery { announceRepository.getAnnounce(testDestHash2) } coAnswers {
            coEvery { contactRepository.activeIdentityHash() } returns "other"
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash3, isMyRelay = true)
            TestFactories.createAnnounce(destinationHash = testDestHash2)
        }
        manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
        assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
        coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }
        coVerify(exactly = 0) { contactRepository.setAsMyRelay(any(), any()) }
    }

    @Test
    fun `remove only leaves relay unset even with matching preferred nodes`() = runTest {
        preferredListFlow.value = listOf(preferredNode(testDestHash2, "ANY"))
        manager.onRelayDeleted(autoSelectNew = false, excludeHash = testDestHash)
        assertNull(myRelayFlow.value)
        coVerify(exactly = 0) { contactRepository.commitPreferredRelay(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `onRelayDeleted - autoSelectNew true excludes deleted hash`() =
        runTest {
            // Given: Two propagation nodes - one is the deleted relay
            val deletedNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Deleted Node",
                    hops = 1,
                )
            val remainingNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "Remaining Node",
                    hops = 3,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(deletedNode, remainingNode))

            // When: Relay deleted with excludeHash
            val result =
                runCatching {
                    manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash)
                }
            advanceUntilIdle()

            // Then: Should skip deleted node and select remaining
            assertTrue("onRelayDeleted() should complete successfully", result.isSuccess)
            coVerify { contactRepository.commitAutomaticRelay("local", any(), testDestHash2, any()) }
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), testDestHash, any()) }
        }

    @Test
    fun `onRelayDeleted - autoSelectNew false disables auto-select and does not select relay`() =
        runTest {
            // Given: A propagation node available
            val newNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "New Node",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(newNode))

            // When: Relay deleted without auto-select
            val result = runCatching { manager.onRelayDeleted(autoSelectNew = false) }
            advanceUntilIdle()

            // Then: Should disable auto-select and NOT select any new relay
            assertTrue("onRelayDeleted() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(null) }
            coVerify { settingsRepository.saveAutoSelectPropagationNode(false) }
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
        }

    @Test
    fun `onRelayDeleted - autoSelectNew true no available nodes does not set relay`() =
        runTest {
            // Given: No propagation nodes
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(emptyList())

            // When
            val result = runCatching { manager.onRelayDeleted(autoSelectNew = true) }
            advanceUntilIdle()

            // Then: No relay to select, setAsMyRelay should not be called
            assertTrue("onRelayDeleted() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
        }

    // NOTE: Complex database source of truth flow tests have been removed due to
    // incompatibility with runBlocking in StateFlow initialization.
    // The relay source of truth behavior is tested via:
    // 1. ContactRepositoryTest - tests getAnyRelay() fallback
    // 2. SettingsViewModelTest - tests relay state preservation in loadSettings()
    // 3. The tests above that verify repository method calls (setAsMyRelay, clearMyRelay)

    // ========== triggerSync Race Condition Tests ==========

    @Test
    fun `triggerSync waits for relay state to load before checking relay`() =
        runTest {
            // Arrange: Set up the relay value BEFORE creating manager
            // This simulates the database already having a relay configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Mock the sync protocol call to return success
            val mockSyncState =
                network.columba.app.rns.api.model.PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // Verify the currentRelayState starts as Loading before any coroutines run
            assert(manager.currentRelayState.value is RelayLoadState.Loading) {
                "currentRelayState should start as Loading"
            }

            // Start collecting results BEFORE triggering sync (SharedFlow doesn't replay)
            manager.manualSyncResult.test(timeout = 10.seconds) {
                // Act: Trigger sync - this will wait for currentRelayState to become Loaded
                val syncJob =
                    async {
                        manager.triggerSync()
                    }

                // Run coroutines without time advancement to avoid infinite loops
                // The combine flow for currentRelayState should run and emit Loaded
                repeat(10) {
                    testDispatcher.scheduler.runCurrent()
                }

                // Wait for sync to complete
                syncJob.await()

                // Assert: Should NOT emit NoRelay - sync should proceed with the relay
                val result = awaitItem()
                assertNotEquals(
                    "Sync should wait for relay state and find configured relay",
                    SyncResult.NoRelay,
                    result,
                )
                cancelAndConsumeRemainingEvents()
            }
        }

    // ========== triggerSync Timeout Tests (COLUMBA-13) ==========

    @Test
    fun `triggerSync - times out and emits Error when relay state never loads`() =
        runTest(testDispatcher) {
            // Given: getMyRelayFlow returns a flow that never emits (simulates cold/stuck DB query)
            val neverEmittingFlow = MutableSharedFlow<ContactEntity?>()
            every { contactRepository.getMyRelayFlow() } returns neverEmittingFlow

            val stuckManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            // Verify relay state starts as Loading
            assert(stuckManager.currentRelayState.value is RelayLoadState.Loading) {
                "currentRelayState should start as Loading"
            }

            stuckManager.manualSyncResult.test(timeout = 30.seconds) {
                val syncJob = launch { stuckManager.triggerSync() }

                // Advance virtual time past the 10s timeout
                advanceTimeBy(10_001)
                runCurrent()

                // Should emit Error with timeout message
                val result = awaitItem()
                assert(result is SyncResult.Error) { "Expected SyncResult.Error, got $result" }
                assertEquals(
                    UiMessage.Text(R.string.propagation_relay_config_unavailable),
                    (result as SyncResult.Error).message,
                )

                syncJob.join()
                cancelAndConsumeRemainingEvents()
            }

            // isSyncing should still be false (we returned before setting it)
            assert(!stuckManager.isSyncing.value) { "isSyncing should be false after timeout" }

            // requestMessagesFromPropagationNode should NOT have been called
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }

            stuckManager.stop()
        }

    @Test
    fun `triggerSync - timeout with silent flag does not emit result`() =
        runTest(testDispatcher) {
            // Given: getMyRelayFlow returns a flow that never emits
            val neverEmittingFlow = MutableSharedFlow<ContactEntity?>()
            every { contactRepository.getMyRelayFlow() } returns neverEmittingFlow

            val stuckManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            // When: Trigger sync with silent=true
            stuckManager.manualSyncResult.test(timeout = 30.seconds) {
                val syncJob = launch { stuckManager.triggerSync(silent = true) }

                // Advance virtual time past the 10s timeout
                advanceTimeBy(10_001)
                runCurrent()

                // Then: sync should complete (returned early due to timeout)
                syncJob.join()

                // No SyncResult should have been emitted
                expectNoEvents()
                cancelAndConsumeRemainingEvents()
            }

            // And: isSyncing should still be false (returned before setting it)
            assert(!stuckManager.isSyncing.value) { "isSyncing should be false after silent timeout" }

            // And: relay state should still be Loading (never loaded)
            assert(stuckManager.currentRelayState.value is RelayLoadState.Loading) {
                "currentRelayState should still be Loading"
            }

            // And: No sync was attempted
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }

            stuckManager.stop()
        }

    @Test
    fun `triggerSync - succeeds when relay loads within timeout`() =
        runTest(testDispatcher) {
            // Given: getMyRelayFlow that emits after a delay (simulates slow DB query)
            val delayedRelayFlow = MutableSharedFlow<ContactEntity?>(replay = 1)
            every { contactRepository.getMyRelayFlow() } returns delayedRelayFlow

            val slowManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // Verify state starts as Loading
            assert(slowManager.currentRelayState.value is RelayLoadState.Loading) {
                "currentRelayState should start as Loading"
            }

            // Launch sync in background
            val syncJob = launch { slowManager.triggerSync() }

            // After 5s (within 10s timeout), the relay loads from the database
            advanceTimeBy(5_000)
            delayedRelayFlow.emit(
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                ),
            )
            advanceUntilIdle()
            syncJob.join()

            // Should have proceeded past the timeout check to call the sync protocol
            coVerify(atLeast = 1) { rnsLxmf.requestMessagesFromPropagationNode() }

            slowManager.stop()
        }

    @Test
    fun `triggerSync - does not time out when relay loads immediately`() =
        runTest {
            // Given: Relay is already configured (immediate load path)
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.failure(Exception("test"))

            // When: Trigger sync - relay is already loaded, should not timeout
            manager.manualSyncResult.test(timeout = 5.seconds) {
                manager.triggerSync()
                advanceUntilIdle()

                // Then: Should proceed to sync (get protocol error, not timeout error)
                val result = awaitItem()
                assert(result is SyncResult.Error) { "Expected SyncResult.Error, got $result" }
                assertNotEquals(
                    "Should not be timeout message",
                    UiMessage.Text(R.string.propagation_relay_config_unavailable),
                    (result as SyncResult.Error).message,
                )
                assertEquals(UiMessage.Raw("test"), result.message)
                cancelAndConsumeRemainingEvents()
            }
        }

    // ========== syncWithPropagationNode Tests ==========
    private val completed = PropagationState(7, "complete", 1f, 0)
    private val noPath = PropagationState(0xf0, "failed", 0f, 0)
    private val inFlight = PropagationState(4, "request_sent", 0.1f, 0)

    private inline fun withRunningManager(block: () -> Unit) {
        manager.start()
        try {
            block()
        } finally {
            manager.stop()
        }
    }

    private fun automaticRetrieval(vararg hashes: String): MutableMap<String, AutomaticRelayHealth> {
        every { settingsRepository.autoRetrieveEnabledFlow } returns flowOf(true)
        every { settingsRepository.retrievalIntervalSecondsFlow } returns flowOf(3600)
        coEvery { settingsRepository.getAutoRetrieveEnabled() } returns true
        val history = mutableMapOf<String, AutomaticRelayHealth>()
        coEvery { settingsRepository.automaticRelayHistory("local") } answers { history.toMap() }
        coEvery { settingsRepository.saveAutomaticRelayHealth(any()) } answers {
            val entry = firstArg<AutomaticRelayHealth>()
            history[entry.relay] = entry
        }
        val nodes = hashes.mapIndexed { index, hash -> TestFactories.createAnnounce(destinationHash = hash, hops = index + 1) }
        every { announceRepository.getAnnouncesByTypes(any()) } returns MutableStateFlow(nodes)
        return history
    }

    private fun denyNearestRelay() {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        val denied = PropagationState(0xf4, "failed", 0f, 0)
        history[testDestHash] = AutomaticRelayHealth.result("local", testDestHash, clock.millis(), null, denied)
    }

    @Test
    fun `deleting a relay skips the denied nearest candidate`() = runTest {
        denyNearestRelay()
        manager.onRelayDeleted(autoSelectNew = true, excludeHash = testDestHash3)
        assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
    }

    @Test
    fun `emptying the preferred list skips a previously denied relay`() = runTest {
        denyNearestRelay()
        preferredListFlow.value = listOf(preferredNode(testDestHash3, "ANY"))
        coEvery { preferredRepository.count() } returns 1
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            preferredListFlow.value = emptyList()
            runCurrent()
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
        }
    }

    @Test
    fun `transport fallback recovers without retrying an incompatible preferred node`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2, testDestHash3)
        preferredListFlow.value = listOf(preferredNode(testDestHash, "CELLULAR_ONLY"))
        coEvery { preferredRepository.count() } returns 1
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(completed))
        withRunningManager {
            runCurrent()
            assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
            advanceTimeBy(5_001)
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            assertEquals(setOf(testDestHash2, testDestHash3), history.keys)
            assertEquals("no_path", history.getValue(testDestHash2).reason)
            assertEquals("complete", history.getValue(testDestHash3).reason)
            transportFlow.value = CurrentTransport.CELLULAR
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
        }
        coVerify(exactly = 0) { preferredRepository.recordFailure(any(), any(), any(), any()) }
    }

    @Test
    fun `preferred transport returning during a fallback trial wins over completion`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2, testDestHash3)
        preferredListFlow.value = listOf(preferredNode(testDestHash, "CELLULAR_ONLY"))
        coEvery { preferredRepository.count() } returns 1
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(inFlight))
        coEvery { rnsLxmf.getPropagationState() } returns Result.success(completed)
        withRunningManager {
            advanceTimeBy(5_001)
            coVerify(exactly = 2) { rnsLxmf.requestMessagesFromPropagationNode() }
            transportFlow.value = CurrentTransport.CELLULAR
            advanceTimeBy(501)
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            assertEquals(setOf(testDestHash2), history.keys)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay(any(), any(), testDestHash3, any()) }
        }
    }

    @Test
    fun `automatic selection verifies next node immediately after no path and accepts empty completion`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(completed))
        withRunningManager {
            advanceTimeBy(5_001)
        }
        assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
        assertTrue(history.getValue(testDestHash).paused(clock.millis()))
        assertEquals("no_path", history.getValue(testDestHash).reason)
        assertEquals(manager.lastSyncTimestamp.value, history.getValue(testDestHash2).succeeded)
        assertTrue(manager.lastSyncTimestamp.value != null)
        coVerify(exactly = 2) { rnsLxmf.requestMessagesFromPropagationNode() }
        coVerify(exactly = 0) { preferredRepository.recordFailure(any(), any(), any(), any()) }
    }

    @Test
    fun `fresh install wakes on late relay announcement without waiting one hour`() = runTest {
        automaticRetrieval()
        val nodes = MutableStateFlow(emptyList<network.columba.app.data.repository.Announce>())
        every { announceRepository.getAnnouncesByTypes(any()) } returns nodes
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(completed)
        withRunningManager {
            advanceTimeBy(10_000)
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
            nodes.value = listOf(TestFactories.createAnnounce())
            runCurrent()
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            nodes.value = nodes.value + TestFactories.createAnnounce(destinationHash = testDestHash2)
            advanceTimeBy(60_000)
        }
        coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
    }

    @Test
    fun `idle and replayed completion never verify a relay and timeout cancels before replacement`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        propagationStateFlow.emit(completed)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(inFlight), Result.success(completed))
        withRunningManager {
            advanceTimeBy(6_000)
            assertNull(manager.lastSyncTimestamp.value)
            coVerify(exactly = 0) { settingsRepository.saveLastSyncTimestamp(any()) }
            advanceTimeBy(3_000)
        }
        assertEquals("timeout", history.getValue(testDestHash).reason)
        assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
        coVerifyOrder {
            rnsLxmf.requestMessagesFromPropagationNode()
            rnsLxmf.cancelMessageSync()
            rnsLxmf.requestMessagesFromPropagationNode()
        }
    }

    @Test
    fun `fallback result keeps the candidate relay as attempt owner`() = runTest {
        automaticRetrieval(testDestHash, testDestHash2)
        myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(PropagationState(0xf4, "failed", 0f, 0)))

        manager.syncWithPropagationNode()
        runCurrent()

        val update = manager.syncAttemptUpdates.value
        assertEquals(testDestHash2, update?.attempt?.relayHash)
        assertTrue(update?.result is SyncResult.Error)
        assertEquals(0xf4, (update?.result as? SyncResult.Error)?.errorCode)
    }

    @Test
    fun `recovery checks at most three distinct relays in a cycle`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2, testDestHash3, "dd".repeat(16))
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(noPath)
        manager.syncWithPropagationNode()
        runCurrent()
        assertEquals(setOf(testDestHash, testDestHash2, testDestHash3), history.keys)
        coVerify(exactly = 0) { contactRepository.addContactFromAnnounce(any(), any()) }
        coVerify(exactly = 3) { rnsLxmf.requestMessagesFromPropagationNode() }
        assertNull(manager.lastSyncTimestamp.value)
    }

    @Test
    fun `relay cooldown survives restart and unknown hops never win a tie`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        history[testDestHash] = AutomaticRelayHealth.result("local", testDestHash, clock.millis(), null, noPath)
        myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
        every { announceRepository.getAnnouncesByTypes(any()) } returns flowOf(
            listOf(
                TestFactories.createAnnounce(destinationHash = testDestHash, hops = 1),
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 4),
                TestFactories.createAnnounce(destinationHash = testDestHash3, hops = 0),
            ),
        )
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(completed)
        withRunningManager {
            advanceTimeBy(6_000)
        }
        assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
        coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
    }

    @Test
    fun `denied access is skipped on schedule but an explicit successful check clears it`() = runTest {
        val history = automaticRetrieval(testDestHash)
        myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(PropagationState(0xf4, "failed", 0f, 0)), Result.success(completed))
        withRunningManager {
            advanceTimeBy(5_001)
            assertEquals("access_denied", history.getValue(testDestHash).reason)
            manager.syncWithPropagationNode()
            runCurrent()
            coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
            manager.triggerSync()
            runCurrent()
            assertEquals(0, history.getValue(testDestHash).failures)
        }
    }

    @Test
    fun `cooldown wakes a stranded relay before the hourly interval`() = runTest {
        val history = automaticRetrieval(testDestHash)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returnsMany
            listOf(Result.success(noPath), Result.success(completed))
        withRunningManager {
            advanceTimeBy(5_000 + AutomaticRelayHealth.COOLDOWN_MS)
            coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
            advanceTimeBy(1)
            assertEquals(0, history.getValue(testDestHash).failures)
            coVerify(exactly = 2) { rnsLxmf.requestMessagesFromPropagationNode() }
        }
    }

    @Test
    fun `manual takeover during automatic trial preserves the new selection`() = runTest {
        val history = automaticRetrieval(testDestHash)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(inFlight)
        coEvery { rnsLxmf.getPropagationState() } returns Result.success(completed)
        manager.syncWithPropagationNode()
        runCurrent()
        coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
        myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash2, isMyRelay = true)
        advanceTimeBy(501)
        assertTrue(history.isEmpty())
        assertNull(manager.lastSyncTimestamp.value)
        assertEquals(testDestHash2, myRelayFlow.value?.destinationHash)
        coVerify { rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(testDestHash2)) }) }
    }

    @Test
    fun `identity change between attempt creation and retrieval aborts success`() = runTest {
        coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
        myRelayFlow.value =
            TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(completed)
        var identityReads = 0
        coEvery { contactRepository.activeIdentityHash() } answers {
            if (identityReads++ == 0) "local" else "other"
        }

        manager.syncWithPropagationNode()
        runCurrent()

        val update = manager.syncAttemptUpdates.value
        assertEquals("local", update?.attempt?.identity)
        assertEquals(SyncResult.NoRelay, update?.result)
        assertNull(manager.lastSyncTimestamp.value)
    }

    @Test
    fun `identity change during trial discards completion without committing a relay`() = runTest {
        val history = automaticRetrieval(testDestHash)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(inFlight)
        coEvery { rnsLxmf.getPropagationState() } returns Result.success(completed)
        manager.syncWithPropagationNode()
        runCurrent()
        coEvery { contactRepository.activeIdentityHash() } returns "other"
        advanceTimeBy(501)
        assertTrue(history.isEmpty())
        assertNull(manager.lastSyncTimestamp.value)
        assertNull(myRelayFlow.value)
    }

    @Test
    fun `manual assignment cannot be displaced by a failed sync`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
        myRelayFlow.value = TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns Result.success(noPath)
        manager.syncWithPropagationNode()
        runCurrent()
        assertTrue(history.isEmpty())
        assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
        coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
    }

    @Test
    fun `failed application and lost connectivity do not penalize a candidate`() = runTest {
        val history = automaticRetrieval(testDestHash, testDestHash2)
        coEvery { rnsLxmf.setOutboundPropagationNode(any()) } returns Result.failure(IllegalStateException("router not ready"))
        manager.syncWithPropagationNode()
        runCurrent()
        coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
        coEvery { rnsLxmf.setOutboundPropagationNode(any()) } returns Result.success(Unit)
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } answers {
            networkStatusFlow.value = NetworkStatus.SHUTDOWN
            Result.success(noPath)
        }
        manager.syncWithPropagationNode()
        runCurrent()
        assertTrue(history.isEmpty())
        coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
    }

    @Test
    fun `syncWithPropagationNode - skips when network not ready`() =
        runTest {
            // Given: Network is in SHUTDOWN state
            networkStatusFlow.value = NetworkStatus.SHUTDOWN

            // Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            val mockSyncState =
                network.columba.app.rns.api.model.PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When
            val result = runCatching { manager.syncWithPropagationNode() }
            advanceUntilIdle()

            // Then: Should not call requestMessagesFromPropagationNode because network is not ready
            assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
        }

    @Test
    fun `syncWithPropagationNode - skips when network is initializing`() =
        runTest {
            // Given: Network is INITIALIZING
            networkStatusFlow.value = NetworkStatus.INITIALIZING

            // Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // When
            val result = runCatching { manager.syncWithPropagationNode() }
            advanceUntilIdle()

            // Then: Should not call requestMessagesFromPropagationNode
            assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
        }

    @Test
    fun `syncWithPropagationNode - proceeds when network is ready`() =
        runTest {
            // Given: Network is READY
            networkStatusFlow.value = NetworkStatus.READY

            // Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            val mockSyncState =
                network.columba.app.rns.api.model.PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // Keep StateFlow active and wait for relay to load using Turbine
            // With WhileSubscribed(5000L), we need an active collector for .value to work
            manager.currentRelay.test(timeout = 5.seconds) {
                // Wait for relay to be set
                var relay = awaitItem()
                while (relay == null) {
                    relay = awaitItem()
                }

                // When - call while collector is active
                val result = runCatching { manager.syncWithPropagationNode() }
                advanceUntilIdle()

                // Then: Should call requestMessagesFromPropagationNode
                assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
                coVerify(atLeast = 1) { rnsLxmf.requestMessagesFromPropagationNode() }

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `syncWithPropagationNode - skips when no relay configured`() =
        runTest {
            // Given: No relay configured (myRelayFlow is null by default)
            advanceUntilIdle()

            // When
            val result = runCatching { manager.syncWithPropagationNode() }
            advanceUntilIdle()

            // Then: Should not call requestMessagesFromPropagationNode
            assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
        }

    @Test
    fun `syncWithPropagationNode - tries auto-select when no relay and auto enabled`() =
        runTest {
            // Given: No relay configured, auto-select enabled, and a propagation node available
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Auto Node",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))

            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(PropagationState(7, "complete", 1f, 0))
            manager.syncWithPropagationNode()
            runCurrent()

            // Check the newly applied relay in this cycle, even with the default hourly interval.
            assertEquals(testDestHash, myRelayFlow.value?.destinationHash)
            coVerify { contactRepository.commitAutomaticRelay("local", any(), testDestHash, any()) }
            coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }
        }

    @Test
    fun `syncWithPropagationNode - does not auto-select when auto disabled`() =
        runTest {
            // Given: No relay, auto-select disabled
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns false
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Node",
                    hops = 2,
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))

            // When
            val result = runCatching { manager.syncWithPropagationNode() }
            advanceUntilIdle()

            // Then: Should NOT auto-select or sync
            assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.commitAutomaticRelay("local", any(), any(), any()) }
            coVerify(exactly = 0) { rnsLxmf.requestMessagesFromPropagationNode() }
        }

    @Test
    fun `syncWithPropagationNode - skips when already syncing`() =
        runTest {
            // Given: Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            val mockSyncState =
                network.columba.app.rns.api.model.PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // Keep StateFlow active and wait for relay to load using Turbine
            // With WhileSubscribed(5000L), we need an active collector for .value to work
            manager.currentRelay.test(timeout = 5.seconds) {
                // Wait for relay to be set
                var relay = awaitItem()
                while (relay == null) {
                    relay = awaitItem()
                }

                // When: Call sync - while collector is active
                val result = runCatching { manager.syncWithPropagationNode() }
                advanceUntilIdle()

                // Then: Protocol should be called
                assertTrue("syncWithPropagationNode() should complete successfully", result.isSuccess)
                coVerify(atLeast = 1) { rnsLxmf.requestMessagesFromPropagationNode() }

                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `syncWithPropagationNode - updates lastSyncTimestamp on success`() =
        runTest {
            // Given: Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Start manager to observe propagation state changes
            val startResult = runCatching { manager.start() }

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When
            launch { manager.syncWithPropagationNode() }
            testScheduler.runCurrent()

            // Simulate propagation state callback with PR_COMPLETE (state 7)
            val completeState =
                PropagationState(
                    state = 7,
                    stateName = "complete",
                    progress = 1.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
            advanceTimeBy(500)
            testScheduler.runCurrent()

            // Then: Should save timestamp to settings repository
            assertTrue("start() should complete successfully", startResult.isSuccess)
            coVerify { settingsRepository.saveLastSyncTimestamp(any()) }

            // Stop manager to cancel observer
            manager.stop()
        }

    @Test
    fun `syncWithPropagationNode - handles protocol failure gracefully`() =
        runTest {
            // Given: Relay is configured but sync will fail
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.failure(Exception("Network error"))

            // When: Should not throw
            manager.syncWithPropagationNode()
            advanceUntilIdle()

            // Then: isSyncing should be false after failure
            assert(!manager.isSyncing.value) { "isSyncing should be false after failure" }
        }

    @Test
    fun `syncWithPropagationNode publishes terminal attempt evidence`() = runTest {
        networkStatusFlow.value = NetworkStatus.READY
        myRelayFlow.value =
            TestFactories.createContactEntity(
                destinationHash = testDestHash,
                isMyRelay = true,
            )
        coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
            Result.success(PropagationState(0xf0, "failed", 0f, 0))

        manager.syncWithPropagationNode()
        advanceUntilIdle()

        val update = manager.syncAttemptUpdates.value
        assertEquals(false, update?.attempt?.manual)
        assertEquals("local", update?.attempt?.identity)
        assertEquals(testDestHash, update?.attempt?.relayHash)
        assertTrue(update?.result is SyncResult.Error)
    }

    @Test
    fun `preferred relay hashes expose only enabled selection candidates`() = runTest {
        val enabled = preferredNode(testDestHash, "ANY")
        val disabled = preferredNode(testDestHash2, "ANY").copy(enabled = false)
        every { preferredRepository.observeOrdered() } returns flowOf(listOf(enabled, disabled))
        preferredListFlow.value = listOf(enabled)

        assertEquals(setOf(testDestHash, testDestHash2), manager.preferredRelayHashes.first())
        assertEquals(setOf(testDestHash), manager.effectivePreferredRelayHashes.first())
    }

    @Test
    fun `triggerSync - emits NoRelay when no relay configured`() = runTest {
            // Given: No relay configured
            advanceUntilIdle()

            // Wait for state to be Loaded(null)
            manager.currentRelayState.test(timeout = 5.seconds) {
                // Skip Loading state
                val state = awaitItem()
                if (state is RelayLoadState.Loading) {
                    awaitItem() // Wait for Loaded
                }
                cancelAndConsumeRemainingEvents()
            }

            // When: Trigger manual sync
            manager.manualSyncResult.test(timeout = 5.seconds) {
                manager.triggerSync()
                advanceUntilIdle()

                // Then: Should emit NoRelay
                val result = awaitItem()
                assert(result is SyncResult.NoRelay) {
                    "Should emit NoRelay when no relay configured, got $result"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `triggerSync - skips when already syncing`() =
        runTest {
            // Given: Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // Use a CompletableDeferred to control when the sync completes
            val syncCompletion = kotlinx.coroutines.CompletableDeferred<Unit>()
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } coAnswers {
                syncCompletion.await() // Wait until we explicitly complete it
                Result.success(
                    network.columba.app.rns.api.model.PropagationState(
                        state = 0,
                        stateName = "IDLE",
                        progress = 0.0f,
                        messagesReceived = 0,
                    ),
                )
            }

            // Start first sync (will set isSyncing = true)
            val firstSyncJob = async { manager.triggerSync() }

            // Run current tasks to start the sync and enter the "syncing" state
            testDispatcher.scheduler.runCurrent()

            // Verify isSyncing is true
            assert(manager.isSyncing.value) { "isSyncing should be true during sync" }

            // When: Try to trigger second sync while first is running
            manager.triggerSync()
            testDispatcher.scheduler.runCurrent()

            // Then: Protocol should only be called once (second call skipped)
            coVerify(exactly = 1) { rnsLxmf.requestMessagesFromPropagationNode() }

            // Cleanup - complete the deferred to let the first sync finish
            syncCompletion.complete(Unit)
            firstSyncJob.await()
        }

    @Test
    fun `triggerSync - emits Success on successful sync`() =
        runTest {
            // Given: Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Start manager to observe propagation state changes
            manager.start()

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When: Trigger sync and collect result
            manager.manualSyncResult.test(timeout = 5.seconds) {
                launch { manager.triggerSync() }
                testScheduler.runCurrent()

                // Simulate propagation state callback with PR_COMPLETE (state 7)
                val completeState =
                    PropagationState(
                        state = 7,
                        stateName = "complete",
                        progress = 1.0f,
                        messagesReceived = 3,
                    )
                coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
                advanceTimeBy(500)
                testScheduler.runCurrent()

                // Then: Should emit Success with messages count
                val result = awaitItem()
                assert(result is SyncResult.Success) {
                    "Should emit Success on successful sync, got $result"
                }
                assertEquals(3, (result as SyncResult.Success).messagesReceived)
                cancelAndConsumeRemainingEvents()
            }

            // Stop manager to cancel observer
            manager.stop()
        }

    @Test
    fun `triggerSync - emits Error on protocol failure`() =
        runTest {
            // Given: Relay is configured but sync will fail
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.failure(Exception("Network error"))

            // When: Trigger sync and collect result
            manager.manualSyncResult.test(timeout = 5.seconds) {
                manager.triggerSync()
                advanceUntilIdle()

                // Then: Should emit Error with message
                val result = awaitItem()
                assert(result is SyncResult.Error) {
                    "Should emit Error on protocol failure, got $result"
                }
                assert((result as SyncResult.Error).message == UiMessage.Raw("Network error")) {
                    "Error message should carry the exception text, got ${result.message}"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `sync records the unreachable reason on the active preferred relay`() =
        runTest {
            // Active relay is a preferred node, so a failure can be recorded for it.
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { preferredRepository.contains(testDestHash) } returns true
            // Move the virtual clock forward so the recorded failure timestamp (nowMs()) is a
            // positive epoch value, as asserted below.
            clock.advance(1_000_000)

            manager.start()
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // The initial response is an unreachable failure (python generic "failed", 0xf0 no-path).
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(PropagationState(state = 0xf0, stateName = "failed", progress = 0f, messagesReceived = 0))

            val codeSlot = slot<Int>()
            val reasonSlot = slot<String>()
            val tsSlot = slot<Long>()
            coEvery {
                preferredRepository.recordFailure(testDestHash, capture(codeSlot), capture(reasonSlot), capture(tsSlot))
            } just Runs

            manager.triggerSync(silent = true)
            advanceUntilIdle()

            // The failure reason was recorded on the active relay: 0xf0 no-path → the
            // stable storage token for the no-path explanation.
            assertEquals(0xf0, codeSlot.captured)
            assertEquals("pf:no_path", reasonSlot.captured)
            assertTrue(tsSlot.captured > 0L)
            manager.stop()
        }

    @Test
    fun `sync attributes an in-flight failure to the relay that started the sync, not the current relay`() =
        runTest {
            // Relay B starts the sync; before it completes the active relay switches to A.
            // The failure must be recorded on B (the relay that synced), not A.
            val bHash = testDestHash
            val aHash = testDestHash2
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            coEvery { preferredRepository.contains(bHash) } returns true
            coEvery { preferredRepository.contains(aHash) } returns false

            manager.start()
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // The sync is held in flight until we release it (the initial response is a
            // no-path failure, so it records a failure on completion).
            val syncCompletion = kotlinx.coroutines.CompletableDeferred<Unit>()
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } coAnswers {
                syncCompletion.await()
                Result.success(PropagationState(state = 0xf0, stateName = "failed", progress = 0f, messagesReceived = 0))
            }

            val syncJob = async { manager.triggerSync(silent = true) }
            // The sync starts and captures activeSyncRelayHash = B (the current relay now).
            runCurrent()
            assert(manager.isSyncing.value) { "sync should be in flight" }

            // Mid-sync: the active relay switches B -> A (as the recheck timer / a transport
            // flip would do). currentRelay now resolves to A.
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            runCurrent()
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)

            // Release the sync; it completes with B's failure.
            syncCompletion.complete(Unit)
            syncJob.join()
            runCurrent()

            // The failure is attributed to B (the relay that started the sync), not A.
            coVerify(exactly = 1) { preferredRepository.recordFailure(eq(bHash), any(), any(), any()) }
            coVerify(exactly = 0) { preferredRepository.recordFailure(eq(aHash), any(), any(), any()) }
            manager.stop()
        }

    @Test
    fun `sync does not record a failure for a non-preferred relay`() =
        runTest {
            // Active relay is NOT in the preferred list (legacy auto-selected) — no row to record on.
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { preferredRepository.contains(testDestHash) } returns false

            manager.start()
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(PropagationState(state = 0xf0, stateName = "failed", progress = 0f, messagesReceived = 0))

            manager.triggerSync(silent = true)
            advanceUntilIdle()

            // No preferred row → recordFailure is never invoked, and the sync still finalizes
            // (progress back to Idle, no longer syncing) — a real behavioral outcome, not just
            // a mock call-count.
            assertEquals(SyncProgress.Idle, manager.syncProgress.value)
            assertEquals(false, manager.isSyncing.value)
            coVerify(exactly = 0) { preferredRepository.recordFailure(any(), any(), any(), any()) }
            manager.stop()
        }

    @Test
    fun `sync clears a recorded failure when a preferred relay syncs successfully`() =
        runTest {
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = testDestHash, isMyRelay = true)
            coEvery { preferredRepository.contains(testDestHash) } returns true
            coEvery { preferredRepository.clearFailure(testDestHash) } just Runs

            manager.start()
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // Instant-complete sync to the active preferred relay.
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(PropagationState(state = 7, stateName = "complete", progress = 1f, messagesReceived = 2))

            manager.triggerSync(silent = true)
            advanceUntilIdle()

            // Completion bookkeeping ran (lastSyncTimestamp set) and a successful sync to the
            // active preferred relay clears any recorded failure.
            assertTrue(manager.lastSyncTimestamp.value != null)
            coVerify(exactly = 1) { preferredRepository.clearFailure(testDestHash) }
            manager.stop()
        }

    @Test
    fun `sync attributes an in-flight success to the relay that started the sync, not the current relay`() =
        runTest {
            // Relay B starts the sync; before it completes the active relay switches to A.
            // The recovery clear must target B (the relay that synced), not A — the success
            // terminal captures the starting hash before it opens the sync gate, so the
            // mid-sync switch (and the saveLastSyncTimestamp suspension) can't redirect it.
            val bHash = testDestHash
            val aHash = testDestHash2
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            coEvery { preferredRepository.contains(bHash) } returns true
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.clearFailure(bHash) } just Runs
            coEvery { preferredRepository.clearFailure(aHash) } just Runs

            manager.start()
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            // The sync is held in flight until we release it (the initial response is a
            // "complete" state, so it clears a failure on completion).
            val syncCompletion = kotlinx.coroutines.CompletableDeferred<Unit>()
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } coAnswers {
                syncCompletion.await()
                Result.success(PropagationState(state = 7, stateName = "complete", progress = 1f, messagesReceived = 2))
            }

            val syncJob = async { manager.triggerSync(silent = true) }
            // The sync starts and captures activeSyncRelayHash = B (the current relay now).
            runCurrent()
            assert(manager.isSyncing.value) { "sync should be in flight" }

            // Mid-sync: the active relay switches B -> A (as the recheck timer / a transport
            // flip would do). currentRelay now resolves to A.
            myRelayFlow.value =
                TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            runCurrent()
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)

            // Release the sync; it completes with B's success.
            syncCompletion.complete(Unit)
            syncJob.join()
            runCurrent()

            // The recovery clear is attributed to B (the relay that started the sync), not A.
            coVerify(exactly = 1) { preferredRepository.clearFailure(eq(bHash)) }
            coVerify(exactly = 0) { preferredRepository.clearFailure(eq(aHash)) }
            manager.stop()
        }

    @Test
    fun `triggerSync - updates lastSyncTimestamp on success`() =
        runTest {
            // Given: Relay is configured
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Start manager to observe propagation state changes
            manager.start()

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When
            launch { manager.triggerSync() }
            testScheduler.runCurrent()

            // Simulate propagation state callback with PR_COMPLETE (state 7)
            val completeState =
                PropagationState(
                    state = 7,
                    stateName = "complete",
                    progress = 1.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
            advanceTimeBy(500)
            testScheduler.runCurrent()

            // Then: Should save timestamp to settings repository
            coVerify { settingsRepository.saveLastSyncTimestamp(any()) }

            // And lastSyncTimestamp StateFlow should be updated
            assert(manager.lastSyncTimestamp.value != null) {
                "lastSyncTimestamp should be set after successful sync"
            }

            // Stop manager to cancel observer
            manager.stop()
        }

    // ========== RelayInfo Fallback Logic Tests (via currentRelay) ==========

    @Test
    fun `currentRelay - uses announce peerName when available`() =
        runTest {
            // Given: Relay with announce that has peerName
            val announcePeerName = "Announce Peer Name"
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = announcePeerName,
                    hops = 2,
                )

            myRelayFlow.value =
                TestFactories.createContactEntity(
                    TestFactories.ContactConfig(
                        destinationHash = testDestHash,
                        customNickname = "Custom Nickname",
                        isMyRelay = true,
                    ),
                )

            // Wait for state to settle
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading || (state as? RelayLoadState.Loaded)?.relay == null) {
                    state = awaitItem()
                }
                // Then: displayName should be the announce peerName (primary source)
                val relay = (state as RelayLoadState.Loaded).relay
                assert(relay != null) { "Relay should not be null" }
                assert(relay!!.displayName == announcePeerName) {
                    "displayName should be announce peerName '$announcePeerName', got '${relay.displayName}'"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `currentRelay - falls back to customNickname when no announce`() =
        runTest {
            // Given: Relay without announce data, but with customNickname
            coEvery { announceRepository.getAnnounce(testDestHash) } returns null

            val customNickname = "Custom Nickname"
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    TestFactories.ContactConfig(
                        destinationHash = testDestHash,
                        customNickname = customNickname,
                        isMyRelay = true,
                    ),
                )

            // Wait for state to settle
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading || (state as? RelayLoadState.Loaded)?.relay == null) {
                    state = awaitItem()
                }
                // Then: displayName should be the customNickname (fallback)
                val relay = (state as RelayLoadState.Loaded).relay
                assert(relay != null) { "Relay should not be null" }
                assert(relay!!.displayName == customNickname) {
                    "displayName should be customNickname '$customNickname', got '${relay.displayName}'"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `currentRelay - falls back to truncated hash when no names available`() =
        runTest {
            // Given: Relay without announce data and without customNickname
            coEvery { announceRepository.getAnnounce(testDestHash) } returns null

            myRelayFlow.value =
                TestFactories.createContactEntity(
                    TestFactories.ContactConfig(
                        destinationHash = testDestHash,
                        customNickname = null,
                        isMyRelay = true,
                    ),
                )

            // Wait for state to settle
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading || (state as? RelayLoadState.Loaded)?.relay == null) {
                    state = awaitItem()
                }
                // Then: displayName should be the truncated hash (final fallback)
                val relay = (state as RelayLoadState.Loaded).relay
                assert(relay != null) { "Relay should not be null" }
                assert(relay!!.displayName == testDestHash.take(12)) {
                    "displayName should be truncated hash '${testDestHash.take(12)}', got '${relay.displayName}'"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `currentRelay - uses announce lastSeenTimestamp when available`() =
        runTest {
            // Given: Relay with announce that has lastSeenTimestamp
            val announceTimestamp = 1700000000000L
            coEvery { announceRepository.getAnnounce(testDestHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    lastSeenTimestamp = announceTimestamp,
                )

            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for state to settle
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading || (state as? RelayLoadState.Loaded)?.relay == null) {
                    state = awaitItem()
                }
                // Then: lastSeenTimestamp should be from announce (primary source)
                val relay = (state as RelayLoadState.Loaded).relay
                assert(relay != null) { "Relay should not be null" }
                assert(relay!!.lastSeenTimestamp == announceTimestamp) {
                    "lastSeenTimestamp should be announce timestamp $announceTimestamp, got ${relay.lastSeenTimestamp}"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    @Test
    fun `currentRelay - falls back to contact lastInteractionTimestamp when no announce`() =
        runTest {
            // Given: Relay without announce data
            // The contact's lastInteractionTimestamp is set to 0 by TestFactories
            coEvery { announceRepository.getAnnounce(testDestHash) } returns null

            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )

            // Wait for state to settle
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading || (state as? RelayLoadState.Loaded)?.relay == null) {
                    state = awaitItem()
                }
                // Then: lastSeenTimestamp should fall back to contact's lastInteractionTimestamp (0)
                val relay = (state as RelayLoadState.Loaded).relay
                assert(relay != null) { "Relay should not be null" }
                // Contact's lastInteractionTimestamp is 0 as set by TestFactories
                assert(relay!!.lastSeenTimestamp == 0L) {
                    "lastSeenTimestamp should be contact timestamp 0, got ${relay.lastSeenTimestamp}"
                }
                cancelAndConsumeRemainingEvents()
            }
        }

    // ========== getAlternativeRelay Tests ==========

    @Test
    fun `getAlternativeRelay - returns nearest excluding current`() =
        runTest {
            // Given: Multiple propagation nodes, one is current (should be excluded)
            val currentNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    peerName = "Current",
                    hops = 2,
                    nodeType = "PROPAGATION_NODE",
                )
            val alternativeNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    peerName = "Alternative",
                    hops = 3,
                    nodeType = "PROPAGATION_NODE",
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(currentNode, alternativeNode))

            // When
            val result = manager.getAlternativeRelay(excludeHashes = listOf(testDestHash))

            // Then: Should return the alternative (not excluded)
            assert(result != null) { "Should return an alternative relay" }
            assert(result!!.destinationHash == testDestHash2) {
                "Should return testDestHash2, got ${result.destinationHash}"
            }
        }

    @Test
    fun `getAlternativeRelay - excludes multiple relays`() =
        runTest {
            // Given: Three nodes, two are excluded
            val node1 =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 1,
                    nodeType = "PROPAGATION_NODE",
                )
            val node2 =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    hops = 2,
                    nodeType = "PROPAGATION_NODE",
                )
            val node3 =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash3,
                    hops = 3,
                    nodeType = "PROPAGATION_NODE",
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node1, node2, node3))

            // When
            val result = manager.getAlternativeRelay(excludeHashes = listOf(testDestHash, testDestHash2))

            // Then: Should return node3 (only non-excluded)
            assert(result != null) { "Should return an alternative relay" }
            assert(result!!.destinationHash == testDestHash3) {
                "Should return testDestHash3, got ${result.destinationHash}"
            }
        }

    @Test
    fun `getAlternativeRelay - returns null when all excluded`() =
        runTest {
            // Given: All propagation nodes are excluded
            val node =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 1,
                    nodeType = "PROPAGATION_NODE",
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(node))

            // When
            val result = manager.getAlternativeRelay(excludeHashes = listOf(testDestHash))

            // Then: Should return null
            assert(result == null) { "Should return null when all nodes excluded" }
        }

    @Test
    fun `getAlternativeRelay - selects by hop count among available`() =
        runTest {
            // Given: Multiple alternatives available with different hop counts
            val farNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 5,
                    nodeType = "PROPAGATION_NODE",
                )
            val nearNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    hops = 2,
                    nodeType = "PROPAGATION_NODE",
                )
            val excludedNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash3,
                    hops = 1,
                    nodeType = "PROPAGATION_NODE",
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(farNode, nearNode, excludedNode))

            // When
            val result = manager.getAlternativeRelay(excludeHashes = listOf(testDestHash3))

            // Then: Should return nearest non-excluded (nearNode at 2 hops)
            assert(result != null) { "Should return an alternative relay" }
            assert(result!!.destinationHash == testDestHash2) {
                "Should return testDestHash2 (nearest), got ${result.destinationHash}"
            }
            assert(result.hops == 2) { "Should have 2 hops, got ${result.hops}" }
        }

    @Test
    fun `getAlternativeRelay - returns null when no propagation nodes available`() =
        runTest {
            // Given: No propagation nodes
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(emptyList())

            // When
            val result = manager.getAlternativeRelay(excludeHashes = emptyList())

            // Then: Should return null
            assert(result == null) { "Should return null when no propagation nodes" }
        }

    @Test
    fun `getAlternativeRelay - with empty exclude list returns nearest`() =
        runTest {
            // Given: Multiple propagation nodes
            val farNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 5,
                    nodeType = "PROPAGATION_NODE",
                )
            val nearNode =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    hops = 1,
                    nodeType = "PROPAGATION_NODE",
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(farNode, nearNode))

            // When: No exclusions
            val result = manager.getAlternativeRelay(excludeHashes = emptyList())

            // Then: Should return nearest (nearNode)
            assert(result != null) { "Should return a relay" }
            assert(result!!.destinationHash == testDestHash2) {
                "Should return nearest relay, got ${result.destinationHash}"
            }
        }

    @Test
    fun `getAlternativeRelay - filters ineligible nodes and returns null when none remain`() =
        runTest {
            val ineligibleNear =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash,
                    hops = 1,
                    appData = TestFactories.createPropagationNodeAppData(version = "1.2.99"),
                )
            val eligibleFar =
                TestFactories.createAnnounce(destinationHash = testDestHash2, hops = 4)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleNear, eligibleFar))

            val filtered = manager.getAlternativeRelay(excludeHashes = emptyList())
            assert(filtered != null) { "Should return the eligible alternative" }
            assertEquals(testDestHash2, filtered!!.destinationHash)

            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleNear))
            assertNull(manager.getAlternativeRelay(excludeHashes = emptyList()))
        }

    // ========== setManualRelayByHash Tests ==========

    @Test
    fun `setManualRelayByHash - disables auto-select`() =
        runTest {
            // Given: Mock addPendingContact for when contact doesn't exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveAutoSelectPropagationNode(false) }
        }

    @Test
    fun `setManualRelayByHash - saves manual node to settings`() =
        runTest {
            // Given: Mock addPendingContact for when contact doesn't exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { settingsRepository.saveManualPropagationNode(testDestHash) }
        }

    @Test
    fun `setManualRelayByHash - adds contact if not exists`() =
        runTest {
            // Given: Contact does not exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { contactRepository.addPendingContact(testDestHash, "My Relay") }
        }

    @Test
    fun `setManualRelayByHash - does not add contact if exists`() =
        runTest {
            // Given: Contact already exists
            coEvery { contactRepository.hasContact(testDestHash) } returns true

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then: Should NOT add contact
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify(exactly = 0) { contactRepository.addPendingContact(any(), any()) }

            // But should still set as relay
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelayByHash - sets as my relay`() =
        runTest {
            // Given: Mock addPendingContact for when contact doesn't exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    @Test
    fun `setManualRelayByHash - with nickname passes nickname to addPendingContact`() =
        runTest {
            // Given: Contact does not exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "Custom Nickname") }
            advanceUntilIdle()

            // Then: Nickname is passed to addPendingContact
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { contactRepository.addPendingContact(testDestHash, "Custom Nickname") }
        }

    @Test
    fun `setManualRelayByHash - with null nickname passes null to addPendingContact`() =
        runTest {
            // Given: Contact does not exist
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, null) }
            advanceUntilIdle()

            // Then: Null nickname is passed
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { contactRepository.addPendingContact(testDestHash, null) }
        }

    @Test
    fun `setManualRelayByHash - handles addPendingContact failure gracefully`() =
        runTest {
            // Given: Contact does not exist but adding fails
            coEvery { contactRepository.hasContact(testDestHash) } returns false
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.failure(RuntimeException("Database error"))

            // When
            val result = runCatching { manager.setManualRelayByHash(testDestHash, "My Relay") }
            advanceUntilIdle()

            // Then: Should still set as relay even if contact add fails
            assertTrue("setManualRelayByHash() should complete successfully", result.isSuccess)
            coVerify { contactRepository.setAsMyRelay(testDestHash, clearOther = true) }
        }

    // ========== start() Debug Logging Tests ==========

    @Test
    fun `start - logs nodeType counts with propagation nodes present`() =
        runTest {
            // Given: Database has propagation nodes
            // Clear existing mock state and set up fresh behavior
            clearAllMocks()
            coEvery { announceRepository.getNodeTypeCounts() } returns
                listOf(
                    Pair("PROPAGATION_NODE", 5),
                    Pair("PEER", 10),
                )
            every { announceRepository.getTopPropagationNodes(any()) } returns flowOf(emptyList())
            every { announceRepository.getAnnouncesByTypes(any()) } returns flowOf(emptyList())
            coEvery { announceRepository.getAnnounce(any()) } returns null
            every { contactRepository.getMyRelayFlow() } returns flowOf(null)
            every { settingsRepository.autoSelectPropagationNodeFlow } returns flowOf(true)
            every { settingsRepository.retrievalIntervalSecondsFlow } returns flowOf(60)
            every { settingsRepository.autoRetrieveEnabledFlow } returns flowOf(false)
            coEvery { settingsRepository.getLastSyncTimestamp() } returns null
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            coEvery { settingsRepository.getManualPropagationNode() } returns null

            // Create a fresh manager with the mock set up
            val testManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = testScope.backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            // When: Start is called - exercises the nodeType logging code path
            testManager.start()
            advanceUntilIdle()

            // Then: No exception thrown (code path exercised for coverage)
            testManager.stop()
        }

    @Test
    fun `start - logs warning when no propagation nodes in database`() =
        runTest {
            // Given: Database has no propagation nodes (only peers) - triggers warning log
            clearAllMocks()
            coEvery { announceRepository.getNodeTypeCounts() } returns
                listOf(
                    Pair("PEER", 10),
                )
            every { announceRepository.getTopPropagationNodes(any()) } returns flowOf(emptyList())
            every { announceRepository.getAnnouncesByTypes(any()) } returns flowOf(emptyList())
            coEvery { announceRepository.getAnnounce(any()) } returns null
            every { contactRepository.getMyRelayFlow() } returns flowOf(null)
            every { settingsRepository.autoSelectPropagationNodeFlow } returns flowOf(true)
            every { settingsRepository.retrievalIntervalSecondsFlow } returns flowOf(60)
            every { settingsRepository.autoRetrieveEnabledFlow } returns flowOf(false)
            coEvery { settingsRepository.getLastSyncTimestamp() } returns null
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            coEvery { settingsRepository.getManualPropagationNode() } returns null

            // Create a fresh manager with the mock set up
            val testManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = testScope.backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            // When: Start is called - exercises the warning log code path
            testManager.start()
            advanceUntilIdle()

            // Then: No exception thrown (code path exercised for coverage)
            testManager.stop()
        }

    @Test
    fun `start - handles getNodeTypeCounts exception gracefully`() =
        runTest {
            // Given: getNodeTypeCounts throws an exception - exercises catch block
            clearAllMocks()
            coEvery { announceRepository.getNodeTypeCounts() } throws RuntimeException("Database error")
            every { announceRepository.getTopPropagationNodes(any()) } returns flowOf(emptyList())
            every { announceRepository.getAnnouncesByTypes(any()) } returns flowOf(emptyList())
            coEvery { announceRepository.getAnnounce(any()) } returns null
            every { contactRepository.getMyRelayFlow() } returns flowOf(null)
            every { settingsRepository.autoSelectPropagationNodeFlow } returns flowOf(true)
            every { settingsRepository.retrievalIntervalSecondsFlow } returns flowOf(60)
            every { settingsRepository.autoRetrieveEnabledFlow } returns flowOf(false)
            coEvery { settingsRepository.getLastSyncTimestamp() } returns null
            coEvery { settingsRepository.getAutoSelectPropagationNode() } returns true
            coEvery { settingsRepository.getManualPropagationNode() } returns null

            // Create a fresh manager with the mock set up
            val testManager =
                PropagationNodeManager(
                    settingsRepository = settingsRepository,
                    contactRepository = contactRepository,
                    announceRepository = announceRepository,
                    rnsCore = rnsCore,
                    rnsLxmf = rnsLxmf,
                    preferredPropagationNodeRepository = preferredRepository,
                    transportObserver = transportObserver,
                    scope = testScope.backgroundScope,
                    defaultDispatcher = testDispatcher,
                )

            // When: Start is called (should not throw) - exercises exception handler
            testManager.start()
            advanceUntilIdle()

            // Then: No exception thrown, manager continues to function
            testManager.stop()
        }

    // ========== SyncProgress.Complete Tests ==========

    @Test
    fun `syncProgress is Complete when messagesReceived greater than zero`() =
        runTest {
            // Given: Relay is configured and manager started
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            manager.start()

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When: Start sync and complete with messages received
            manager.syncProgress.test(timeout = 5.seconds) {
                // Skip initial state
                awaitItem()

                launch { manager.triggerSync() }
                testScheduler.runCurrent()

                // Simulate sync completion with messages received (PR_COMPLETE state = 7)
                val completeState =
                    PropagationState(
                        state = 7,
                        stateName = "complete",
                        progress = 1.0f,
                        messagesReceived = 5,
                    )
                coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
                advanceTimeBy(500)
                testScheduler.runCurrent()

                // Then: syncProgress should be Complete
                var progress = awaitItem()
                // Skip Starting state if present
                while (progress is SyncProgress.Starting || progress is SyncProgress.InProgress) {
                    progress = awaitItem()
                }
                assertEquals(SyncProgress.Complete, progress)
                cancelAndConsumeRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `syncProgress is Idle when messagesReceived is zero`() =
        runTest {
            // Given: Relay is configured and manager started
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            manager.start()

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When: Start sync and complete with zero messages
            manager.syncProgress.test(timeout = 5.seconds) {
                // Skip initial state
                awaitItem()

                launch { manager.triggerSync() }
                testScheduler.runCurrent()

                // Simulate sync completion with NO messages received (PR_COMPLETE state = 7)
                val completeState =
                    PropagationState(
                        state = 7,
                        stateName = "complete",
                        progress = 1.0f,
                        messagesReceived = 0,
                    )
                coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
                advanceTimeBy(500)
                testScheduler.runCurrent()

                // Then: syncProgress should go straight to Idle (not Complete)
                var progress = awaitItem()
                // Skip Starting state if present
                while (progress is SyncProgress.Starting || progress is SyncProgress.InProgress) {
                    progress = awaitItem()
                }
                assertEquals(SyncProgress.Idle, progress)
                cancelAndConsumeRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `syncProgress Complete transitions to Idle after delay`() =
        runTest {
            // Given: Relay is configured and manager started
            myRelayFlow.value =
                TestFactories.createContactEntity(
                    destinationHash = testDestHash,
                    isMyRelay = true,
                )
            manager.start()

            // Wait for currentRelayState to become Loaded
            manager.currentRelayState.test(timeout = 5.seconds) {
                var state = awaitItem()
                while (state is RelayLoadState.Loading) {
                    state = awaitItem()
                }
                cancelAndConsumeRemainingEvents()
            }

            val mockSyncState =
                PropagationState(
                    state = 0,
                    stateName = "IDLE",
                    progress = 0.0f,
                    messagesReceived = 0,
                )
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(mockSyncState)

            // When: Start sync, complete with messages, then wait for delay
            launch { manager.triggerSync() }
            testScheduler.runCurrent()

            // Simulate sync completion with messages (PR_COMPLETE state = 7)
            val completeState =
                PropagationState(
                    state = 7,
                    stateName = "complete",
                    progress = 1.0f,
                    messagesReceived = 3,
                )
            coEvery { rnsLxmf.getPropagationState() } returns Result.success(completeState)
            advanceTimeBy(500)
            testScheduler.runCurrent()

            // Verify Complete state
            assertEquals(SyncProgress.Complete, manager.syncProgress.value)

            // Advance time past the 2 second delay
            testScheduler.advanceTimeBy(2001)

            // Then: syncProgress should transition to Idle
            assertEquals(SyncProgress.Idle, manager.syncProgress.value)

            manager.stop()
        }

    @Test
    fun `writer - preferred-list FromList remains unfiltered for ineligible announce`() =
        runTest {
            val hash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(hash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns false
            val ineligibleAnnounce =
                TestFactories.createAnnounce(
                    destinationHash = hash,
                    appData = TestFactories.createPropagationNodeAppData(legacyFlag = true),
                )
            coEvery { announceRepository.getAnnounce(hash) } returns ineligibleAnnounce

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(hash, myRelayFlow.value?.destinationHash)
            coVerify { contactRepository.commitPreferredRelay("local", null, hash, any(), any()) }
            manager.stop()
        }

    // ========== Preferred-node list writer (Ticket 03) ==========

    private fun oldLayoutPropagationAppData(): ByteArray {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        packer.packMapHeader(2)
        packer.packInt(0xFE)
        packer.packString("lxmd")
        packer.packInt(0x00)
        packer.packString("1.3.2")
        packer.packLong(0L)
        packer.packBoolean(false)
        packer.packInt(1)
        packer.packInt(1)
        packer.packArrayHeader(3)
        packer.packInt(10)
        packer.packInt(2)
        packer.packInt(11)
        packer.packMapHeader(0)
        return packer.toByteArray()
    }

    private fun nonMapMetadataPropagationAppData(): ByteArray {
        val packer = MessagePack.newDefaultBufferPacker()
        packer.packArrayHeader(7)
        packer.packBoolean(false)
        packer.packLong(0L)
        packer.packBoolean(false)
        packer.packInt(1)
        packer.packInt(1)
        packer.packArrayHeader(3)
        packer.packInt(10)
        packer.packInt(2)
        packer.packInt(11)
        packer.packString("not-a-map")
        return packer.toByteArray()
    }

    private fun preferredNode(hash: String, restriction: String) =
        PreferredPropagationNodeEntity(
            destinationHash = hash,
            priority = 0,
            networkRestriction = restriction,
            enabled = true,
        )

    /**
     * Drain the shared test scheduler until the active relay (`myRelayFlow`) has
     * converged, without advancing virtual time.
     *
     * `advanceUntilIdle()` is deliberately NOT used here: after `start()` it
     * re-wakes the periodic-sync `delay()` loop every round and OOMs the fork.
     * `runCurrent()` only drains tasks that are ready *now*, so the delay-based
     * periodic loop stays suspended and no virtual time elapses.
     *
     * Convergence = the relay holds the same *non-null* value across two consecutive
     * drain rounds. A single unchanged round is not enough: after a transport flip the
     * writer's `combine` (preferred list × transport) must recombine and the nested
     * `applyPreferredRelay` chain must propagate before the new relay lands, which can
     * take more than one ready-task drain. The two-round hysteresis makes the transport
     * flip test deterministic without advancing virtual time.
     */
    private fun TestScope.flushRelayUntilStable(maxRounds: Int = 60) {
        var previous: String? = myRelayFlow.value?.destinationHash
        var stableRounds = 0
        repeat(maxRounds) {
            runCurrent()
            val current = myRelayFlow.value?.destinationHash
            if (current != null && current == previous) {
                stableRounds++
                if (stableRounds >= 2) return
            } else {
                stableRounds = 0
            }
            previous = current
        }
    }

    @Test
    fun `writer - non-empty wifi-only list on wifi transport sets that node as relay`() =
        runTest {
            preferredListFlow.value = listOf(preferredNode("aa11", "WIFI_ONLY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()

            // The active relay converges to the wifi-only node.
            assertEquals("aa11", myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - empty list does not fight the legacy auto-select (legacy owns relay)`() =
        runTest {
            // Empty preferred list = legacy mode. The startup one-shot should pick the
            // nearest announced node; the writer stays idle.
            preferredListFlow.value = emptyList()
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()

            // The active relay converges to the legacy nearest node (not a preferred hash).
            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - transport flip re-resolves the active relay (wifi to cellular)`() =
        runTest {
            // onboard-style node is wifi-only, internet-style node is ANY (ashore fallback).
            // Hashes must be hex-valid: the relay observer hex-decodes the active relay's
            // destinationHash (syncRelayToPython) once it becomes the active relay.
            val wifiOnlyHash = "a1b2c3d4e5f6a7b8"
            val anyHash = "f6e5d4c3b2a10987"
            preferredListFlow.value = listOf(
                preferredNode(wifiOnlyHash, "WIFI_ONLY"),
                preferredNode(anyHash, "ANY"),
            )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            // On wifi the wifi-only node is active.
            assertEquals(wifiOnlyHash, myRelayFlow.value?.destinationHash)

            // Ashore: cellular. The wifi-only node no longer matches; ANY is the fallback.
            transportFlow.value = CurrentTransport.CELLULAR
            flushRelayUntilStable()
            // The active relay re-resolved to the cellular/ANY node.
            assertEquals(anyHash, myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - currently-unreachable preferred node fails over to next in priority order`() =
        runTest {
            val anyHash = "a1b2c3d4e5f6a7b8"
            val wifiHash = "f6e5d4c3b2a10987"
            // Highest-priority ANY node has a failure within the cooldown window; the wifi node
            // does not. The writer must skip the unreachable one and pick the wifi node.
            val unreachable = preferredNode(anyHash, "ANY").copy(lastFailureAt = 42L)
            preferredListFlow.value = listOf(unreachable, preferredNode(wifiHash, "WIFI_ONLY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
                (firstArg<PreferredPropagationNodeEntity>().destinationHash == anyHash)
            }

            manager.start()
            flushRelayUntilStable()

            // The unreachable ANY node is skipped; the active relay is the next-in-order wifi node.
            assertEquals(wifiHash, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitPreferredRelay("local", any(), anyHash, any(), any()) }
            manager.stop()
        }

    @Test
    fun `writer - all-preferred-unreachable falls back to legacy nearest`() =
        runTest {
            val anyHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(anyHash, "ANY").copy(lastFailureAt = 42L))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } returns true
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()

            // All preferred unreachable → legacy nearest is chosen, not the preferred node.
            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.commitPreferredRelay("local", any(), anyHash, any(), any()) }
            manager.stop()
        }

    @Test
    fun `writer - legacy fallback does not re-pick the unreachable preferred relay`() =
        runTest {
            // The only preferred node is ALSO the nearest announce. When it is marked
            // unreachable, the legacy nearest fallback must NOT re-select it (that would bypass
            // the cooldown); with nothing else available the relay stays unselected.
            val anyHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(anyHash, "ANY").copy(lastFailureAt = 42L))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } returns true
            // The nearest announce is the very preferred node we just marked unreachable.
            val announce = TestFactories.createAnnounce(destinationHash = anyHash, hops = 1)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()

            // The excluded preferred relay is not selected by the fallback either, and with it
            // the only candidate there is nothing to select — so no relay is set at all.
            assertNull(myRelayFlow.value)
            coVerify(exactly = 0) { contactRepository.commitPreferredRelay("local", any(), anyHash, any(), any()) }
            manager.stop()
        }

    @Test
    fun `writer - recovered preferred relay is retried once its failure cooldown elapses`() =
        runTest {
            // Higher-priority relay A has a failure inside the cooldown; B is healthy. The
            // writer fails over to B. When A's cooldown elapses the writer must re-evaluate and
            // re-select A — even though the list and transport never change in the meantime.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            // A's failure was recorded at virtual time T0 = 1_000_000 ms; the clock baseline is
            // moved to T0 so the failure is "just now" (age 0 → inside the cooldown window).
            val aFailedAt = 1_000_000L
            // Move the clock's baseline to the failure time so "now" starts there; the failure
            // is then in the past (age 0 → inside the cooldown window).
            clock.advance(aFailedAt)
            preferredListFlow.value = listOf(
                preferredNode(aHash, "ANY").copy(lastFailureAt = aFailedAt),
                preferredNode(bHash, "ANY"),
            )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true
            // A is unreachable while now < aFailedAt + cooldown; B never is.
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
                val node = firstArg<PreferredPropagationNodeEntity>()
                val now = secondArg<Long>()
                node.destinationHash == aHash && (now - node.lastFailureAt!!) in 0..(600_000L)
            }

            manager.start()
            flushRelayUntilStable()

            // While A is still inside its cooldown, the active relay is the healthy B.
            assertEquals(bHash, myRelayFlow.value?.destinationHash)

            // Advance virtual time past A's failure + cooldown. The scheduled recheck fires,
            // the writer re-evaluates with A now re-eligible, and re-selects the higher-priority A.
            advanceTimeBy(aFailedAt + 600_001L)
            flushRelayUntilStable()

            // A's cooldown has elapsed and it is re-selected ahead of B.
            assertEquals(aHash, myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `reportRelayUnreachable records the failure and retries once the relay changes to a different one`() =
        runTest {
            // Relay A is the active relay. A propagation send (or sync) fails against A →
            // reportRelayUnreachable records A's failure and schedules the failed action to
            // re-run. When the writer fails over (the active relay becomes B), the pending retry
            // must fire exactly once against the new relay, and the failure must have been
            // recorded on the relay that failed (A), not the one we fail over to (B).
            //
            // The relay change is driven directly via myRelayFlow (the same flow the writer's
            // setAsMyRelay writes in production) — the writer's own failover-to-next logic is
            // covered by the `writer - ...` tests below; this test isolates the retry-on-change.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.contains(bHash) } returns true

            manager.start()
            // Start on relay A.
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)

            var retryInvocations = 0
            // A failed (no-path terminal). The retry closure re-drives the failed action.
            manager.reportRelayUnreachable(
                state = PropagationState(state = 9, stateName = "no_path", progress = 0f, messagesReceived = 0),
                retryAction = { retryInvocations++ },
            )
            runCurrent()

            // The failure is recorded on the relay that failed (A).
            coVerify(exactly = 1) {
                preferredRepository.recordFailure(aHash, 9, "pf:no_path", any())
            }
            coVerify(exactly = 0) { preferredRepository.recordFailure(bHash, any(), any(), any()) }

            // The writer fails over to B: the pending retry fires exactly once, now that the
            // active relay is no longer the one that failed.
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(bHash, manager.currentRelay.value?.destinationHash)
            assertEquals(1, retryInvocations)
            manager.stop()
        }

    @Test
    fun `reportRelayUnreachable does not retry when the active relay does not change`() =
        runTest {
            // A relay fails and a retry is registered, but the active relay never changes away
            // from the one that failed. The retry must NOT fire — firing it would re-drive the
            // operation against the very relay that just failed. The failure is still recorded.
            val aHash = "a1b2c3d4e5f6a7b8"
            coEvery { preferredRepository.contains(aHash) } returns true

            manager.start()
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)

            var retryInvocations = 0
            manager.reportRelayUnreachable(
                state = PropagationState(state = 9, stateName = "no_path", progress = 0f, messagesReceived = 0),
                retryAction = { retryInvocations++ },
            )
            runCurrent()

            // Failure recorded, but no relay change occurred → the retry never fires.
            coVerify(exactly = 1) { preferredRepository.recordFailure(aHash, 9, "pf:no_path", any()) }
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)
            assertEquals(0, retryInvocations)
            manager.stop()
        }

    @Test
    fun `a transient null during failover does not drop the pending retry`() =
        runTest {
            // Regression for the on-device bug: setAsMyRelay(clearOther = true) clears the
            // failed relay before setting the replacement, so currentRelay emits null between
            // the two. firePendingRelayRetryIfDue(null) must NOT drop the pending retry — the
            // real next relay arrives right after and must still fire it exactly once.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.contains(bHash) } returns true

            manager.start()
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(aHash, manager.currentRelay.value?.destinationHash)

            var retryInvocations = 0
            manager.reportRelayUnreachable(
                state = PropagationState(state = 9, stateName = "no_path", progress = 0f, messagesReceived = 0),
                retryAction = { retryInvocations++ },
            )
            runCurrent()

            // The failover clears A (null) before setting B — exactly the production order.
            myRelayFlow.value = null
            flushRelayUntilStable()
            // The transient null must NOT have fired or dropped the retry.
            assertEquals(0, retryInvocations)

            // Then B arrives: the pending retry fires exactly once.
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(bHash, manager.currentRelay.value?.destinationHash)
            assertEquals(1, retryInvocations)
            manager.stop()
        }

    @Test
    fun `a send failure after a sync blames the relay the send used, not the last synced one`() =
        runTest {
            // Regression: reportRelayUnreachable used to key off activeSyncRelayHash, a
            // sync-specific variable that lingers from the last sync. After "sync on A, switch
            // to B, send on B fails" it would record the failure on A (the healthy relay we
            // just moved off), excluding it for 10 minutes. A *send* must blame the relay it
            // was routing through (the current relay), never the stale sync variable.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.contains(bHash) } returns true

            manager.start()
            // Start on A and run a sync that stays in the "syncing" poll branch — this sets
            // activeSyncRelayHash = A and leaves it there (the bug's precondition).
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } returns
                Result.success(PropagationState(state = 1, stateName = "syncing", progress = 0.5f, messagesReceived = 0))
            val syncJob = launch { manager.triggerSync(silent = true) }
            advanceUntilIdle()
            // The writer now fails over to B; the in-flight sync's activeSyncRelayHash is still A.
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(bHash, manager.currentRelay.value?.destinationHash)

            // A propagation SEND on B fails. It must blame B, not the stale sync relay A.
            var retryInvocations = 0
            manager.reportRelayUnreachable(
                state = PropagationState(state = 9, stateName = "no_path", progress = 0f, messagesReceived = 0),
                retryAction = { retryInvocations++ },
            )
            runCurrent()
            coVerify(exactly = 1) { preferredRepository.recordFailure(bHash, 9, "pf:no_path", any()) }
            coVerify(exactly = 0) { preferredRepository.recordFailure(aHash, 9, "pf:no_path", any()) }
            syncJob.cancel()
            manager.stop()
        }

    @Test
    fun `two failed sends before failover both re-drive when the relay changes`() =
        runTest {
            // Regression: the pending retry was a single slot, so a second failure overwrote the
            // first's retry and only the last operation was ever re-driven. Both must survive
            // until the relay changes, and each must fire exactly once.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.contains(bHash) } returns true

            manager.start()
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            val noPath = PropagationState(state = 9, stateName = "no_path", progress = 0f, messagesReceived = 0)

            var firstRetries = 0
            var secondRetries = 0
            manager.reportRelayUnreachable(state = noPath, retryAction = { firstRetries++ })
            runCurrent()
            manager.reportRelayUnreachable(state = noPath, retryAction = { secondRetries++ })
            runCurrent()
            assertEquals(0, firstRetries)
            assertEquals(0, secondRetries)

            // Writer fails over to B: BOTH queued retries fire exactly once.
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            flushRelayUntilStable()
            assertEquals(1, firstRetries)
            assertEquals(1, secondRetries)
            manager.stop()
        }

    @Test
    fun `an immediate failed sync response schedules a failover retry`() =
        runTest {
            // Regression: the initial "failed" response path recorded the relay failure but
            // never registered a retry, so with automatic retrieval off the user had to request
            // it again after the writer switched relays. It must go through the same
            // record-and-retry path as the polled failure terminal.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            coEvery { preferredRepository.contains(aHash) } returns true
            coEvery { preferredRepository.contains(bHash) } returns true

            manager.start()
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = aHash, isMyRelay = true)
            flushRelayUntilStable()
            // The backend's request returns an immediate terminal "failed" (state 8), not a
            // transient syncing state — this is the path that previously skipped the retry.
            // Count requests so the assertion below proves the retry actually re-ran the sync
            // on the new relay (not just that a failure was recorded).
            var requestCount = 0
            coEvery { rnsLxmf.requestMessagesFromPropagationNode() } answers {
                requestCount++
                Result.success(PropagationState(state = 8, stateName = "failed", progress = 0f, messagesReceived = 0))
            }

            val syncJob = launch { manager.triggerSync(silent = true) }
            advanceUntilIdle()
            coVerify(exactly = 1) { preferredRepository.recordFailure(aHash, 8, any(), any()) }
            assertEquals(1, requestCount)
            // The retry is queued now (not fired yet — the relay has not changed).
            myRelayFlow.value = TestFactories.createContactEntity(destinationHash = bHash, isMyRelay = true)
            flushRelayUntilStable()
            // The queued sync retry re-runs the request on the new relay: requestCount grows.
            assertTrue("the immediate-failed sync retry must re-run the request on the new relay", requestCount >= 2)
            syncJob.cancel()
            manager.stop()
        }

    @Test
    fun `writer - transport-incompatible node is not affected by an unrelated unreachable hash`() =
        runTest {
            // The unreachable hash is not even in the list; resolution is unchanged.
            val wifiHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(wifiHash, "WIFI_ONLY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            // A ghost hash in the unreachable set does not match the wifi node.
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } returns false

            manager.start()
            flushRelayUntilStable()

            assertEquals(wifiHash, myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - non-empty list with no transport match and no ANY falls back to legacy nearest`() =
        runTest {
            // Only a wifi-only node, but we are on cellular -> nothing applies, no ANY.
            preferredListFlow.value = listOf(preferredNode("aa11", "WIFI_ONLY"))
            transportFlow.value = CurrentTransport.CELLULAR
            coEvery { preferredRepository.count() } returns 1
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()

            // The active relay converges to the legacy nearest node, not the non-matching preferred one.
            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            // The non-matching preferred node was NOT selected.
            coVerify(exactly = 0) { contactRepository.commitPreferredRelay("local", any(), "aa11", any(), any()) }
            manager.stop()
        }

    @Test
    fun `enableAutoSelect in ordered mode does not bypass the policy writer with nearest`() =
        runTest {
            // Non-empty enabled preferred list = ordered mode. The policy writer already
            // owns the active relay, so enabling auto-select must NOT run selectBestRelay()
            // (nearest-by-hops) — that would replace the transport-specific preferred node
            // with an unrelated relay. The legacy scan is stubbed so a regression that calls
            // it would be detectable (it is not expected to be called).
            val wifiOnlyHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(wifiOnlyHash, "WIFI_ONLY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            val legacyAnnounce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(legacyAnnounce))

            manager.enableAutoSelect()
            runCurrent()

            // The legacy nearest scan was NOT used in ordered mode.
            coVerify(exactly = 0) { announceRepository.getAnnouncesByTypes(any()) }
            // And therefore the nearest relay was NOT selected (the manager was never
            // started, so the only thing that could have set a relay is the forbidden
            // selectBestRelay() path — asserting the relay is still unset proves it didn't).
            assertNull(
                "ordered-mode enableAutoSelect must not auto-select the nearest relay",
                myRelayFlow.value?.destinationHash,
            )
            // Auto-select is restored and the manual pick cleared.
            coVerify(exactly = 1) { settingsRepository.saveAutoSelectPropagationNode(true) }
            coVerify(exactly = 1) { settingsRepository.saveManualPropagationNode(null) }
        }

    @Test
    fun `writer - non-empty to empty list transition re-resolves to legacy nearest`() =
        runTest {
            // Hex-valid preferred hash (the relay observer hex-decodes the active relay).
            val preferredHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(preferredHash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true

            // Legacy nearest candidate present throughout.
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()
            // Ordered mode: the preferred node is active.
            assertEquals(preferredHash, myRelayFlow.value?.destinationHash)

            // Remove the last preferred node -> the list becomes empty mid-run. Without the
            // non-empty->empty transition handling, the removed node would stay active
            // (startup one-shot already ran; periodic auto-select only fires when null).
            preferredListFlow.value = emptyList()
            flushRelayUntilStable()

            // The relay re-resolved to the legacy nearest node, not the removed one.
            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            assertNotEquals(preferredHash, myRelayFlow.value?.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - emptying list clears ineligible FromList relay when no eligible replacement exists`() =
        runTest {
            val preferredHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(preferredHash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            coEvery { announceRepository.getAnnounce(preferredHash) } returns
                TestFactories.createAnnounce(
                    destinationHash = preferredHash,
                    appData = TestFactories.createPropagationNodeAppData(legacyFlag = true),
                )
            val ineligibleCandidate =
                TestFactories.createAnnounce(
                    destinationHash = testDestHash2,
                    appData = TestFactories.createPropagationNodeAppData(legacyFlag = true),
                )
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(ineligibleCandidate))

            manager.start()
            flushRelayUntilStable()
            assertEquals(preferredHash, myRelayFlow.value?.destinationHash)

            // Remove the last preferred node; no eligible legacy replacement exists.
            preferredListFlow.value = emptyList()
            drainReadyTasks()

            // The removed FromList relay is cleared rather than left active.
            assertNull(myRelayFlow.value)
            coVerify(exactly = 0) { contactRepository.commitPreferredRelay("local", any(), testDestHash2, any(), any()) }
            coVerify(exactly = 1) { contactRepository.clearAutomaticRelay("local", any()) }
            manager.stop()
        }

    @Test
    fun `writer - emptying list preserves manual relay when auto-select is disabled`() =
        runTest {
            var autoSelect = true
            coEvery { settingsRepository.getAutoSelectPropagationNode() } answers { autoSelect }
            coEvery { settingsRepository.saveAutoSelectPropagationNode(any()) } answers {
                autoSelect = firstArg<Boolean>()
            }
            val preferredHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(preferredHash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            assertEquals(preferredHash, myRelayFlow.value?.destinationHash)

            // User manually selects relay B while preferred node A remains listed.
            manager.setManualRelay(testDestHash3)
            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            assertTrue("manual relay disables auto-select", !autoSelect)

            // Remove the last preferred node: legacy auto-selection is off, so B must survive.
            preferredListFlow.value = emptyList()
            drainReadyTasks()

            assertEquals(testDestHash3, myRelayFlow.value?.destinationHash)
            coVerify(exactly = 0) { contactRepository.clearAutomaticRelay("local", any()) }
            manager.stop()
        }

    // ========== Decision takes effect: the LXMF router receives the new node ==========
    //
    // The writer tests above assert only that `isMyRelay` (and therefore `currentRelay`)
    // converges. That is the database half of the decision. The half that actually routes
    // traffic is the tail of the pipeline — `currentRelay` -> observeRelayChanges ->
    // `rnsLxmf.setOutboundPropagationNode(...)` — so the tests below assert the *end of the
    // chain*: the router is told about the newly resolved destination, exactly once per real
    // change, and never re-told for an emission that resolves back to the same hash.

    /** Hex-decode a relay hash the way the manager does, for exact-bytes assertions. */
    private fun relayBytes(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Verify the LXMF layer was told to route propagation through [hex] exactly [exactly] times. */
    private fun coVerifyPushed(hex: String, exactly: Int = 1) {
        coVerify(exactly = exactly) {
            rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(hex)) })
        }
    }

    /**
     * Drain the ready task queue without advancing virtual time so the relay-observer chain
     * (`currentRelay` -> observeRelayChanges -> setOutboundPropagationNode) finishes after a
     * writer decision. [flushRelayUntilStable] stops once the relay value is stable, i.e. before
     * the downstream push has necessarily run.
     */
    private fun TestScope.drainReadyTasks(rounds: Int = 20) {
        repeat(rounds) { runCurrent() }
    }

    @Test
    fun `writer - pushes the resolved preferred node to the LXMF layer`() =
        runTest {
            val hash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(hash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(hash, myRelayFlow.value?.destinationHash)
            // The router got the destination as the 8 decoded bytes, not the hex string.
            coVerifyPushed(hash)
            // The write happened once: a repeated emission of the same pair must not re-drive
            // the writer into re-setting the same relay.
            coVerify(exactly = 1) { contactRepository.commitPreferredRelay("local", any(), hash, any(), any()) }
            manager.stop()
        }

    @Test
    fun `writer - transport flip pushes the newly resolved node and only that`() =
        runTest {
            val wifiHash = "a1b2c3d4e5f6a7b8"
            val anyHash = "f6e5d4c3b2a10987"
            preferredListFlow.value =
                listOf(
                    preferredNode(wifiHash, "WIFI_ONLY"),
                    preferredNode(anyHash, "ANY"),
                )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(wifiHash)

            // Ashore: the wifi-only node stops matching and the ANY node takes over.
            transportFlow.value = CurrentTransport.CELLULAR
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(anyHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(anyHash)
            // Exactly two non-null destinations over the whole run — one per resolved node.
            coVerify(exactly = 2) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

    @Test
    fun `writer - a transport blip resolving to the same node does not re-push the destination`() =
        runTest {
            // The `ANY`-matches-NONE deviation exists so a brief network blip cannot flap the
            // router's destination. This asserts the consequence at the LXMF seam: with the hash
            // unchanged, a re-emitted RelayInfo must not reach setOutboundPropagationNode again.
            // The auto-select toggle is used as the emitter because it changes RelayInfo
            // (isAutoSelected) while keeping the destination hash — exactly the shape of an
            // announce refresh, whose hops/lastSeen also change under a stable hash.
            val hash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(hash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(hash)

            // wifi -> NONE (blip): the same node still resolves, so nothing is re-pushed.
            transportFlow.value = CurrentTransport.NONE
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(hash)

            // A re-emission of the relay with the same hash but different metadata must be
            // swallowed by the hash-level dedupe.
            autoSelectFlow.value = false
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(hash)

            autoSelectFlow.value = true
            transportFlow.value = CurrentTransport.CELLULAR
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(hash, myRelayFlow.value?.destinationHash)
            // Still a single destination push: neither the blip nor the re-emission flapped it.
            coVerifyPushed(hash)
            coVerify(exactly = 1) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

    @Test
    fun `writer - editing a node's restriction re-resolves and pushes the new node`() =
        runTest {
            val wifiOnlyHash = "a1b2c3d4e5f6a7b8"
            val anyHash = "f6e5d4c3b2a10987"
            preferredListFlow.value =
                listOf(
                    preferredNode(wifiOnlyHash, "WIFI_ONLY"),
                    preferredNode(anyHash, "ANY"),
                )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(wifiOnlyHash)

            // The user re-points the top row's chip at cellular. The DB write re-emits the
            // enabled list, which is one of the writer's triggers.
            preferredListFlow.value =
                listOf(
                    preferredNode(wifiOnlyHash, "CELLULAR_ONLY"),
                    preferredNode(anyHash, "ANY"),
                )
            flushRelayUntilStable()
            drainReadyTasks()

            // On wifi the re-pointed node no longer matches, so ANY takes over — and the router
            // is told about it.
            assertEquals(anyHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(anyHash)
            manager.stop()
        }

    @Test
    fun `writer - reordering the list re-resolves and pushes the new top node`() =
        runTest {
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            preferredListFlow.value =
                listOf(
                    preferredNode(aHash, "ANY").copy(priority = 0),
                    preferredNode(bHash, "ANY").copy(priority = 1),
                )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(aHash)

            // Drag-end commits the new order as a single Room transaction; the writer observes
            // the new priority order and must re-resolve to the newly-topmost node.
            preferredListFlow.value =
                listOf(
                    preferredNode(bHash, "ANY").copy(priority = 0),
                    preferredNode(aHash, "ANY").copy(priority = 1),
                )
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(bHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(bHash)
            coVerify(exactly = 2) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

    @Test
    fun `writer - failover pushes the replacement relay and never the unreachable one`() =
        runTest {
            val downHash = "a1b2c3d4e5f6a7b8"
            val nextHash = "f6e5d4c3b2a10987"
            preferredListFlow.value =
                listOf(
                    preferredNode(downHash, "ANY").copy(priority = 0, lastFailureAt = 42L),
                    preferredNode(nextHash, "ANY").copy(priority = 1),
                )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
                firstArg<PreferredPropagationNodeEntity>().destinationHash == downHash
            }

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(nextHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(nextHash)
            // The down relay is never handed to the router, and the router is told about exactly
            // one destination — the failover is invisible to LXMF.
            coVerifyPushed(downHash, exactly = 0)
            coVerify(exactly = 1) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

    @Test
    fun `writer - emptying the list pushes the legacy nearest destination`() =
        runTest {
            // The non-empty -> empty handoff changes who owns `isMyRelay`; this asserts the other
            // half — the newly chosen legacy relay actually reaches the router.
            val preferredHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(preferredHash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE")
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            coVerifyPushed(preferredHash)

            // The user removes the last preferred node.
            preferredListFlow.value = emptyList()
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(announce.destinationHash)
            manager.stop()
        }

    @Test
    fun `writer - all-preferred-unreachable pushes the legacy nearest destination`() =
        runTest {
            // Tier 3 (list exhausted) must reach the router just like an in-list pick.
            val downHash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(downHash, "ANY").copy(lastFailureAt = 42L))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } returns true
            val announce = TestFactories.createAnnounce(nodeType = "PROPAGATION_NODE", hops = 1)
            every { announceRepository.getAnnouncesByTypes(listOf("PROPAGATION_NODE")) } returns
                flowOf(listOf(announce))

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(announce.destinationHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(announce.destinationHash)
            // The unreachable preferred node is never handed to the router.
            coVerifyPushed(downHash, exactly = 0)
            manager.stop()
        }

    @Test
    fun `writer - cooldown recovery re-pushes the recovered relay`() =
        runTest {
            // Same trigger as the writer cooldown test (a recheck token bump, no DB write), but
            // asserted at the LXMF seam: the recovered higher-priority relay must be pushed, not
            // just stored.
            val aHash = "a1b2c3d4e5f6a7b8"
            val bHash = "f6e5d4c3b2a10987"
            val aFailedAt = 1_000_000L
            clock.advance(aFailedAt)
            preferredListFlow.value =
                listOf(
                    preferredNode(aHash, "ANY").copy(priority = 0, lastFailureAt = aFailedAt),
                    preferredNode(bHash, "ANY").copy(priority = 1),
                )
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 2
            coEvery { contactRepository.hasContact(any()) } returns true
            every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
                val node = firstArg<PreferredPropagationNodeEntity>()
                val now = secondArg<Long>()
                node.destinationHash == aHash && (now - node.lastFailureAt!!) in 0..600_000L
            }

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()
            assertEquals(bHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(bHash)

            // A's cooldown elapses: the scheduled recheck re-evaluates and re-selects A.
            advanceTimeBy(aFailedAt + 600_001L)
            flushRelayUntilStable()
            drainReadyTasks()

            assertEquals(aHash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(aHash)
            coVerify(exactly = 2) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

    // ========== Decision takes effect: contact creation before the push ==========
    //
    // A preferred node added by hash may have no contact yet. applyPreferredRelay creates one
    // so the active relay is always backed by a contact; if that creation fails the decision is
    // abandoned rather than half-applied (a relay pointing at a non-existent contact would
    // leave the router routed at a destination the app cannot represent). None of the writer
    // tests above check the source of the public key.

    @Test
    fun `writer - creates the contact from the announce before pushing the preferred relay`() =
        runTest {
            val hash = "a1b2c3d4e5f6a7b8"
            val announce = TestFactories.createAnnounce(destinationHash = hash, peerName = "Boat relay")
            preferredListFlow.value = listOf(preferredNode(hash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns announce

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            val keySlot = slot<ByteArray>()
            coVerify { contactRepository.commitPreferredRelay("local", null, hash, capture(keySlot), any()) }
            assertTrue("contact created with the announce's public key", keySlot.captured.contentEquals(announce.publicKey))
            coVerifyPushed(hash)
            // The atomic relay write must precede the router update.
            coVerifyOrder {
                contactRepository.commitPreferredRelay("local", null, hash, any(), any())
                rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(hash)) })
            }
            manager.stop()
        }

    @Test
    fun `writer - creates the contact from the stored public key when no announce exists`() =
        runTest {
            // The announce expired but the list row denormalized the key at add time. The relay
            // must still be usable (contact created from the stored key) — otherwise a hash-only
            // node added earlier silently stops being selectable.
            val hash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(hash, "ANY").copy(publicKey = "0102a0"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns null
            coEvery { preferredRepository.findByHash(hash) } returns
                preferredNode(hash, "ANY").copy(publicKey = "0102a0")

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            val keySlot = slot<ByteArray>()
            coVerify { contactRepository.commitPreferredRelay("local", null, hash, capture(keySlot), any()) }
            assertTrue(
                "contact created with the denormalized key",
                keySlot.captured.contentEquals(byteArrayOf(0x01, 0x02, 0xA0.toByte())),
            )
            coVerifyPushed(hash)
            coVerifyOrder {
                contactRepository.commitPreferredRelay("local", null, hash, any(), any())
                rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(hash)) })
            }
            manager.stop()
        }

    @Test
    fun `writer - creates a pending contact when there is no announce and no stored key`() =
        runTest {
            val hash = "a1b2c3d4e5f6a7b8"
            preferredListFlow.value = listOf(preferredNode(hash, "ANY").copy(displayName = "by hash"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns null
            coEvery { preferredRepository.findByHash(hash) } returns
                preferredNode(hash, "ANY").copy(displayName = "by hash")

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            coVerify { contactRepository.commitPreferredRelay("local", null, hash, null, "by hash") }
            // The hash-only node still becomes the active relay (unlike the creation-failure
            // case below), so the router is routed through it despite having no announce.
            assertEquals(hash, myRelayFlow.value?.destinationHash)
            coVerifyPushed(hash)
            coVerifyOrder {
                contactRepository.commitPreferredRelay("local", null, hash, any(), any())
                rnsLxmf.setOutboundPropagationNode(match { it != null && it.contentEquals(relayBytes(hash)) })
            }
            manager.stop()
        }

    @Test
    fun `writer - does not set or push a relay whose contact could not be created`() =
        runTest {
            val hash = "a1b2c3d4e5f6a7b8"
            val announce = TestFactories.createAnnounce(destinationHash = hash)
            preferredListFlow.value = listOf(preferredNode(hash, "ANY"))
            transportFlow.value = CurrentTransport.WIFI_LIKE
            coEvery { preferredRepository.count() } returns 1
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns announce
            coEvery { contactRepository.commitPreferredRelay(any(), any(), any(), any(), any()) } returns false

            manager.start()
            flushRelayUntilStable()
            drainReadyTasks()

            // Nothing is half-applied: no relay is marked active and the router is not pointed
            // at a destination the app cannot back with a contact.
            assertNull(myRelayFlow.value)
            coVerify(exactly = 0) { contactRepository.setAsMyRelay(any(), any()) }
            coVerify(exactly = 0) { rnsLxmf.setOutboundPropagationNode(match { it != null }) }
            manager.stop()
        }

        // ========== Manual-pick reroute (Ticket 06) ==========

        @Test
        fun `addPreferredRelay with a non-empty list adds and promotes the picked relay (no raw bypass)`() = runTest {
            val hash = testDestHash2
            // Non-empty preferred list -> ordered mode.
            coEvery { preferredRepository.count() } returns 1
            // Contact already exists -> no contact creation; findByHash(any()) -> null (from @Before).
            coEvery { contactRepository.hasContact(hash) } returns true
            val addedHash = slot<String>()
            val addedRestriction = slot<String>()
            val promotedHash = slot<String>()
            coEvery {
                preferredRepository.add(
                    destinationHash = capture(addedHash),
                    networkRestriction = capture(addedRestriction),
                    displayName = any(),
                    publicKey = any(),
                )
            } just Runs
            coEvery { preferredRepository.promoteToTop(capture(promotedHash)) } just Runs

            manager.addPreferredRelay(hash, "boat")

            // Added to the preferred list with ANY restriction and the nickname preserved.
            assertEquals(hash, addedHash.captured)
            assertEquals(NetworkRestriction.ANY.name, addedRestriction.captured)
            // Promoted above existing priority rows so the writer resolves it as active.
            assertEquals(hash, promotedHash.captured)
            coVerify(exactly = 1) {
                preferredRepository.add(
                    destinationHash = hash,
                    networkRestriction = NetworkRestriction.ANY.name,
                    displayName = "boat",
                    publicKey = any(),
                )
            }
            // Not a raw bypass: the relay was NOT set directly via setAsMyRelay (the
            // policy writer owns the active relay in ordered mode).
            coVerify(exactly = 0) { contactRepository.setAsMyRelay(hash, clearOther = true) }
        }

        @Test
        fun `addPreferredRelay in ordered mode makes the picked relay active when the priority list already has a relay`() =
            runTest {
                val activeHash = testDestHash
                val pickedHash = testDestHash2
                // Ordered mode: the priority list already owns an active relay above the pick.
                preferredListFlow.value = listOf(preferredNode(activeHash, NetworkRestriction.ANY.name))
                transportFlow.value = CurrentTransport.WIFI_LIKE
                coEvery { preferredRepository.count() } returns 1
                coEvery { contactRepository.hasContact(any()) } returns true
                coEvery {
                    preferredRepository.add(
                        destinationHash = any(),
                        networkRestriction = NetworkRestriction.ANY.name,
                        displayName = any(),
                        publicKey = any(),
                    )
                } answers {
                    val hash = firstArg<String>()
                    if (preferredListFlow.value.none { it.destinationHash == hash }) {
                        preferredListFlow.value =
                            preferredListFlow.value +
                            preferredNode(hash, NetworkRestriction.ANY.name).copy(priority = preferredListFlow.value.size)
                    }
                }
                coEvery { preferredRepository.promoteToTop(any()) } answers {
                    val hash = firstArg<String>()
                    val nodes = preferredListFlow.value
                    val order = listOf(hash) + nodes.map { it.destinationHash }.filter { it != hash }
                    preferredListFlow.value =
                        order.mapIndexed { index, dest ->
                            nodes.firstOrNull { it.destinationHash == dest }?.copy(priority = index)
                                ?: preferredNode(dest, NetworkRestriction.ANY.name).copy(priority = index)
                        }
                }

                manager.start()
                flushRelayUntilStable()
                assertEquals(activeHash, myRelayFlow.value?.destinationHash)

                manager.addPreferredRelay(pickedHash, null)
                flushRelayUntilStable()

                assertEquals(
                    "Set as My Relay must make the picked relay active",
                    pickedHash,
                    myRelayFlow.value?.destinationHash,
                )
                manager.stop()
            }

        @Test
        fun `addPreferredRelay in ordered mode makes a saved relay with an incompatible restriction active`() =
            runTest {
                val activeHash = testDestHash
                val pickedHash = testDestHash2
                val savedPicked =
                    preferredNode(pickedHash, NetworkRestriction.WIFI_ONLY.name).copy(priority = 1)
                preferredListFlow.value =
                    listOf(preferredNode(activeHash, NetworkRestriction.ANY.name), savedPicked)
                // WIFI_ONLY saved relay picked while on cellular: the policy writer would
                // skip it unless the explicit pick resets the saved restriction.
                transportFlow.value = CurrentTransport.CELLULAR
                coEvery { preferredRepository.count() } returns 2
                coEvery { contactRepository.hasContact(any()) } returns true
                coEvery { preferredRepository.findByHash(pickedHash) } returns savedPicked
                coEvery { preferredRepository.add(any(), any(), any(), any()) } just Runs
                val changedHash = slot<String>()
                val changedRestriction = slot<String>()
                coEvery {
                    preferredRepository.setRestriction(capture(changedHash), capture(changedRestriction))
                } answers {
                    val hash = firstArg<String>()
                    val restriction = secondArg<String>()
                    preferredListFlow.value =
                        preferredListFlow.value.map {
                            if (it.destinationHash == hash) {
                                it.copy(networkRestriction = restriction)
                            } else {
                                it
                            }
                        }
                }
                coEvery { preferredRepository.promoteToTop(any()) } answers {
                    val hash = firstArg<String>()
                    val nodes = preferredListFlow.value
                    val order = listOf(hash) + nodes.map { it.destinationHash }.filter { it != hash }
                    preferredListFlow.value =
                        order.mapIndexed { index, dest ->
                            nodes.first { it.destinationHash == dest }.copy(priority = index)
                        }
                }

                manager.start()
                flushRelayUntilStable()
                assertEquals(activeHash, myRelayFlow.value?.destinationHash)

                manager.addPreferredRelay(pickedHash, null)
                flushRelayUntilStable()

                assertEquals(pickedHash, changedHash.captured)
                assertEquals(NetworkRestriction.ANY.name, changedRestriction.captured)
                assertEquals(
                    "Set as My Relay must activate a saved relay whose restriction was incompatible",
                    pickedHash,
                    myRelayFlow.value?.destinationHash,
                )
                manager.stop()
            }

        @Test
        fun `addPreferredRelay in ordered mode clears a picked relay cooldown and activates it immediately`() =
            runTest {
                val activeHash = testDestHash
                val pickedHash = testDestHash2
                val failedPicked =
                    preferredNode(pickedHash, NetworkRestriction.ANY.name).copy(
                        priority = 1,
                        lastFailureCode = 42,
                        lastFailureExplanation = "No path to relay",
                        lastFailureAt = clock.millis(),
                    )
                preferredListFlow.value =
                    listOf(preferredNode(activeHash, NetworkRestriction.ANY.name), failedPicked)
                transportFlow.value = CurrentTransport.WIFI_LIKE
                coEvery { preferredRepository.count() } returns 2
                coEvery { contactRepository.hasContact(any()) } returns true
                coEvery { preferredRepository.add(any(), any(), any(), any()) } just Runs
                coEvery { preferredRepository.promoteToTop(any()) } answers {
                    val hash = firstArg<String>()
                    val nodes = preferredListFlow.value
                    val order = listOf(hash) + nodes.map { it.destinationHash }.filter { it != hash }
                    preferredListFlow.value =
                        order.mapIndexed { index, dest ->
                            nodes.first { it.destinationHash == dest }.copy(priority = index)
                        }
                }
                every { preferredRepository.isCurrentlyUnreachable(any(), any(), any()) } answers {
                    val node = firstArg<PreferredPropagationNodeEntity>()
                    node.lastFailureAt != null
                }
                coEvery { preferredRepository.clearFailure(pickedHash) } answers {
                    preferredListFlow.value =
                        preferredListFlow.value.map {
                            if (it.destinationHash == pickedHash) {
                                it.copy(
                                    lastFailureCode = null,
                                    lastFailureExplanation = null,
                                    lastFailureAt = null,
                                )
                            } else {
                                it
                            }
                        }
                }

                manager.start()
                flushRelayUntilStable()
                assertEquals(
                    "Initial writer should fail over to the active relay while the other is in cooldown",
                    activeHash,
                    myRelayFlow.value?.destinationHash,
                )

                manager.addPreferredRelay(pickedHash, null)
                flushRelayUntilStable()

                coVerify(exactly = 1) { preferredRepository.clearFailure(pickedHash) }
                assertEquals(
                    "Set as My Relay must clear the picked relay's cooldown and activate it immediately",
                    pickedHash,
                    myRelayFlow.value?.destinationHash,
                )
                manager.stop()
            }

        @Test
        fun `addPreferredRelay with an empty list uses the legacy direct-set path`() = runTest {
            val hash = testDestHash2
            // Empty preferred list -> legacy mode.
            coEvery { preferredRepository.count() } returns 0
            // No contact, no announce -> addPendingContact path; setAsMyRelay is the @Before stub.
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns null
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)

            manager.addPreferredRelay(hash, null)

            // Legacy path: the relay was set directly (myRelayFlow updated by the @Before stub).
            assertEquals(hash, myRelayFlow.value?.destinationHash)
            // NOT appended to the (empty) preferred list.
            coVerify(exactly = 0) { preferredRepository.add(any(), any(), any(), any()) }
        }

        @Test
        fun `addToPriorityList with an empty list still adds a row (no legacy bypass)`() = runTest {
            val hash = testDestHash2
            // Empty preferred list (legacy mode) — the case the new "Add to priority list"
            // action must handle by ALWAYS creating a row (the old addPreferredRelay
            // short-circuited to setManualRelay here and never added one).
            coEvery { preferredRepository.contains(hash) } returns false
            coEvery { preferredRepository.count() } returns 0
            coEvery { contactRepository.hasContact(hash) } returns false
            coEvery { announceRepository.getAnnounce(hash) } returns null
            coEvery { contactRepository.addPendingContact(any(), any()) } returns
                Result.success(network.columba.app.data.repository.ContactRepository.AddPendingResult.AddedAsPending)
            val addedHash = slot<String>()
            val addedRestriction = slot<String>()
            coEvery {
                preferredRepository.add(
                    destinationHash = capture(addedHash),
                    networkRestriction = capture(addedRestriction),
                    displayName = any(),
                    publicKey = any(),
                )
            } just Runs

            manager.addToPriorityList(hash, null)

            // A row was added to the (empty) preferred list with the ANY restriction.
            assertEquals(hash, addedHash.captured)
            assertEquals(NetworkRestriction.ANY.name, addedRestriction.captured)
            // No raw bypass: the relay was NOT set directly via setAsMyRelay.
            coVerify(exactly = 0) { contactRepository.setAsMyRelay(hash, clearOther = true) }
        }

        @Test
        fun `addToPriorityList is a no-op when the node is already listed`() = runTest {
            val hash = testDestHash2
            coEvery { preferredRepository.contains(hash) } returns true

            manager.addToPriorityList(hash, null)

            // Already present -> no add, no contact lookup, and the (null) relay state is
            // left untouched.
            assertNull(myRelayFlow.value)
            coVerify(exactly = 0) { preferredRepository.add(any(), any(), any(), any()) }
            coVerify(exactly = 0) { contactRepository.hasContact(any()) }
        }

}

/**
 * A [Clock] whose "now" tracks a coroutine-test [TestCoroutineScheduler]. The manager is built
 * with this so that, inside `runTest`, `nowMs()` reflects exactly the virtual time the test has
 * advanced. This keeps the manager's failure-age computation and the recheck `delay` on the same
 * clock: a single `scheduler.advanceTimeBy(ms)` both ages out a recorded failure AND fires the
 * pending recheck, without ever using `advanceUntilIdle` (which OOMs the periodic-sync loop).
 *
 * `startAtMillis` is epoch 0 so test failure timestamps (small longs) are already in the future
 * of the clock's start and age forward cleanly.
 */
@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler is a test-only experimental API.
private class MutableTestClock(startAtMillis: Long = 0L) : Clock() {
    var scheduler: TestCoroutineScheduler? = null
    private var offsetMillis: Long = startAtMillis

    fun advance(ms: Long) {
        offsetMillis += ms
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant {
        val s = scheduler
        return if (s != null) {
            Instant.ofEpochMilli(offsetMillis + s.currentTime)
        } else {
            Instant.ofEpochMilli(offsetMillis)
        }
    }
}
