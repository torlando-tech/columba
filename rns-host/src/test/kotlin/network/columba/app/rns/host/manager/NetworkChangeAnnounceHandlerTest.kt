package network.columba.app.rns.host.manager

import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.rns.api.RnsBackend
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.host.persistence.ServiceSettingsAccessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkChangeAnnounceHandlerTest {
    private lateinit var rnsBackend: RnsBackend
    private lateinit var rnsCore: RnsCore
    private lateinit var identityRepository: IdentityRepository
    private lateinit var settingsAccessor: ServiceSettingsAccessor
    private lateinit var networkStatus: MutableStateFlow<NetworkStatus>

    private val timestamp = 1_700_000_000_000L
    private val announcedNames = mutableListOf<String>()
    private val recordedTimestamps = mutableListOf<Long>()
    private val savedTimestamps = mutableListOf<Long>()

    @Before
    fun setup() {
        rnsBackend = mockk()
        rnsCore = mockk()
        identityRepository = mockk()
        settingsAccessor = mockk()
        networkStatus = MutableStateFlow(NetworkStatus.READY)
        announcedNames.clear()
        recordedTimestamps.clear()
        savedTimestamps.clear()

        every { rnsBackend.core } returns rnsCore
        every { rnsCore.networkStatus } returns networkStatus
        every { rnsCore.recordNetworkChangeAnnounce(any()) } answers {
            recordedTimestamps.add(firstArg<Long>())
        }
        every { settingsAccessor.saveLastAutoAnnounceTime(any()) } answers {
            savedTimestamps.add(firstArg<Long>())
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

    private fun handler(scope: CoroutineScope): NetworkChangeAnnounceHandler =
        NetworkChangeAnnounceHandler(
            rnsBackend = rnsBackend,
            identityRepository = identityRepository,
            settingsAccessor = settingsAccessor,
            scope = scope,
            clock = { timestamp },
        )

    private fun identity(displayName: String): LocalIdentityEntity =
        LocalIdentityEntity(
            identityHash = "hash",
            displayName = displayName,
            destinationHash = "dest",
            filePath = "",
            createdTimestamp = 0,
            lastUsedTimestamp = 0,
            isActive = true,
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
        }

    @Test
    fun ready_announcesFreshDisplayNameOnceAndRecordsSuccess() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns identity("Fresh Name")
            val handler = handler(this)

            handler.onNetworkChanged()
            advanceUntilIdle()

            assertEquals(listOf("Fresh Name"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun blankDisplayName_fallsBackToAnonymousPeer() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns identity("   ")
            val handler = handler(this)

            handler.onNetworkChanged()
            advanceUntilIdle()

            assertEquals(listOf("Anonymous Peer"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun missingActiveIdentity_fallsBackToAnonymousPeer() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns null
            val handler = handler(this)

            handler.onNetworkChanged()
            advanceUntilIdle()

            assertEquals(listOf("Anonymous Peer"), announcedNames)
            assertEquals(listOf(timestamp), recordedTimestamps)
            assertEquals(listOf(timestamp), savedTimestamps)
        }

    @Test
    fun renamedIdentity_usesFreshNameOnNextSwitch() =
        runTest {
            var currentName = "First Name"
            coEvery { identityRepository.getActiveIdentitySync() } answers { identity(currentName) }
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
    fun failedAnnounce_doesNotRecordOrPersist() =
        runTest {
            coEvery { identityRepository.getActiveIdentitySync() } returns identity("Fresh Name")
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
            coEvery { identityRepository.getActiveIdentitySync() } returns identity("Fresh Name")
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
