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
    private val oldIdentityHash = "11111111111111111111111111111111"
    private val newIdentityHash = "22222222222222222222222222222222"
    private val announcedNames = mutableListOf<String>()
    private val recordedTimestamps = mutableListOf<Long>()
    private val savedTimestamps = mutableListOf<Long>()
    private var currentNow = timestamp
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
        currentNow = timestamp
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
        clock: () -> Long = { timestamp },
    ): NetworkChangeAnnounceHandler =
        NetworkChangeAnnounceHandler(
            rnsBackend = rnsBackend,
            identityRepository = identityRepository,
            settingsAccessor = settingsAccessor,
            interfaceReloadCoordinator = coordinator,
            scope = scope,
            clock = clock,
        )

    private fun completedReloadCoordinator(): InterfaceReloadCoordinator =
        InterfaceReloadCoordinator(clock = { timestamp }).also {
            it.onReloadStarted()
            it.onReloadFinished()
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
            advanceUntilIdle()
            currentName = "Renamed"
            handler.onNetworkChanged()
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
            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
            advanceUntilIdle()
            runningIdentityHashHex = newIdentityHash
            handler.onNetworkChanged()
            advanceUntilIdle()

            assertEquals(listOf("Old Name", "New Persona"), announcedNames)
            assertEquals(listOf(timestamp, timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp, timestamp), savedTimestamps)
        }

    @Test
    fun reloadStartedAfterNetworkChange_announcesOnlyAfterReloadCompletes() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator(clock = { currentNow })
            val handler = handler(this, coordinator = coordinator, clock = { currentNow })

            handler.onNetworkChanged()
            runCurrent()
            assertTrue("Announce must wait for the transport reload to start", announcedNames.isEmpty())

            currentNow = timestamp + 100
            coordinator.onReloadStarted()
            runCurrent()
            assertTrue("Announce must wait for the reload to finish", announcedNames.isEmpty())

            currentNow = timestamp + 300
            coordinator.onReloadFinished()
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp + 300), recordedTimestamps)
            assertEquals(listOf(timestamp + 300), savedTimestamps)
        }

    @Test
    fun noReloadStarted_announcesAfterGraceWindow() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator(clock = { timestamp })
            val handler = handler(this, coordinator = coordinator, clock = { timestamp })

            handler.onNetworkChanged()
            runCurrent()
            assertTrue("Handler waits briefly for the transport observer reload", announcedNames.isEmpty())

            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun reloadCompletedBeforeNetworkChange_doesNotCoverTheNewSwitch() =
        runTest {
            coEvery { identityRepository.getIdentity(oldIdentityHash) } returns identity("Fresh Name")
            val coordinator = InterfaceReloadCoordinator(clock = { currentNow })
            coordinator.onReloadStarted()
            coordinator.onReloadFinished()
            currentNow = timestamp + 100
            val handler = handler(this, coordinator = coordinator, clock = { currentNow })

            handler.onNetworkChanged()
            runCurrent()
            assertTrue("Pre-change reload completion must not satisfy the new switch", announcedNames.isEmpty())

            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp + 100), recordedTimestamps)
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

            handler.onNetworkChanged()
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

            handler.onNetworkChanged()
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(emptyList<Long>(), recordedTimestamps)
            assertEquals(emptyList<Long>(), savedTimestamps)
        }
}
