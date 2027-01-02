package network.columba.app.rns.host.manager

import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.util.hexToBytes
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkChangeAnnounceHandlerTest {
    private lateinit var rnsBackend: RnsBackend
    private lateinit var rnsCore: RnsCore
    private lateinit var rnsLxmf: RnsLxmf
    private lateinit var identityRepository: IdentityRepository
    private lateinit var settingsAccessor: ServiceSettingsAccessor
    private lateinit var networkStatus: MutableStateFlow<NetworkStatus>

    private val timestamp = 1_700_000_000_000L
    private val networkToken = "network-token-test"
    private val otherNetworkToken = "other-network-token"
    private val oldIdentityHash = "11111111111111111111111111111111"
    private val newIdentityHash = "22222222222222222222222222222222"
    private val announcedNames = mutableListOf<String>()
    private val recordedTimestamps = mutableListOf<Long>()
    private val savedTimestamps = mutableListOf<Long>()
    private var runningIdentityHashHex = oldIdentityHash

    @Before
    fun setup() {
        rnsBackend = mockk()
        rnsCore = mockk()
        rnsLxmf = mockk()
        identityRepository = mockk()
        settingsAccessor = mockk()
        networkStatus = MutableStateFlow(NetworkStatus.READY)
        announcedNames.clear()
        recordedTimestamps.clear()
        savedTimestamps.clear()
        runningIdentityHashHex = oldIdentityHash

        every { rnsBackend.core } returns rnsCore
        every { rnsBackend.lxmf } returns rnsLxmf
        every { rnsCore.networkStatus } returns networkStatus
        every { rnsCore.recordNetworkChangeAnnounce(any()) } answers {
            recordedTimestamps.add(firstArg<Long>())
        }
        every { settingsAccessor.saveLastAutoAnnounceTime(any()) } answers {
            savedTimestamps.add(firstArg<Long>())
        }
        coEvery { rnsLxmf.getLxmfIdentity() } answers {
            Result.success(backendIdentity(runningIdentityHashHex))
        }
        coEvery { rnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }
    }

    @After
    fun tearDown() {
        clearAllMocks()
    }

    private fun handler(
        scope: CoroutineScope,
        coordinator: InterfaceReloadCoordinator = completedReloadCoordinator(),
    ): NetworkChangeAnnounceHandler =
        NetworkChangeAnnounceHandler(
            rnsBackend = rnsBackend,
            identityRepository = identityRepository,
            settingsAccessor = settingsAccessor,
            interfaceReloadCoordinator = coordinator,
            scope = scope,
            clock = { timestamp },
        )

    private fun completedReloadCoordinator(
        token: String = networkToken,
    ): InterfaceReloadCoordinator =
        InterfaceReloadCoordinator().also {
            it.onClientBound()
            it.onReloadStarted(token, 1L)
            it.onReloadFinished(token, 1L)
        }

    private fun backendIdentity(identityHashHex: String): Identity =
        Identity(
            hash = identityHashHex.hexToBytes(),
            publicKey = ByteArray(0),
            privateKey = null,
        )

    private fun identity(
        displayName: String,
        identityHash: String = oldIdentityHash,
    ): LocalIdentityEntity =
        LocalIdentityEntity(
            identityHash = identityHash,
            displayName = displayName,
            destinationHash = "dest",
            filePath = "",
            createdTimestamp = 0,
            lastUsedTimestamp = 0,
            isActive = identityHash == runningIdentityHashHex,
        )

    @Test
    fun notReady_skipsAnnounceAndDoesNotPersist() =
        runTest {
            networkStatus.value = NetworkStatus.INITIALIZING
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(emptyList<String>(), announcedNames)
            assertEquals(emptyList<Long>(), recordedTimestamps)
            assertEquals(emptyList<Long>(), savedTimestamps)
            coVerify(exactly = 0) { rnsLxmf.getLxmfIdentity() }
        }

    @Test
    fun ready_announcesFreshDisplayNameOnceAndRecordsSuccess() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
            coVerify(exactly = 1) { identityRepository.getIdentity(oldIdentityHash) }
        }

    @Test
    fun blankDisplayName_fallsBackToAnonymousPeer() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("   ")
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Anonymous Peer"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun missingLocalIdentity_fallsBackToAnonymousPeer() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns null
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Anonymous Peer"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun runningIdentityLookupFailure_fallsBackToAnonymousPeer() =
        runTest {
            coEvery { rnsLxmf.getLxmfIdentity() } returns Result.failure(IOException("unavailable"))
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Anonymous Peer"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
            coVerify(exactly = 0) { identityRepository.getIdentity(any()) }
        }

    @Test
    fun renamedIdentity_usesFreshNameOnNextSwitch() =
        runTest {
            var currentName = "First Name"
            coEvery { identityRepository.getIdentity(oldIdentityHash) } answers {
                identity(currentName)
            }
            val coordinator = completedReloadCoordinator()
            val handler = handler(this, coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            currentName = "Renamed"
            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("First Name", "Renamed"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp, timestamp), savedTimestamps)
        }

    @Test
    fun activeIdentitySwitchedBeforeServiceRestart_usesRunningBackendIdentityName() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns
                identity("Old Name", oldIdentityHash)
            coEvery { identityRepository.getIdentity(newIdentityHash) } returns
                identity("New Persona", newIdentityHash)
            // performSwitch flips the active row before the old service stops.
            coEvery { identityRepository.getActiveIdentitySync() } returns
                identity("New Persona", newIdentityHash)

            val handler = handler(this)
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Old Name"), announcedNames)
            coVerify(exactly = 1) { identityRepository.getIdentity(oldIdentityHash) }
            coVerify(exactly = 0) { identityRepository.getActiveIdentitySync() }
        }

    @Test
    fun backendRestartedWithNewIdentity_usesNewIdentityName() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns
                identity("Old Name", oldIdentityHash)
            coEvery { identityRepository.getIdentity(newIdentityHash) } returns
                identity("New Persona", newIdentityHash)
            val coordinator = completedReloadCoordinator()
            val handler = handler(this, coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            runningIdentityHashHex = newIdentityHash
            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Old Name", "New Persona"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp, timestamp), savedTimestamps)
        }

    @Test
    fun reloadStartedBeforeServiceCallback_waitsForItsCompletion() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Announce must wait for the in-flight observer reload", announcedNames.isEmpty())

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun reloadCompletedBeforeServiceCallback_announcesImmediately() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun unrelatedTokenReload_doesNotReleaseWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("A reload for another network must not satisfy this switch", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `replacementReloadFinishedBeforeLatestSwitch_holdsOldWaitUntilCancelled`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            // The app moved to the other network and finished its reload after the
            // service queued this announce but before the coroutine started waiting.
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()
            assertTrue("Old token must not announce from another token's reload", announcedNames.isEmpty())

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `newerServiceSwitch_cancelsObsoleteWaitAndAnnouncesLatest`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Old token waits for its reload", announcedNames.isEmpty())

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Superseded token must not announce", announcedNames.isEmpty())

            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `olderReloadFinishedAfterNewRequest_doesNotReleaseNewTokenWait`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("New token waits for its own reload", announcedNames.isEmpty())

            // The older reload's late skip/finish must not release the new token.
            coordinator.onReloadSkipped(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            runCurrent()
            assertTrue("Older reload must not release newer token wait", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `canceledReloadSkip_suppressesObsoleteAnnounce`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for reload outcome", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadSkipped(networkToken, 1L, canceled = true)
            advanceUntilIdle()
            assertTrue("Canceled old reload must suppress the obsolete announce", announcedNames.isEmpty())

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()
            assertTrue("Late old reload finish must not announce the canceled token", announcedNames.isEmpty())

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `returningNetworkAfterConsumedReloadAndNormalSkip_waitsForFreshReload`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name"), announcedNames)

            // A capabilities callback records an ordinary skip for the old visit.
            coordinator.onReloadSkipped(networkToken, 2L, canceled = false, error = false)
            coordinator.onReloadStarted(otherNetworkToken, 3L)
            coordinator.onReloadFinished(otherNetworkToken, 3L)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertEquals(
                "Returning network must not reuse an outcome from its previous visit",
                listOf("Fresh Name"),
                announcedNames,
            )

            coordinator.onReloadStarted(networkToken, 4L)
            coordinator.onReloadFinished(networkToken, 4L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun `sameTransportSwitch_waitsForUnfinishedInterfaceReload`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue(
                "Same-transport switch must wait for unfinished reload work",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `newSwitchDuringIdentityLookup_supersedesObsoleteAnnounce`() =
        runTest {
            val lookupStarted = CompletableDeferred<Unit>()
            val releaseLookup = CompletableDeferred<Unit>()
            var lookups = 0
            coEvery { identityRepository.getIdentity(oldIdentityHash) } coAnswers {
                if (lookups++ == 0) {
                    lookupStarted.complete(Unit)
                    releaseLookup.await()
                }
                identity("Fresh Name")
            }
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            runCurrent()
            assertTrue("Identity lookup should be suspended", lookupStarted.isCompleted)
            assertTrue(
                "Obsolete switch has not announced while lookup is suspended",
                announcedNames.isEmpty(),
            )

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = false)
            releaseLookup.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            coVerify(exactly = 1) { rnsCore.triggerAutoAnnounce(any()) }
        }

    @Test
    fun `backendLeavesReadyWhileAwaitingReload_skipsAnnounce`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Announce waits for reload completion", announcedNames.isEmpty())

            networkStatus.value = NetworkStatus.INITIALIZING
            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(emptyList<String>(), announcedNames)
            assertEquals(emptyList<Long>(), recordedTimestamps)
            coVerify(exactly = 0) { rnsCore.triggerAutoAnnounce(any()) }
        }

    @Test
    fun `reloadStartedDuringIdentityLookup_waitsForCompletion`() =
        runTest {
            val lookupStarted = CompletableDeferred<Unit>()
            val releaseLookup = CompletableDeferred<Unit>()
            coEvery { identityRepository.getIdentity(oldIdentityHash) } coAnswers {
                lookupStarted.complete(Unit)
                releaseLookup.await()
                identity("Fresh Name")
            }
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            runCurrent()
            assertTrue("Identity lookup should be suspended", lookupStarted.isCompleted)

            coordinator.onReloadStarted(otherNetworkToken, 2L)
            releaseLookup.complete(Unit)
            advanceUntilIdle()
            assertTrue(
                "Reload started during display lookup must hold announce",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(otherNetworkToken, 2L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `returningNetworkAfterCanceledSkip_waitsForFreshReloadAndAnnounces`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            // Leaving for another network marks the old visit's token canceled.
            coordinator.onReloadSkipped(networkToken, 1L, canceled = true)
            coordinator.onReloadStarted(otherNetworkToken, 2L)
            coordinator.onReloadFinished(otherNetworkToken, 2L)
            val handler = handler(this, coordinator = coordinator)

            // Returning to the same network before its fresh reload reaches the
            // service must wait instead of trusting the old canceled record.
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertTrue("Returning network waits for a fresh reload", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken, 3L)
            coordinator.onReloadFinished(networkToken, 3L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `lateCanceledSkipForOldAttempt_doesNotCancelReplacementReload`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            coordinator.onReloadStarted(networkToken, 2L)
            // A same-token transport change cancels attempt 1 and starts attempt 2.
            // If the cancellation reaches the service late, it must not cancel 2.
            coordinator.onReloadSkipped(networkToken, 1L, canceled = true)
            coordinator.onReloadFinished(networkToken, 2L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `olderServiceReloadStillInFlight_holdsLatestCompletion`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertTrue("Older unfinished service reload must hold announce", announcedNames.isEmpty())

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun `noObserverReloadRequired_announcesImmediately`() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun headlessServiceWithoutBoundClient_announcesWithoutReloadWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun observerErrorSkip_releasesTokenWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for observer reload or error skip signal", announcedNames.isEmpty())

            coordinator.onReloadSkipped(networkToken, 1L, error = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun ordinarySameBucketSkip_releasesRequiredReloadWaitAfterServiceRestart() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for observer reload or skip signal", announcedNames.isEmpty())

            coordinator.onReloadSkipped(networkToken, 1L, canceled = false, error = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun ordinarySkipWhileOlderReloadInFlight_stillWaitsForCompletion() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            coordinator.onReloadSkipped(networkToken, 2L, canceled = false, error = false)
            advanceUntilIdle()
            assertTrue(
                "Skipped transition must still wait for unfinished reload work",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun observerPendingReload_holdsOrdinarySkipUntilReloadFinishes() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for observer reload or skip signal", announcedNames.isEmpty())

            // The observer starts reading configs for another network and reports
            // a same-bucket skip for this token before that reload reaches service.
            coordinator.onObserverReloadPending(1L)
            coordinator.onReloadSkipped(networkToken, 2L, canceled = false, error = false)
            advanceUntilIdle()
            assertTrue(
                "Ordinary skip must not release before pending observer reload finishes",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadStarted(otherNetworkToken, 1L)
            advanceUntilIdle()
            assertTrue("Started observer reload still holds the announce", announcedNames.isEmpty())

            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun observerPendingReload_holdsSameTransportCallback() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onObserverReloadPending(1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue(
                "Same-transport callback must not announce before pending observer reload",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadStarted(otherNetworkToken, 1L)
            advanceUntilIdle()
            assertTrue("Started observer reload still holds the announce", announcedNames.isEmpty())

            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun stalePendingReloadNotificationAfterRetiredAttempt_doesNotBlockAnnounce() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            coordinator.onObserverReloadPending(1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun sameTransportCallback_doesNotConsumeNextNetworkReloadOutcome() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onReloadFinished(otherNetworkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name"), announcedNames)

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun canceledSkipBeforeSameAttemptStart_holdsRequiredReloadWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            coordinator.onReloadSkipped(networkToken, 1L, canceled = true)
            coordinator.onReloadStarted(networkToken, 1L)
            advanceUntilIdle()
            assertTrue(
                "Late start must preserve cancellation from an earlier skip",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()
            assertTrue("Canceled attempt finish must not release the announce", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun clientDisconnect_retiresAbandonedPendingReloadAndReleasesWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onObserverReloadPending(1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue("Pending observer reload holds the announce", announcedNames.isEmpty())

            coordinator.onClientUnbound()
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name"), announcedNames)

            coordinator.onClientBound()
            assertTrue(
                "Client reconnect must retire abandoned pending observer reloads",
                coordinator.state.value.pendingObserverReloadAttemptIds.isEmpty(),
            )
            coordinator.onObserverReloadPending(1L)
            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun clientDisconnect_preservesRunningServiceReloadAndStillWaits() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onObserverReloadPending(1L)
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            coordinator.onClientUnbound()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue(
                "Client reconnect must not clear a reload already running in service",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun clientUnboundWhileWaiting_releasesAndAnnounces() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for observer reload while client bound", announcedNames.isEmpty())

            coordinator.onClientUnbound()
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun clientUnboundWithRunningReload_stillWaitsUntilReloadFinishes() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(otherNetworkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Running service reload holds the announce", announcedNames.isEmpty())

            coordinator.onClientUnbound()
            advanceUntilIdle()
            assertTrue(
                "Disconnecting cannot bypass a reload already running in the service",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadFinished(otherNetworkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun networkLost_whileWaitingReload_invalidatesObsoleteAnnounce() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for reload while network remains available", announcedNames.isEmpty())

            handler.onNetworkLost(networkToken)
            coordinator.onReloadStarted(networkToken, 2L)
            coordinator.onReloadFinished(networkToken, 2L)
            advanceUntilIdle()

            assertTrue(
                "NONE reload for a lost network must not release the obsolete wait",
                announcedNames.isEmpty(),
            )
            assertTrue(recordedTimestamps.isEmpty())
        }

    @Test
    fun networkLost_thenReturningNetworkWaitsForFreshReload() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkLost(networkToken)
            coordinator.onReloadStarted(lossNetworkToken(networkToken), 2L)
            coordinator.onReloadFinished(lossNetworkToken(networkToken), 2L)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertTrue(
                "Returning network must not consume a pre-loss or NONE reload outcome",
                announcedNames.isEmpty(),
            )

            coordinator.onReloadStarted(networkToken, 3L)
            coordinator.onReloadFinished(networkToken, 3L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
        }

    @Test
    fun sameTransportReplacementBeforePendingNotification_inheritsReloadRequirement() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Initial transport-change request waits for reload", announcedNames.isEmpty())

            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue(
                "Same-transport replacement inherits unresolved reload requirement before pending arrives",
                announcedNames.isEmpty(),
            )

            coordinator.onObserverReloadPending(1L)
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun sameTransportReplacementWithDeferredSkipReplacingReloadOutcome_announcesAndClears() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            runCurrent()
            assertTrue("Replacement waits for inherited reload dependency", announcedNames.isEmpty())

            coordinator.onObserverReloadPending(1L)
            coordinator.onReloadStarted(networkToken, 1L)
            coordinator.onReloadFinished(networkToken, 1L)
            coordinator.onReloadSkipped(replacementToken, 2L, canceled = false, error = false)
            advanceUntilIdle()

            assertEquals(
                "Deferred replacement skip must release inherited requirement after reload finishes",
                listOf("Fresh Name"),
                announcedNames,
            )
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun sameTransportReplacementWithOnlyReplacementReload_announcesOnceAndClearsRequirement() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue("Replacement inherits preceding reload requirement", announcedNames.isEmpty())

            coordinator.onReloadStarted(replacementToken, 1L)
            advanceUntilIdle()
            assertTrue("Unfinished replacement reload must hold inherited wait", announcedNames.isEmpty())

            coordinator.onReloadFinished(replacementToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun replacementReloadBeforeServiceCallback_satisfiesInheritedRequirement() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Initial transport-change request waits for reload", announcedNames.isEmpty())

            coordinator.onReloadStarted(replacementToken, 1L)
            coordinator.onReloadFinished(replacementToken, 1L)
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun replacementReloadAfterPreReadinessA_satisfiesInheritedRequirement() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            networkStatus.value = NetworkStatus.INITIALIZING
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertTrue("Pre-readiness transport-change request cannot announce", announcedNames.isEmpty())

            networkStatus.value = NetworkStatus.READY
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue("Replacement inherits pre-readiness reload requirement", announcedNames.isEmpty())

            coordinator.onReloadStarted(replacementToken, 1L)
            coordinator.onReloadFinished(replacementToken, 1L)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun consumedReplacementOutcome_doesNotSatisfyInheritedRequirementUntilFreshReload() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            coordinator.onReloadStarted(replacementToken, 1L)
            coordinator.onReloadFinished(replacementToken, 1L)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name"), announcedNames)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue("Consumed replacement outcome must not satisfy inherited wait", announcedNames.size == 1)

            coordinator.onReloadStarted(replacementToken, 2L)
            coordinator.onReloadFinished(replacementToken, 2L)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name", "Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp, timestamp), recordedTimestamps)
        }

    @Test
    fun sameTransportReplacement_releasedByValidObserverSkipAndClearsRequirement() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)
            val replacementToken = "replacement-wifi-token"
            val laterToken = "later-wifi-token"

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            handler.onNetworkChanged(replacementToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertTrue("Replacement waits for preceding reload acknowledgement", announcedNames.isEmpty())

            coordinator.onReloadSkipped(networkToken, 1L, canceled = false, error = false)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)

            handler.onNetworkChanged(laterToken, requiresInterfaceReload = false)
            advanceUntilIdle()
            assertEquals(listOf("Fresh Name", "Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
        }

    private fun lossNetworkToken(token: String): String = "loss:$token"

    @Test
    fun failedAnnounce_doesNotRecordOrPersist() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            coEvery { rnsCore.triggerAutoAnnounce(any()) } answers {
                announcedNames.add(firstArg<String>())
                Result.failure(IOException("failed"))
            }
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(emptyList<Long>(), recordedTimestamps)
            assertEquals(emptyList<Long>(), savedTimestamps)
        }

    @Test
    fun throwingAnnounce_doesNotRecordOrPersist() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            coEvery { rnsCore.triggerAutoAnnounce(any()) } answers {
                announcedNames.add(firstArg<String>())
                throw IOException("failed")
            }
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(emptyList<Long>(), recordedTimestamps)
            assertEquals(emptyList<Long>(), savedTimestamps)
        }
}
