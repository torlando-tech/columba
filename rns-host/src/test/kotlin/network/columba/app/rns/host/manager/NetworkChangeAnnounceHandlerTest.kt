package network.columba.app.rns.host.manager

import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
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
            it.onReloadStarted(token)
            it.onReloadFinished(token)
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
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            currentName = "Renamed"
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
            val handler = handler(this)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            runningIdentityHashHex = newIdentityHash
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
            coordinator.onReloadStarted(networkToken)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Announce must wait for the in-flight observer reload", announcedNames.isEmpty())

            coordinator.onReloadFinished(networkToken)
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
            coordinator.onReloadStarted(otherNetworkToken)
            coordinator.onReloadFinished(otherNetworkToken)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("A reload for another network must not satisfy this switch", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken)
            coordinator.onReloadFinished(networkToken)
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
            coordinator.onReloadStarted(otherNetworkToken)
            coordinator.onReloadFinished(otherNetworkToken)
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

            coordinator.onReloadStarted(otherNetworkToken)
            coordinator.onReloadFinished(otherNetworkToken)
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
            coordinator.onReloadStarted(otherNetworkToken)
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("New token waits for its own reload", announcedNames.isEmpty())

            // The older reload's late skip/finish must not release the new token.
            coordinator.onReloadSkipped(otherNetworkToken)
            coordinator.onReloadFinished(otherNetworkToken)
            runCurrent()
            assertTrue("Older reload must not release newer token wait", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken)
            coordinator.onReloadFinished(networkToken)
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

            coordinator.onReloadStarted(networkToken)
            coordinator.onReloadSkipped(networkToken, canceled = true)
            advanceUntilIdle()
            assertTrue("Canceled old reload must suppress the obsolete announce", announcedNames.isEmpty())

            coordinator.onReloadFinished(networkToken)
            advanceUntilIdle()
            assertTrue("Late old reload finish must not announce the canceled token", announcedNames.isEmpty())

            handler.onNetworkChanged(otherNetworkToken, requiresInterfaceReload = false)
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
            coordinator.onReloadStarted(networkToken)
            coordinator.onReloadFinished(networkToken)
            // Leaving for another network marks the old visit's token canceled.
            coordinator.onReloadSkipped(networkToken, canceled = true)
            coordinator.onReloadStarted(otherNetworkToken)
            coordinator.onReloadFinished(otherNetworkToken)
            val handler = handler(this, coordinator = coordinator)

            // Returning to the same network before its fresh reload reaches the
            // service must wait instead of trusting the old canceled record.
            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            advanceUntilIdle()
            assertTrue("Returning network waits for a fresh reload", announcedNames.isEmpty())

            coordinator.onReloadStarted(networkToken)
            coordinator.onReloadFinished(networkToken)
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
    fun observerReloadSkipped_releasesTokenWait() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator()
            coordinator.onClientBound()
            val handler = handler(this, coordinator = coordinator)

            handler.onNetworkChanged(networkToken, requiresInterfaceReload = true)
            runCurrent()
            assertTrue("Handler waits for observer reload or skip signal", announcedNames.isEmpty())

            coordinator.onReloadSkipped(networkToken)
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
