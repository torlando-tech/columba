package network.columba.app.viewmodel

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import io.mockk.every
import io.mockk.mockk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.data.repository.CallHistoryRepository
import network.columba.app.repository.AutomaticRelayHealth
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.service.PropagationNodeManager
import network.columba.app.service.RelayInfo
import network.columba.app.service.RelayLoadState
import network.columba.app.service.SyncAttempt
import network.columba.app.service.SyncAttemptUpdate
import network.columba.app.service.SyncProgress
import network.columba.app.service.SyncResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkStatusViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val dispatcher = StandardTestDispatcher()
    private val now = 1_000_000L
    private val clock = Clock.fixed(Instant.ofEpochMilli(now), ZoneOffset.UTC)
    private val settingsRepository = mockk<SettingsRepository>()
    private val propagationNodeManager = mockk<PropagationNodeManager>()
    private val rnsCore = mockk<RnsCore>()
    private val callHistoryRepository = mockk<CallHistoryRepository>()
    private val identity = MutableStateFlow<String?>("identity-a")
    private val relayState =
        MutableStateFlow<RelayLoadState>(
            RelayLoadState.Loaded(relay(), ownerIdentityHash = "identity-a"),
        )
    private val effectivePreferredRelayHashes = MutableStateFlow(emptySet<String>())
    private val autoSelectEnabled = MutableStateFlow(true)
    private val autoRetrieveEnabled = MutableStateFlow(true)
    private val retrievalIntervalSeconds = MutableStateFlow(3600)
    private val nextScheduledRetrievalAtMs = MutableStateFlow<Long?>(null)
    private val syncProgress = MutableStateFlow<SyncProgress>(SyncProgress.Idle)
    private val networkStatus = MutableStateFlow<NetworkStatus>(NetworkStatus.READY)
    private val history = MutableStateFlow<Map<String, AutomaticRelayHealth>>(emptyMap())
    private val syncAttemptUpdates = MutableStateFlow<SyncAttemptUpdate?>(null)

    @Before
    fun setup() {
        Dispatchers.setMain(dispatcher)
        every { callHistoryRepository.observeActiveIdentityHash() } returns identity
        every { propagationNodeManager.currentRelayState } returns relayState
        every { propagationNodeManager.effectivePreferredRelayHashes } returns effectivePreferredRelayHashes
        every { propagationNodeManager.nextScheduledRetrievalAtMs } returns nextScheduledRetrievalAtMs
        every { propagationNodeManager.syncProgress } returns syncProgress
        every { propagationNodeManager.syncAttemptUpdates } returns syncAttemptUpdates
        every { rnsCore.networkStatus } returns networkStatus
        every { settingsRepository.autoSelectPropagationNodeFlow } returns autoSelectEnabled
        every { settingsRepository.autoRetrieveEnabledFlow } returns autoRetrieveEnabled
        every { settingsRepository.retrievalIntervalSecondsFlow } returns retrievalIntervalSeconds
        every { settingsRepository.automaticRelayHistoryFlow(any()) } returns history
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun emitUpdate(update: SyncAttemptUpdate) {
        syncAttemptUpdates.value = update
    }

    private fun viewModel() =
        NetworkStatusViewModel(
            settingsRepository = settingsRepository,
            propagationNodeManager = propagationNodeManager,
            rnsCore = rnsCore,
            callHistoryRepository = callHistoryRepository,
            timeProvider = clock,
        )

    private fun relay(
        hash: String = "relay-a",
        name: String = "Relay A",
        automatic: Boolean = true,
    ) = RelayInfo(
        destinationHash = hash,
        displayName = name,
        hops = 1,
        isAutoSelected = automatic,
        lastSeenTimestamp = 0L,
    )

    private fun health(
        reason: String,
        identity: String = "identity-a",
        relay: String = "relay-a",
        attempted: Long = now - 1_000L,
        succeeded: Long? = null,
        failures: Int = 1,
        retryAt: Long = now - 1L,
    ) = AutomaticRelayHealth(
        identity = identity,
        relay = relay,
        attempted = attempted,
        succeeded = succeeded,
        failures = failures,
        reason = reason,
        retryAt = retryAt,
    )

    @Test
    fun `first attempt is unknown without current relay health`() = runTest {
        val state = viewModel().state.first { it.relayName == "Relay A" }

        assertEquals(NetworkReadiness.READY, state.readiness)
        assertEquals(RelaySelection.AUTOMATIC, state.relaySelection)
        assertEquals(OfflineMessagesStatus.UNKNOWN, state.status)
        assertEquals(RelayFailure.NONE, state.failure)
        assertNull(state.lastAttemptAtMs)
        assertNull(state.lastConfirmedAtMs)
        assertNull(state.nextCheckAtMs)
    }

    @Test
    fun `complete empty check is success from health evidence`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )

        val state = viewModel().state.first { it.status == OfflineMessagesStatus.SUCCESS }

        assertEquals(now - 1_000L, state.lastAttemptAtMs)
        assertEquals(now - 500L, state.lastConfirmedAtMs)
        assertEquals(RelayFailure.NONE, state.failure)
        assertFalse(state.coolingDown)
    }

    @Test
    fun `timeout is a failure when no finite retry is pending`() = runTest {
        history.value = mapOf("relay-a" to health(reason = "timeout"))

        val state = viewModel().state.first { it.status == OfflineMessagesStatus.FAILURE }

        assertEquals(RelayFailure.TIMEOUT, state.failure)
        assertEquals(now - 1_000L, state.lastAttemptAtMs)
        assertNull(state.nextCheckAtMs)
        assertFalse(state.coolingDown)
    }

    @Test
    fun `no relay distinguishes waiting and no candidate`() = runTest {
        relayState.value = RelayLoadState.Loaded(null)
        autoSelectEnabled.value = false
        val model = viewModel()

        val noCandidate = model.state.first { it.relaySelection == RelaySelection.NONE }
        assertEquals(OfflineMessagesStatus.NO_CANDIDATE, noCandidate.status)

        autoSelectEnabled.value = true
        val waiting = model.state.first { it.relaySelection == RelaySelection.WAITING_FOR_CANDIDATE }
        assertEquals(OfflineMessagesStatus.WAITING_FOR_CANDIDATE, waiting.status)
    }

    @Test
    fun `finite future retry is cooldown without an invented next check`() = runTest {
        val retryAt = now + 60_000L
        history.value = mapOf("relay-a" to health(reason = "no_path", retryAt = retryAt))

        val state = viewModel().state.first { it.status == OfflineMessagesStatus.COOLDOWN }

        assertEquals(RelayFailure.NO_PATH, state.failure)
        assertNull(state.nextCheckAtMs)
        assertEquals(true, state.coolingDown)
    }

    @Test
    fun `scheduler deadline is projected only while automatic retrieval is enabled`() = runTest {
        val nextCheck = now + 120_000L
        nextScheduledRetrievalAtMs.value = nextCheck
        val model = viewModel()

        val scheduled = model.state.first { it.nextCheckAtMs == nextCheck }
        assertEquals(nextCheck, scheduled.nextCheckAtMs)

        autoRetrieveEnabled.value = false
        val disabled = model.state.first { it.autoRetrieveEnabled == false }
        assertNull(disabled.nextCheckAtMs)
    }

    @Test
    fun `manual failure is projected without health evidence`() = runTest {
        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(1L, "identity-a", "relay-a", manual = true),
                progress = SyncProgress.Idle,
                result = SyncResult.Error(UiMessage.Raw("denied"), 0xf4),
            ),
        )

        val state = viewModel().state.first { it.failure == RelayFailure.ACCESS_DENIED }

        assertEquals(OfflineMessagesStatus.FAILURE, state.status)
        assertNull(state.lastAttemptAtMs)
        assertNull(state.nextCheckAtMs)
    }

    @Test
    fun `disabled automatic retrieval is explicit`() = runTest {
        autoRetrieveEnabled.value = false

        val state = viewModel().state.first { it.autoRetrieveEnabled == false }

        assertEquals(OfflineMessagesStatus.DISABLED, state.status)
    }

    @Test
    fun `relay switch clears previous relay health immediately`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )
        val model = viewModel()
        model.state.first { it.status == OfflineMessagesStatus.SUCCESS }

        relayState.value =
            RelayLoadState.Loaded(relay(hash = "relay-b", name = "Relay B"), ownerIdentityHash = "identity-a")

        val switched = model.state.first { it.relayName == "Relay B" && it.lastAttemptAtMs == null }
        assertEquals(OfflineMessagesStatus.UNKNOWN, switched.status)
        assertEquals(RelayFailure.NONE, switched.failure)
        assertNull(switched.lastConfirmedAtMs)
        assertNull(switched.nextCheckAtMs)
    }

    @Test
    fun `active manual check suppresses stale cooldown evidence`() = runTest {
        val retryAt = now + 60_000L
        history.value = mapOf("relay-a" to health(reason = "no_path", retryAt = retryAt))
        val model = viewModel()
        model.state.first { it.status == OfflineMessagesStatus.COOLDOWN }

        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(2L, "identity-a", "relay-a", manual = true),
                progress = SyncProgress.InProgress("request_sent", 0.5f),
            ),
        )
        advanceUntilIdle()

        val checking = model.state.value
        assertEquals(OfflineMessagesStatus.CHECKING, checking.status)
        assertFalse(checking.coolingDown)
        assertNull(checking.nextCheckAtMs)
    }

    @Test
    fun `relay metadata change preserves an active attempt`() = runTest {
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }
        val attempt = SyncAttempt(4L, "identity-a", "relay-a", manual = true)
        emitUpdate(
            SyncAttemptUpdate(
                attempt = attempt,
                progress = SyncProgress.InProgress("request_sent", 0.5f),
            ),
        )
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.CHECKING, model.state.value.status)

        relayState.value =
            RelayLoadState.Loaded(relay(automatic = false), ownerIdentityHash = "identity-a")
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.CHECKING, model.state.value.status)

        emitUpdate(
            SyncAttemptUpdate(
                attempt = attempt,
                progress = SyncProgress.Idle,
                result = SyncResult.Success(4),
            ),
        )
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.SUCCESS, model.state.value.status)
    }

    @Test
    fun `stale attempt cannot follow relay away and back`() = runTest {
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }
        val oldAttempt = SyncAttempt(3L, "identity-a", "relay-a", manual = true)
        emitUpdate(
            SyncAttemptUpdate(
                attempt = oldAttempt,
                progress = SyncProgress.InProgress("request_sent", 0.5f),
            ),
        )
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.CHECKING, model.state.value.status)

        relayState.value =
            RelayLoadState.Loaded(relay(hash = "relay-b", name = "Relay B"), ownerIdentityHash = "identity-a")
        advanceUntilIdle()
        emitUpdate(
            SyncAttemptUpdate(
                attempt = oldAttempt,
                progress = SyncProgress.Idle,
                result = SyncResult.Success(3),
            ),
        )
        advanceUntilIdle()
        assertEquals("Relay B", model.state.value.relayName)
        assertEquals(OfflineMessagesStatus.UNKNOWN, model.state.value.status)
        assertEquals(RelayFailure.NONE, model.state.value.failure)

        relayState.value =
            RelayLoadState.Loaded(relay(hash = "relay-a", name = "Relay A"), ownerIdentityHash = "identity-a")
        advanceUntilIdle()
        emitUpdate(
            SyncAttemptUpdate(
                attempt = oldAttempt,
                progress = SyncProgress.Idle,
                result = SyncResult.Success(3),
            ),
        )
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.UNKNOWN, model.state.value.status)
        assertEquals(RelayFailure.NONE, model.state.value.failure)
        assertEquals(SyncProgress.Idle, model.state.value.syncProgress)
    }

    @Test
    fun `identity switch clears previous identity health immediately`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )
        val model = viewModel()
        model.state.first { it.status == OfflineMessagesStatus.SUCCESS }

        identity.value = "identity-b"

        val switched = model.state.first { it.relayName == null && it.lastAttemptAtMs == null }
        assertEquals(OfflineMessagesStatus.UNKNOWN, switched.status)
        assertEquals(RelaySelection.UNKNOWN, switched.relaySelection)
        assertEquals(RelayFailure.NONE, switched.failure)
        assertNull(switched.lastConfirmedAtMs)
        assertNull(switched.nextCheckAtMs)
    }

    @Test
    fun `identity switch cannot reuse new identity health for an unowned relay`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        identity = "identity-b",
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }

        identity.value = "identity-b"
        advanceUntilIdle()

        assertEquals(OfflineMessagesStatus.UNKNOWN, model.state.value.status)
        assertNull(model.state.value.lastConfirmedAtMs)
    }

    @Test
    fun `matching identity and relay owner restores relay health`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        identity = "identity-b",
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }

        identity.value = "identity-b"
        relayState.value =
            RelayLoadState.Loaded(relay(), ownerIdentityHash = "identity-b")
        advanceUntilIdle()

        assertEquals(OfflineMessagesStatus.SUCCESS, model.state.value.status)
        assertEquals(now - 500L, model.state.value.lastConfirmedAtMs)
    }

    @Test
    fun `manual success remains visible when automatic retrieval is disabled`() = runTest {
        autoRetrieveEnabled.value = false
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }

        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(20L, "identity-a", "relay-a", manual = true),
                progress = SyncProgress.Idle,
                result = SyncResult.Success(0),
            ),
        )
        advanceUntilIdle()

        assertEquals(OfflineMessagesStatus.SUCCESS, model.state.value.status)
    }

    @Test
    fun `scheduled terminal result overrides stale health evidence`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "complete",
                        succeeded = now - 500L,
                        failures = 0,
                        retryAt = 0L,
                    ),
            )
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.status == OfflineMessagesStatus.SUCCESS }

        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(21L, "identity-a", "relay-a", manual = false),
                progress = SyncProgress.Idle,
                result = SyncResult.Timeout,
            ),
        )
        advanceUntilIdle()

        assertEquals(OfflineMessagesStatus.FAILURE, model.state.value.status)
        assertEquals(RelayFailure.TIMEOUT, model.state.value.failure)
    }

    @Test
    fun `fallback candidate clears previous relay progress`() = runTest {
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.relayName == "Relay A" }
        val attempt = SyncAttempt(23L, "identity-a", "relay-a", manual = false)
        emitUpdate(
            SyncAttemptUpdate(
                attempt = attempt,
                progress = SyncProgress.InProgress("request_sent", 0.5f),
            ),
        )
        advanceUntilIdle()
        assertEquals(OfflineMessagesStatus.CHECKING, model.state.value.status)

        emitUpdate(
            SyncAttemptUpdate(
                attempt = attempt.copy(relayHash = "relay-b"),
                progress = SyncProgress.Idle,
                result = SyncResult.Error(UiMessage.Raw("no path"), 0xf0),
            ),
        )
        advanceUntilIdle()

        assertEquals(SyncProgress.Idle, model.state.value.syncProgress)
        assertEquals(OfflineMessagesStatus.UNKNOWN, model.state.value.status)
    }

    @Test
    fun `access denied overrides stale health cooldown`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "no_path",
                        retryAt = now + AutomaticRelayHealth.COOLDOWN_MS,
                    ),
            )
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.status == OfflineMessagesStatus.COOLDOWN }

        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(24L, "identity-a", "relay-a", manual = true),
                progress = SyncProgress.Idle,
                result = SyncResult.Error(UiMessage.Raw("denied"), 0xf4),
            ),
        )
        advanceUntilIdle()

        assertEquals(OfflineMessagesStatus.FAILURE, model.state.value.status)
        assertEquals(RelayFailure.ACCESS_DENIED, model.state.value.failure)
        assertFalse(model.state.value.coolingDown)
    }

    @Test
    fun `terminal failure preserves active health cooldown`() = runTest {
        history.value =
            mapOf(
                "relay-a" to
                    health(
                        reason = "no_path",
                        retryAt = now + AutomaticRelayHealth.COOLDOWN_MS,
                    ),
            )
        val model = viewModel()
        backgroundScope.launch { model.state.collect {} }
        model.state.first { it.status == OfflineMessagesStatus.COOLDOWN }

        emitUpdate(
            SyncAttemptUpdate(
                attempt = SyncAttempt(22L, "identity-a", "relay-a", manual = false),
                progress = SyncProgress.Idle,
                result = SyncResult.Error(UiMessage.Raw("no path"), 0xf0),
            ),
        )
        advanceUntilIdle()

        assertEquals(RelayFailure.NO_PATH, model.state.value.failure)
        assertEquals(true, model.state.value.coolingDown)
    }

    @Test
    fun `manual selection takes precedence over a preferred list entry`() = runTest {
        effectivePreferredRelayHashes.value = setOf("relay-a")
        relayState.value =
            RelayLoadState.Loaded(relay(automatic = false), ownerIdentityHash = "identity-a")
        val model = viewModel()

        val state = model.state.first { it.relayName == "Relay A" }

        assertEquals(RelaySelection.MANUAL, state.relaySelection)
    }
}
