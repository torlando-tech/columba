@file:Suppress("InjectDispatcher")

package network.columba.app.viewmodel

import network.columba.app.ui.model.ContactMarker
import network.columba.app.ui.model.MarkerState
import android.location.Location
import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.clearMocks
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.R
import network.columba.app.data.db.dao.AnnounceDao
import network.columba.app.data.db.dao.ConversationPeerNameLookup
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.db.entity.ReceivedLocationEntity
import network.columba.app.data.model.EnrichedContact
import network.columba.app.data.model.MapAnnounceLookup
import network.columba.app.data.repository.ContactRepository
import network.columba.app.data.repository.OfflineMapRegionRepository
import network.columba.app.map.MapStyleResult
import network.columba.app.map.MapTileSourceManager
import network.columba.app.repository.SettingsRepository
import network.columba.app.service.LocationSharingManager
import network.columba.app.service.TelemetryCollectorManager
import network.columba.app.test.TestFactories
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for MapViewModel.
 *
 * Tests cover:
 * - Initial state
 * - Contact markers generation
 * - User location updates
 * - Permission state updates
 * - Error clearing
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MapViewModelTest {
    @get:Rule
    val instantExecutorRule = InstantTaskExecutorRule()

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var savedStateHandle: SavedStateHandle
    private lateinit var contactRepository: ContactRepository
    private lateinit var receivedLocationDao: ReceivedLocationDao
    private lateinit var locationSharingManager: LocationSharingManager
    private lateinit var announceDao: AnnounceDao
    private lateinit var conversationDao: network.columba.app.data.db.dao.ConversationDao
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var mapTileSourceManager: MapTileSourceManager
    private lateinit var telemetryCollectorManager: TelemetryCollectorManager
    private lateinit var offlineMapRegionRepository: OfflineMapRegionRepository
    private lateinit var reticulumProtocol: network.columba.app.rns.api.RnsTransportAdmin
    private lateinit var interfaceFirstSeenDao: network.columba.app.data.db.dao.InterfaceFirstSeenDao
    private lateinit var viewModel: MapViewModel

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        // Disable periodic refresh to prevent infinite loops in tests
        MapViewModel.enablePeriodicRefresh = false
        // Route IO-dispatched work to the test dispatcher so runTest can drive it
        MapViewModel.ioDispatcher = testDispatcher

        savedStateHandle = SavedStateHandle()
        contactRepository = mockk()
        receivedLocationDao = mockk()
        locationSharingManager = mockk()
        announceDao = mockk()
        conversationDao = mockk()
        settingsRepository = mockk()
        mapTileSourceManager = mockk()
        telemetryCollectorManager = mockk()
        offlineMapRegionRepository = mockk()
        reticulumProtocol = mockk()
        interfaceFirstSeenDao = mockk()

        coEvery { reticulumProtocol.getDiscoveredInterfaces() } returns emptyList()
        coEvery { interfaceFirstSeenDao.insertIfNotExists(any()) } returns Unit
        coEvery { interfaceFirstSeenDao.getFirstSeenBatch(any()) } returns emptyList()
        every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())
        every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(emptyList())
        every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(emptyList())
        every { conversationDao.getAllPeerNameLookups() } returns flowOf(emptyList())
        every { locationSharingManager.isSharing } returns MutableStateFlow(false)
        every { locationSharingManager.activeSessions } returns MutableStateFlow(emptyList())
        every { locationSharingManager.sharingEvents } returns MutableSharedFlow()
        every { locationSharingManager.startSharing(any(), any(), any()) } just Runs
        every { locationSharingManager.stopSharing(any()) } just Runs
        every { settingsRepository.hasDismissedLocationPermissionSheetFlow } returns flowOf(false)
        every { settingsRepository.mapMarkerDeclutterEnabledFlow } returns flowOf(true)
        every { settingsRepository.mapStylePreferenceFlow } returns
            flowOf(network.columba.app.data.model.MapStylePreference.AUTO)
        every { settingsRepository.sortMessagesBySentTime } returns flowOf(false)
        coEvery { settingsRepository.markLocationPermissionSheetDismissed() } just Runs
        coEvery { settingsRepository.setHttpEnabledForDownload(any()) } just Runs
        coEvery { mapTileSourceManager.getMapStyle(any(), any()) } returns MapStyleResult.Online(MapTileSourceManager.DEFAULT_STYLE_URL)
        coEvery { mapTileSourceManager.setHttpEnabled(any()) } just Runs
        every { mapTileSourceManager.httpEnabledFlow } returns flowOf(true)
        every { mapTileSourceManager.hasOfflineMaps() } returns flowOf(false)
        every { telemetryCollectorManager.collectorAddress } returns MutableStateFlow(null)
        every { telemetryCollectorManager.isEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequestEnabled } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isSending } returns MutableStateFlow(false)
        every { telemetryCollectorManager.isRequesting } returns MutableStateFlow(false)
        coEvery { telemetryCollectorManager.getLocalIdentityHashes() } returns emptyList()
        coEvery { offlineMapRegionRepository.getDefaultRegion() } returns null
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        // Re-enable periodic refresh for other tests
        MapViewModel.enablePeriodicRefresh = true
        // Restore IO dispatcher for other tests
        MapViewModel.ioDispatcher = Dispatchers.IO
        clearAllMocks()
    }

    @Test
    fun `periodic polling follows overlapping resumed map owners`() =
        runTest {
            MapViewModel.enablePeriodicRefresh = true
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            runCurrent()
            advanceTimeBy(5_000L)
            runCurrent()
            clearMocks(reticulumProtocol, answers = false)
            var transportPolls = 0
            coEvery { reticulumProtocol.getDiscoveredInterfaces() } answers {
                transportPolls++
                emptyList()
            }

            val mapOwner = "MAP"
            val focusOwner = "MAP_FOCUS"

            // MAP_FOCUS resumes before MAP is disposed. Duplicate cleanup of MAP
            // must not suppress polling owned by MAP_FOCUS.
            viewModel.setPollingOwnerResumed(mapOwner, true)
            viewModel.setPollingOwnerResumed(focusOwner, true)
            viewModel.setPollingOwnerResumed(mapOwner, false)
            // Initial refresh plus one retry for an empty snapshot.
            viewModel.setPollingOwnerResumed(mapOwner, false)

            advanceTimeBy(25_000L)
            runCurrent()

            assertEquals(2, transportPolls)

            // Final disposal stops subsequent periodic polls, and cleanup remains
            // idempotent if both ON_PAUSE and onDispose release the same owner.
            viewModel.setPollingOwnerResumed(focusOwner, false)
            viewModel.setPollingOwnerResumed(focusOwner, false)
            advanceTimeBy(30_000L)
            runCurrent()

            assertEquals(2, transportPolls)
        }

    @Test
    fun `initial state has no user location`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertNull(state.userLocation)
            }
        }

    @Test
    fun `initial state has no location permission`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.hasLocationPermission)
            }
        }

    @Test
    fun `initial state has no error message`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertNull(state.errorMessage)
            }
        }

    @Test
    fun `onPermissionResult updates hasLocationPermission to true`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                // Consume initial state
                awaitItem()

                viewModel.onPermissionResult(granted = true)

                val updatedState = awaitItem()
                assertTrue(updatedState.hasLocationPermission)
            }
        }

    @Test
    fun `onPermissionResult updates hasLocationPermission to false`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                // First grant permission
                awaitItem()
                viewModel.onPermissionResult(granted = true)
                awaitItem()

                // Then revoke
                viewModel.onPermissionResult(granted = false)

                val updatedState = awaitItem()
                assertFalse(updatedState.hasLocationPermission)
            }
        }

    @Test
    fun `updateUserLocation updates state with new location`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val mockLocation = createMockLocation(37.7749, -122.4194)

            viewModel.state.test {
                // Consume initial state
                awaitItem()

                viewModel.updateUserLocation(mockLocation)

                val updatedState = awaitItem()
                assertEquals(mockLocation, updatedState.userLocation)
                assertEquals(37.7749, updatedState.userLocation!!.latitude, 0.0001)
                assertEquals(-122.4194, updatedState.userLocation!!.longitude, 0.0001)
            }
        }

    @Test
    fun `clearError removes error message`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Verify initial state has no error message
            assertNull(viewModel.state.value.errorMessage)

            // Call clearError - should work without causing issues even when no error
            viewModel.clearError()

            // Verify state still has no error message
            assertNull(viewModel.state.value.errorMessage)
        }

    // ===== dismissPermissionCard Tests =====

    @Test
    fun `initial state has permission card not dismissed`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isPermissionCardDismissed)
            }
        }

    @Test
    fun `dismissPermissionCard updates state to dismissed`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                // Consume initial state
                awaitItem()

                viewModel.dismissPermissionCard()

                val updatedState = awaitItem()
                assertTrue(updatedState.isPermissionCardDismissed)
            }
        }

    @Test
    fun `dismissed state persists after permission granted`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                awaitItem() // initial state

                // Dismiss the card
                viewModel.dismissPermissionCard()
                val dismissedState = awaitItem()
                assertTrue(dismissedState.isPermissionCardDismissed)

                // Grant permission
                viewModel.onPermissionResult(true)
                val afterPermission = awaitItem()

                // Dismissed state should persist even when permission is granted
                assertTrue(afterPermission.isPermissionCardDismissed)
                assertTrue(afterPermission.hasLocationPermission)
            }
        }

    @Test
    fun `contact markers come from received locations`() =
        runTest {
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "Contact 1",
                    ),
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash2",
                        displayName = "Contact 2",
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                    ReceivedLocationEntity(
                        id = "loc2",
                        senderHash = "hash2",
                        latitude = 40.7128,
                        longitude = -74.0060,
                        accuracy = 15f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(2, state.contactMarkers.size)
                assertEquals("hash1", state.contactMarkers[0].destinationHash)
                assertEquals(UiMessage.Raw("Contact 1"), state.contactMarkers[0].displayName)
                assertEquals(37.7749, state.contactMarkers[0].latitude, 0.0001)
            }
        }

    @Test
    fun `contact markers use display name from contacts`() =
        runTest {
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "My Friend",
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                assertEquals(UiMessage.Raw("My Friend"), state.contactMarkers[0].displayName)
            }
        }

    @Test
    fun `isLoading is false after contacts loaded`() =
        runTest {
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isLoading)
            }
        }

    @Test
    fun `empty contacts results in empty markers`() =
        runTest {
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.contactMarkers.isEmpty())
            }
        }

    @Test
    fun `multiple location updates replace previous location`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val location1 = createMockLocation(37.7749, -122.4194)
            val location2 = createMockLocation(40.7128, -74.0060)

            viewModel.state.test {
                awaitItem() // initial state

                viewModel.updateUserLocation(location1)
                val state1 = awaitItem()
                assertEquals(37.7749, state1.userLocation!!.latitude, 0.0001)

                viewModel.updateUserLocation(location2)
                val state2 = awaitItem()
                assertEquals(40.7128, state2.userLocation!!.latitude, 0.0001)
                assertEquals(-74.0060, state2.userLocation!!.longitude, 0.0001)
            }
        }

    @Test
    fun `markers are static from received locations - user location does not affect them`() =
        runTest {
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "Contact 1",
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()
            val newLocation = createMockLocation(40.7128, -74.0060) // New York

            viewModel.state.test {
                val initialState = awaitItem()
                // Marker is at the received location
                assertEquals(37.7749, initialState.contactMarkers[0].latitude, 0.0001)

                viewModel.updateUserLocation(newLocation)

                // User location changed but marker should stay the same (it comes from database)
                val state = expectMostRecentItem()
                assertEquals(37.7749, state.contactMarkers[0].latitude, 0.0001)
            }
        }

    @Test
    fun `large number of received locations generates correct number of markers`() =
        runTest {
            val contacts =
                (1..50).map { i ->
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash$i",
                        displayName = "Contact $i",
                    )
                }
            val receivedLocations =
                (1..50).map { i ->
                    ReceivedLocationEntity(
                        id = "loc$i",
                        senderHash = "hash$i",
                        latitude = 37.0 + i * 0.01,
                        longitude = -122.0 + i * 0.01,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    )
                }
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(50, state.contactMarkers.size)
            }
        }

    @Test
    fun `markers have positions from received locations`() =
        runTest {
            val contacts =
                (1..5).map { i ->
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash$i",
                        displayName = "Contact $i",
                    )
                }
            val receivedLocations =
                (1..5).map { i ->
                    ReceivedLocationEntity(
                        id = "loc$i",
                        senderHash = "hash$i",
                        latitude = 37.0 + i,
                        longitude = -122.0 + i,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    )
                }
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                val positions = state.contactMarkers.map { "${it.latitude},${it.longitude}" }.toSet()
                // Each marker should have a unique position
                assertEquals(5, positions.size)
            }
        }

    @Test
    fun `permission and location can be set independently`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val mockLocation = createMockLocation(37.7749, -122.4194)

            viewModel.state.test {
                awaitItem() // initial

                // Set location first (before permission)
                viewModel.updateUserLocation(mockLocation)
                val state1 = awaitItem()
                assertFalse(state1.hasLocationPermission)
                assertEquals(mockLocation, state1.userLocation)

                // Then grant permission
                viewModel.onPermissionResult(true)
                val state2 = awaitItem()
                assertTrue(state2.hasLocationPermission)
                assertEquals(mockLocation, state2.userLocation)
            }
        }

    @Test
    fun `state is immutable - modifications dont affect original`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val originalState = viewModel.state.value
            val originalPermission = originalState.hasLocationPermission

            viewModel.onPermissionResult(true)

            // Original state reference should be unchanged
            assertEquals(originalPermission, originalState.hasLocationPermission)
            // New state should be different
            assertTrue(viewModel.state.value.hasLocationPermission)
        }

    // ===== calculateMarkerState Tests =====

    @Test
    fun `calculateMarkerState - fresh location returns FRESH`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - 1_000L, // 1 second ago
                    expiresAt = now + 3600_000L, // Expires in 1 hour
                    currentTime = now,
                )

            assertEquals(MarkerState.FRESH, state)
        }

    @Test
    fun `calculateMarkerState - location older than 5 minutes returns STALE`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (6 * 60_000L), // 6 minutes ago
                    expiresAt = now + 3600_000L, // Not expired
                    currentTime = now,
                )

            assertEquals(MarkerState.STALE, state)
        }

    @Test
    fun `calculateMarkerState - expired within grace period returns EXPIRED_GRACE_PERIOD`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (10 * 60_000L), // 10 minutes ago
                    expiresAt = now - (5 * 60_000L), // Expired 5 minutes ago (within 1 hour grace)
                    currentTime = now,
                )

            assertEquals(MarkerState.EXPIRED_GRACE_PERIOD, state)
        }

    @Test
    fun `calculateMarkerState - expired past grace period returns null`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (3 * 3600_000L), // 3 hours ago
                    expiresAt = now - (2 * 3600_000L), // Expired 2 hours ago (past 1 hour grace)
                    currentTime = now,
                )

            assertNull(state)
        }

    @Test
    fun `calculateMarkerState - indefinite sharing never expires`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (6 * 60_000L), // 6 minutes ago (stale)
                    expiresAt = null, // Indefinite
                    currentTime = now,
                )

            assertEquals(MarkerState.STALE, state) // Stale but never expired
        }

    @Test
    fun `calculateMarkerState - exactly at stale threshold returns FRESH`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (5 * 60_000L), // Exactly 5 minutes ago
                    expiresAt = null,
                    currentTime = now,
                )

            // At exactly 5 minutes, age > threshold is false (5 is not > 5)
            assertEquals(MarkerState.FRESH, state)
        }

    @Test
    fun `calculateMarkerState - just past stale threshold returns STALE`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            val now = System.currentTimeMillis()

            val state =
                MapViewModel.calculateMarkerState(
                    timestamp = now - (5 * 60_000L + 1L), // 5 minutes + 1ms ago
                    expiresAt = null,
                    currentTime = now,
                )

            assertEquals(MarkerState.STALE, state)
        }

    // ===== startSharing Tests =====

    @Test
    fun `startSharing calls locationSharingManager with correct parameters`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val selectedContacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "Alice",
                    ),
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash2",
                        displayName = "Bob",
                    ),
                )
            val duration = network.columba.app.ui.model.SharingDuration.ONE_HOUR

            val result = runCatching { viewModel.startSharing(selectedContacts, duration) }

            assertTrue("startSharing should complete successfully", result.isSuccess)
            verify {
                locationSharingManager.startSharing(
                    listOf("hash1", "hash2"),
                    mapOf("hash1" to "Alice", "hash2" to "Bob"),
                    duration,
                )
            }
        }

    @Test
    fun `startSharing with empty list calls locationSharingManager with empty list`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result = runCatching { viewModel.startSharing(emptyList(), network.columba.app.ui.model.SharingDuration.FIFTEEN_MINUTES) }

            assertTrue("startSharing with empty list should complete successfully", result.isSuccess)
            verify {
                locationSharingManager.startSharing(emptyList(), emptyMap(), any())
            }
        }

    @Test
    fun `startSharing with single contact`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val selectedContacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "single_hash",
                        displayName = "Single Contact",
                    ),
                )

            val result = runCatching { viewModel.startSharing(selectedContacts, network.columba.app.ui.model.SharingDuration.INDEFINITE) }

            assertTrue("startSharing with single contact should complete successfully", result.isSuccess)
            verify {
                locationSharingManager.startSharing(
                    listOf("single_hash"),
                    mapOf("single_hash" to "Single Contact"),
                    network.columba.app.ui.model.SharingDuration.INDEFINITE,
                )
            }
        }

    // ===== stopSharing Tests =====

    @Test
    fun `stopSharing without parameter stops all sharing`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result = runCatching { viewModel.stopSharing() }

            assertTrue("stopSharing should complete successfully", result.isSuccess)
            verify {
                locationSharingManager.stopSharing(null)
            }
        }

    @Test
    fun `stopSharing with destinationHash stops specific session`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result = runCatching { viewModel.stopSharing("specific_hash") }

            assertTrue("stopSharing with specific hash should complete successfully", result.isSuccess)
            verify {
                locationSharingManager.stopSharing("specific_hash")
            }
        }

    @Test
    fun `stopSharing called multiple times calls manager each time`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result1 = runCatching { viewModel.stopSharing("hash1") }
            val result2 = runCatching { viewModel.stopSharing("hash2") }
            val result3 = runCatching { viewModel.stopSharing() }

            assertTrue("First stopSharing should complete successfully", result1.isSuccess)
            assertTrue("Second stopSharing should complete successfully", result2.isSuccess)
            assertTrue("Third stopSharing should complete successfully", result3.isSuccess)
            verify(exactly = 1) { locationSharingManager.stopSharing("hash1") }
            verify(exactly = 1) { locationSharingManager.stopSharing("hash2") }
            verify(exactly = 1) { locationSharingManager.stopSharing(null) }
        }

    // ===== deleteMarker Tests =====

    @Test
    fun `deleteMarker removes marker from state`() =
        runTest {
            // Set up a location that will produce a marker
            val locationsFlow =
                MutableStateFlow(
                    listOf(
                        ReceivedLocationEntity(
                            id = "loc1",
                            senderHash = "stale_hash",
                            latitude = 37.7749,
                            longitude = -122.4194,
                            accuracy = 10f,
                            timestamp = System.currentTimeMillis(),
                            expiresAt = null,
                            receivedAt = System.currentTimeMillis(),
                        ),
                    ),
                )
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "stale_hash",
                        displayName = "Stale Contact",
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns locationsFlow
            coEvery { receivedLocationDao.deleteLocationsForSender(any()) } coAnswers {
                // Simulate the DB deletion by clearing the flow
                locationsFlow.value = emptyList()
            }

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                // Marker should be present initially
                val initial = awaitItem()
                assertEquals(1, initial.contactMarkers.size)
                assertEquals("stale_hash", initial.contactMarkers[0].destinationHash)

                // Delete the marker
                viewModel.deleteMarker("stale_hash")

                // Marker should be removed from state
                val updated = awaitItem()
                assertTrue(updated.contactMarkers.isEmpty())
            }
        }

    // ===== sharing state updates Tests =====

    @Test
    fun `isSharing state updates from locationSharingManager`() =
        runTest {
            val isSharingFlow = MutableStateFlow(false)
            every { locationSharingManager.isSharing } returns isSharingFlow

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val initial = awaitItem()
                assertFalse(initial.isSharing)

                isSharingFlow.value = true

                val updated = awaitItem()
                assertTrue(updated.isSharing)
            }
        }

    @Test
    fun `activeSessions state updates from locationSharingManager`() =
        runTest {
            val sessionsFlow = MutableStateFlow<List<network.columba.app.service.SharingSession>>(emptyList())
            every { locationSharingManager.activeSessions } returns sessionsFlow

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val initial = awaitItem()
                assertTrue(initial.activeSessions.isEmpty())

                val newSessions =
                    listOf(
                        network.columba.app.service.SharingSession(
                            destinationHash = "hash1",
                            displayName = "Alice",
                            startTime = System.currentTimeMillis(),
                            endTime = System.currentTimeMillis() + 3600_000L,
                        ),
                    )
                sessionsFlow.value = newSessions

                val updated = awaitItem()
                assertEquals(1, updated.activeSessions.size)
                assertEquals("hash1", updated.activeSessions[0].destinationHash)
            }
        }

    // ===== Display name fallback Tests =====

    @Test
    fun `markers use announce peerName when not in contacts`() =
        runTest {
            val announces =
                listOf(
                    MapAnnounceLookup(
                        destinationHash = "hash1",
                        peerName = "Announce Name",
                        publicKey = ByteArray(64),
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            // Empty contacts - no match
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(announces)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                assertEquals(UiMessage.Raw("Announce Name"), state.contactMarkers[0].displayName)
            }
        }

    @Test
    fun `markers fall back to truncated hash when no name found`() =
        runTest {
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "abcdefgh12345678",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            // No contacts or announces
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(emptyList())
        every { conversationDao.getAllPeerNameLookups() } returns flowOf(emptyList())

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                // Falls back to first 8 characters of hash
                // Fallback formatter changed to `Peer ABCDEFGH` (uppercase,
                // matching PeerNameResolver.formatHashAsFallback) — reads
                // less like a stray hash leak in the marker label.
                assertEquals(
                    UiMessage.Text(R.string.map_marker_peer_fallback, listOf("ABCDEFGH")),
                    state.contactMarkers[0].displayName,
                )
            }
        }

    @Test
    fun `markers prefer contacts over announces for display name`() =
        runTest {
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "Contact Name",
                    ),
                )
            val announces =
                listOf(
                    MapAnnounceLookup(
                        destinationHash = "hash1",
                        peerName = "Announce Name",
                        publicKey = ByteArray(64),
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(announces)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                // Contact name takes priority
                assertEquals(UiMessage.Raw("Contact Name"), state.contactMarkers[0].displayName)
            }
        }

    // ===== Icon appearance in ContactMarker Tests =====

    @Test
    fun `markers include icon appearance from announces`() =
        runTest {
            val announces =
                listOf(
                    MapAnnounceLookup(
                        destinationHash = "hash1",
                        peerName = "Test User",
                        publicKey = ByteArray(64) { it.toByte() },
                        iconName = "account",
                        iconForegroundColor = "FFFFFF",
                        iconBackgroundColor = "1E88E5",
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(announces)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                val marker = state.contactMarkers[0]
                assertEquals("account", marker.iconName)
                assertEquals("FFFFFF", marker.iconForegroundColor)
                assertEquals("1E88E5", marker.iconBackgroundColor)
                assertNotNull(marker.publicKey)
            }
        }

    @Test
    fun `markers have null icon fields when announce has no icon`() =
        runTest {
            val announces =
                listOf(
                    MapAnnounceLookup(
                        destinationHash = "hash1",
                        peerName = "Test User",
                        publicKey = ByteArray(64),
                        // No icon set - peer_icons table has no entry for this peer
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            every { contactRepository.getEnrichedContacts() } returns flowOf(emptyList())
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(announces)

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                val marker = state.contactMarkers[0]
                assertNull(marker.iconName)
                assertNull(marker.iconForegroundColor)
                assertNull(marker.iconBackgroundColor)
            }
        }

    @Test
    fun `markers have null icon fields when no announce found`() =
        runTest {
            val contacts =
                listOf(
                    TestFactories.createEnrichedContact(
                        destinationHash = "hash1",
                        displayName = "Contact Name",
                    ),
                )
            val receivedLocations =
                listOf(
                    ReceivedLocationEntity(
                        id = "loc1",
                        senderHash = "hash1",
                        latitude = 37.7749,
                        longitude = -122.4194,
                        accuracy = 10f,
                        timestamp = System.currentTimeMillis(),
                        expiresAt = null,
                        receivedAt = System.currentTimeMillis(),
                    ),
                )
            // Contact exists but no announce with icon (peer_icons table has no entry)
            every { contactRepository.getEnrichedContacts() } returns flowOf(contacts)
            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns flowOf(receivedLocations)
            every { announceDao.getAnnouncesForLocationSenders() } returns flowOf(emptyList())
        every { conversationDao.getAllPeerNameLookups() } returns flowOf(emptyList())

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            viewModel.state.test {
                val state = awaitItem()
                assertEquals(1, state.contactMarkers.size)
                val marker = state.contactMarkers[0]
                assertNull(marker.iconName)
                assertNull(marker.iconForegroundColor)
                assertNull(marker.iconBackgroundColor)
                assertNull(marker.publicKey)
            }
        }

    // ========== Location Permission Sheet Dismissal Tests ==========

    @Test
    fun `initial state has permission sheet not dismissed`() =
        runTest {
            every { settingsRepository.hasDismissedLocationPermissionSheetFlow } returns flowOf(false)
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.hasUserDismissedPermissionSheet)
            }
        }

    @Test
    fun `state reflects dismissed permission sheet from SavedStateHandle`() =
        runTest {
            // Given: SavedStateHandle has sheet dismissed state set to true
            savedStateHandle["hasUserDismissedPermissionSheet"] = true

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.state.test {
                val state = awaitItem()
                assertTrue(state.hasUserDismissedPermissionSheet)
            }
        }

    @Test
    fun `dismissLocationPermissionSheet calls settingsRepository and updates SavedStateHandle`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.dismissLocationPermissionSheet()

            // Verify state is updated immediately
            assertTrue(viewModel.state.value.hasUserDismissedPermissionSheet)
            // Verify SavedStateHandle is updated
            assertTrue(savedStateHandle.get<Boolean>("hasUserDismissedPermissionSheet") == true)
            // Verify DataStore is also updated (for MainActivity reset logic)
            coVerify { settingsRepository.markLocationPermissionSheetDismissed() }
        }

    @Test
    fun `permission sheet dismissed state survives ViewModel recreation via SavedStateHandle`() =
        runTest {
            // Given: A ViewModel where the user dismissed the permission sheet
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            viewModel.dismissLocationPermissionSheet()

            // Verify sheet is dismissed
            assertTrue(viewModel.state.value.hasUserDismissedPermissionSheet)

            // When: ViewModel is recreated with the same SavedStateHandle (simulates tab switch)
            val viewModel2 =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Then: Permission sheet should still be dismissed
            viewModel2.state.test {
                val state = awaitItem()
                assertTrue(
                    "Permission sheet dismissed state should survive ViewModel recreation",
                    state.hasUserDismissedPermissionSheet,
                )
            }
        }

    // ========== enableHttp Tests ==========

    @Test
    fun `enableHttp clears download flag and enables HTTP`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result = runCatching { viewModel.enableHttp() }

            assertTrue("enableHttp should complete successfully", result.isSuccess)
            // Verify it clears the download flag and enables HTTP
            coVerify { settingsRepository.setHttpEnabledForDownload(false) }
            coVerify { mapTileSourceManager.setHttpEnabled(true) }
        }

    @Test
    fun `enableHttp triggers map style refresh`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            val result = runCatching { viewModel.enableHttp() }

            assertTrue("enableHttp should complete successfully", result.isSuccess)
            // Verify getMapStyle is called (initial + after enableHttp)
            coVerify(atLeast = 2) { mapTileSourceManager.getMapStyle(any(), any()) }
        }

    // ========== httpEnabledFlow observer Tests ==========

    @Test
    fun `httpEnabledFlow changes trigger map style refresh`() =
        runTest {
            val httpEnabledFlow = MutableStateFlow(true)
            every { mapTileSourceManager.httpEnabledFlow } returns httpEnabledFlow

            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Change HTTP enabled state
            val result = runCatching { httpEnabledFlow.value = false }

            assertTrue("Changing httpEnabledFlow should complete successfully", result.isSuccess)
            // Verify getMapStyle was called multiple times (initial + after flow change)
            coVerify(atLeast = 2) { mapTileSourceManager.getMapStyle(any(), any()) }
        }

    // ========== Permission Card Dismissed State Persistence Tests (Issue #342) ==========

    @Test
    fun `permission card dismissed state survives ViewModel recreation via SavedStateHandle`() =
        runTest {
            // Given: A ViewModel where the user dismissed the permission card
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            viewModel.dismissPermissionCard()

            // Verify card is dismissed
            assertTrue(viewModel.state.value.isPermissionCardDismissed)

            // When: ViewModel is recreated with the same SavedStateHandle (simulates tab switch)
            val viewModel2 =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Then: Permission card should still be dismissed
            viewModel2.state.test {
                val state = awaitItem()
                assertTrue(
                    "Permission card dismissed state should survive ViewModel recreation (issue #342)",
                    state.isPermissionCardDismissed,
                )
            }
        }

    @Test
    fun `permission card dismissed state is false with fresh SavedStateHandle`() =
        runTest {
            // Given: A fresh SavedStateHandle (simulates fresh app launch)
            val freshHandle = SavedStateHandle()

            // When: ViewModel is created
            viewModel =
                MapViewModel(
                    freshHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Then: Permission card should NOT be dismissed
            viewModel.state.test {
                val state = awaitItem()
                assertFalse(state.isPermissionCardDismissed)
            }
        }

    @Test
    fun `permission card dismissed state does not leak between different SavedStateHandles`() =
        runTest {
            // Given: First ViewModel dismisses the card
            val handle1 = SavedStateHandle()
            val vm1 =
                MapViewModel(
                    handle1,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )
            vm1.dismissPermissionCard()
            assertTrue(vm1.state.value.isPermissionCardDismissed)

            // When: A completely separate ViewModel is created with a different handle
            val handle2 = SavedStateHandle()
            val vm2 =
                MapViewModel(
                    handle2,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            // Then: The second ViewModel should NOT have the card dismissed
            assertFalse(vm2.state.value.isPermissionCardDismissed)
        }

    // ========== Pending Focus Tests ==========

    @Test
    fun `pendingFocusContact is initially null`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            assertNull(viewModel.pendingFocusContact.value)
        }

    @Test
    fun `focusOnContact sets pendingFocusContact`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.focusOnContact("abc123")

            assertEquals("abc123", viewModel.pendingFocusContact.value)
        }

    @Test
    fun `consumePendingFocus clears pendingFocusContact`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.focusOnContact("abc123")
            assertEquals("abc123", viewModel.pendingFocusContact.value)

            viewModel.consumePendingFocus()
            assertNull(viewModel.pendingFocusContact.value)
        }

    @Test
    fun `focusOnContact overwrites previous pending focus`() =
        runTest {
            viewModel =
                MapViewModel(
                    savedStateHandle,
                    contactRepository,
                    receivedLocationDao,
                    locationSharingManager,
                    announceDao,
                    conversationDao,
                    settingsRepository,
                    mapTileSourceManager,
                    telemetryCollectorManager,
                    offlineMapRegionRepository,
                    reticulumProtocol,
                    interfaceFirstSeenDao,
                )

            viewModel.focusOnContact("first")
            viewModel.focusOnContact("second")

            assertEquals("second", viewModel.pendingFocusContact.value)
        }

    @Test
    fun `disabled periodic refresh does not poll when map owner resumes`() =
        runTest {
            MapViewModel.enablePeriodicRefresh = false
            viewModel = createViewModel()

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()

            val state = viewModel.state.value
            assertTrue(state.contactMarkersReady)
            assertTrue(state.contactMarkers.isEmpty())
            assertFalse(state.isLoading)
            coVerify(exactly = 0) { reticulumProtocol.getDiscoveredInterfaces() }
        }

    @Test
    fun `hidden map has zero marker subscriptions and ignores announcements`() =
        runTest {
            val locationsSource = MutableStateFlow(listOf(receivedLocation("hash1")))
            val contactsSource = MutableStateFlow(listOf(testContact("hash1", "Alice")))
            val announcesSource = MutableStateFlow(emptyList<MapAnnounceLookup>())
            val conversationSource = MutableStateFlow(emptyList<ConversationPeerNameLookup>())
            val locationActive = AtomicInteger()
            val contactActive = AtomicInteger()
            val announceActive = AtomicInteger()
            val conversationActive = AtomicInteger()
            val announceEmissions = AtomicInteger()

            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns
                trackedActiveFlow(locationsSource, locationActive)
            every { contactRepository.getEnrichedContacts() } returns
                trackedActiveFlow(contactsSource, contactActive)
            every { announceDao.getAnnouncesForLocationSenders() } returns
                trackedActiveFlow(announcesSource, announceActive, announceEmissions)
            every { conversationDao.getAllPeerNameLookups() } returns
                trackedActiveFlow(conversationSource, conversationActive)

            viewModel = createViewModel()
            runCurrent()

            assertEquals(0, locationActive.get())
            assertEquals(0, contactActive.get())
            assertEquals(0, announceActive.get())
            assertEquals(0, conversationActive.get())
            assertEquals(0, announceEmissions.get())
            val stateBeforeAnnounces = viewModel.state.value
            assertTrue(stateBeforeAnnounces.contactMarkers.isEmpty())
            assertFalse(stateBeforeAnnounces.contactMarkersReady)

            repeat(100) { index ->
                announcesSource.value =
                    listOf(
                        testAnnounce("unrelated-$index", "Peer $index"),
                    )
            }
            runCurrent()

            assertEquals(0, locationActive.get())
            assertEquals(0, announceActive.get())
            assertEquals(0, announceEmissions.get())
            val stateAfterAnnounces = viewModel.state.value
            assertTrue(stateAfterAnnounces.contactMarkers.isEmpty())
            assertFalse(stateAfterAnnounces.contactMarkersReady)
        }

    @Test
    fun `resumed owners share one session and last pause cancels subscriptions`() =
        runTest {
            val locationsSource = MutableStateFlow(listOf(receivedLocation("hash1")))
            val contactsSource = MutableStateFlow(listOf(testContact("hash1", "Alice")))
            val announcesSource = MutableStateFlow(emptyList<MapAnnounceLookup>())
            val conversationSource = MutableStateFlow(emptyList<ConversationPeerNameLookup>())
            val locationActive = AtomicInteger()
            val contactActive = AtomicInteger()
            val announceActive = AtomicInteger()
            val conversationActive = AtomicInteger()

            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns
                trackedActiveFlow(locationsSource, locationActive)
            every { contactRepository.getEnrichedContacts() } returns
                trackedActiveFlow(contactsSource, contactActive)
            every { announceDao.getAnnouncesForLocationSenders() } returns
                trackedActiveFlow(announcesSource, announceActive)
            every { conversationDao.getAllPeerNameLookups() } returns
                trackedActiveFlow(conversationSource, conversationActive)

            viewModel = createViewModel()
            runCurrent()
            assertEquals(0, locationActive.get())
            assertEquals(0, announceActive.get())

            viewModel.setPollingOwnerResumed("MAP", true)
            viewModel.setPollingOwnerResumed("MAP_FOCUS", true)
            runCurrent()

            assertEquals(1, locationActive.get())
            assertEquals(1, contactActive.get())
            assertEquals(1, announceActive.get())
            assertEquals(1, conversationActive.get())
            assertTrue(viewModel.state.value.contactMarkersReady)
            assertEquals(1, viewModel.state.value.contactMarkers.size)

            // Disposing either owner leaves the other resumed with the same single session.
            viewModel.setPollingOwnerResumed("MAP", false)
            runCurrent()
            assertEquals(1, locationActive.get())
            assertEquals(1, announceActive.get())
            assertTrue(viewModel.state.value.contactMarkersReady)

            contactsSource.value = listOf(testContact("hash1", "Alice Updated"))
            runCurrent()
            val updatedMarkers = viewModel.state.value.contactMarkers
            val updatedMarker = updatedMarkers.single()
            assertEquals(UiMessage.Raw("Alice Updated"), updatedMarker.displayName)

            // Last pause cancels every active DAO subscription and resets readiness.
            viewModel.setPollingOwnerResumed("MAP_FOCUS", false)
            runCurrent()
            assertEquals(0, locationActive.get())
            assertEquals(0, contactActive.get())
            assertEquals(0, announceActive.get())
            assertEquals(0, conversationActive.get())
            assertFalse(viewModel.state.value.contactMarkersReady)
        }

    @Test
    fun `visible empty map skips enrichment until locations arrive and cancels on deletion`() =
        runTest {
            val locationsSource = MutableStateFlow(emptyList<ReceivedLocationEntity>())
            val contactsSource = MutableStateFlow(listOf(testContact("hash1", "Alice")))
            val announcesSource = MutableStateFlow(emptyList<MapAnnounceLookup>())
            val conversationSource = MutableStateFlow(emptyList<ConversationPeerNameLookup>())
            val locationActive = AtomicInteger()
            val contactActive = AtomicInteger()
            val announceActive = AtomicInteger()
            val conversationActive = AtomicInteger()

            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns
                trackedActiveFlow(locationsSource, locationActive)
            every { contactRepository.getEnrichedContacts() } returns
                trackedActiveFlow(contactsSource, contactActive)
            every { announceDao.getAnnouncesForLocationSenders() } returns
                trackedActiveFlow(announcesSource, announceActive)
            every { conversationDao.getAllPeerNameLookups() } returns
                trackedActiveFlow(conversationSource, conversationActive)

            viewModel = createViewModel()
            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            assertEquals(1, locationActive.get())
            assertEquals(1, contactActive.get())
            assertEquals(0, announceActive.get())
            assertEquals(0, conversationActive.get())
            val emptyState = viewModel.state.value
            assertTrue(emptyState.contactMarkers.isEmpty())
            assertFalse(emptyState.isLoading)
            assertTrue(emptyState.contactMarkersReady)

            // First location starts enrichment.
            locationsSource.value = listOf(receivedLocation("hash1", latitude = 37.7))
            runCurrent()
            assertEquals(1, announceActive.get())
            assertEquals(1, conversationActive.get())
            val firstMarkers = viewModel.state.value.contactMarkers
            val first = firstMarkers.single()
            assertEquals(UiMessage.Raw("Alice"), first.displayName)
            assertEquals(37.7, first.latitude, 0.0001)
            assertEquals(MarkerState.FRESH, first.state)

            // Repeated coordinates update markers without multiplying subscriptions.
            locationsSource.value = listOf(receivedLocation("hash1", latitude = 38.5))
            runCurrent()
            assertEquals(1, locationActive.get())
            assertEquals(1, announceActive.get())
            assertEquals(1, conversationActive.get())
            val coordinateMarkers = viewModel.state.value.contactMarkers
            val coordinateMarker = coordinateMarkers.single()
            assertEquals(38.5, coordinateMarker.latitude, 0.0001)

            // New announce icon and renamed contact update the visible marker.
            announcesSource.value = listOf(testAnnounce("hash1", "Bob", iconName = "car"))
            runCurrent()
            val iconMarkers = viewModel.state.value.contactMarkers
            val iconMarker = iconMarkers.single()
            assertEquals("car", iconMarker.iconName)
            assertEquals(1, announceActive.get())

            contactsSource.value = listOf(testContact("hash1", "Renamed Alice"))
            runCurrent()
            val renamedMarkers = viewModel.state.value.contactMarkers
            val renamedMarker = renamedMarkers.single()
            assertEquals(UiMessage.Raw("Renamed Alice"), renamedMarker.displayName)
            assertEquals(1, announceActive.get())

            // Last deletion clears markers and cancels enrichment.
            locationsSource.value = emptyList()
            runCurrent()
            assertEquals(0, announceActive.get())
            assertEquals(0, conversationActive.get())
            assertEquals(1, locationActive.get())
            val deletedState = viewModel.state.value
            assertTrue(deletedState.contactMarkers.isEmpty())
            assertTrue(deletedState.contactMarkersReady)
        }

    @Test
    fun `visible markers preserve appearance precedence mixed-case lookup expiry filtering and dedup`() =
        runTest {
            val now = System.currentTimeMillis()
            val locationsSource =
                MutableStateFlow(
                    listOf(
                        // Latest timestamp wins dedup within case-insensitive sender group.
                        receivedLocation(
                            senderHash = "ABCDEF12",
                            timestamp = now,
                            appearanceJson =
                                """{"icon_name":"telemetry","foreground_color":"111111","background_color":"222222"}""",
                        ),
                        receivedLocation(
                            senderHash = "abcdef12",
                            latitude = 40.0,
                            timestamp = now - 1_000L,
                        ),
                        receivedLocation(
                            senderHash = "FEDCBA98",
                            timestamp = now,
                        ),
                        receivedLocation(
                            senderHash = "HASH1234",
                            timestamp = now,
                        ),
                        // Expired past grace period must be filtered out.
                        receivedLocation(
                            senderHash = "expiredHash",
                            timestamp = now - 2 * 3_600_000L,
                            expiresAt = now - 2 * 3_600_000L,
                        ),
                    ),
                )
            val contactsSource =
                MutableStateFlow(
                    listOf(
                        testContact("abcdef12", "Mixed Contact"),
                    ),
                )
            val announcesSource =
                MutableStateFlow(
                    listOf(
                        testAnnounce("AbCdEf12", "Announced Peer", iconName = "announce"),
                        testAnnounce("fedcba98", "", iconName = "announce-icon"),
                    ),
                )
            val conversationSource =
                MutableStateFlow(
                    listOf(
                        ConversationPeerNameLookup("fedcba98", "Conversation Peer"),
                    ),
                )

            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns locationsSource
            every { contactRepository.getEnrichedContacts() } returns contactsSource
            every { announceDao.getAnnouncesForLocationSenders() } returns announcesSource
            every { conversationDao.getAllPeerNameLookups() } returns conversationSource

            viewModel = createViewModel()
            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            val markers = viewModel.state.value.contactMarkers
            val markersByHash = markers.associateBy { it.destinationHash.lowercase() }
            assertEquals(3, markersByHash.size)
            assertFalse(markersByHash.containsKey("expiredhash"))

            val mixed = markersByHash.getValue("abcdef12")
            assertEquals("ABCDEF12", mixed.destinationHash)
            assertEquals(UiMessage.Raw("Mixed Contact"), mixed.displayName)
            assertEquals("telemetry", mixed.iconName)
            assertEquals("111111", mixed.iconForegroundColor)
            assertEquals("222222", mixed.iconBackgroundColor)
            assertEquals(37.7749, mixed.latitude, 0.0001)
            assertNotNull(mixed.publicKey)

            val conversation = markersByHash.getValue("fedcba98")
            assertEquals(UiMessage.Raw("Conversation Peer"), conversation.displayName)
            assertEquals("announce-icon", conversation.iconName)

            val fallback = markersByHash.getValue("hash1234")
            assertEquals(
                UiMessage.Text(R.string.map_marker_peer_fallback, listOf("HASH1234")),
                fallback.displayName,
            )
        }

    @Test
    fun `resume reads fresh room data after hidden peer changes and restarts readiness`() =
        runTest {
            val locationsSource =
                MutableStateFlow(listOf(receivedLocation("hash1"), receivedLocation("hash2")))
            val contactsSource =
                MutableStateFlow(
                    listOf(
                        testContact("hash1", "Alice"),
                        testContact("hash2", "Bob"),
                    ),
                )
            val announcesSource = MutableStateFlow(emptyList<MapAnnounceLookup>())
            val conversationSource = MutableStateFlow(emptyList<ConversationPeerNameLookup>())
            val announceActive = AtomicInteger()

            every { receivedLocationDao.getLatestLocationsPerSenderUnfiltered() } returns locationsSource
            every { contactRepository.getEnrichedContacts() } returns contactsSource
            every { announceDao.getAnnouncesForLocationSenders() } returns
                trackedActiveFlow(announcesSource, announceActive)
            every { conversationDao.getAllPeerNameLookups() } returns conversationSource

            viewModel = createViewModel()
            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()

            assertEquals(2, viewModel.state.value.contactMarkers.size)
            assertTrue(viewModel.state.value.contactMarkersReady)
            // Read back from the visible session's first fresh marker result.

            // Hide the map and change peers while closed.
            viewModel.setPollingOwnerResumed("MAP", false)
            runCurrent()
            assertFalse(viewModel.state.value.contactMarkersReady)
            contactsSource.value =
                listOf(
                    testContact("hash1", "Alice Renamed"),
                    testContact("hash3", "Carol"),
                )
            locationsSource.value = listOf(receivedLocation("hash1"), receivedLocation("hash3"))
            announcesSource.value = listOf(testAnnounce("hash3", "Bob Announce", iconName = "icon3"))
            runCurrent()
            assertEquals(0, announceActive.get())

            // Resume reads current Room-backed flows immediately, even without new announces.
            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()
            assertEquals(1, announceActive.get())
            assertTrue(viewModel.state.value.contactMarkersReady)

            val resumedMarkers = viewModel.state.value.contactMarkers
            val resumedByHash = resumedMarkers.associateBy { it.destinationHash.lowercase() }
            assertEquals(setOf("hash1", "hash3"), resumedByHash.keys)
            val hash1Marker = resumedByHash.getValue("hash1")
            assertEquals(UiMessage.Raw("Alice Renamed"), hash1Marker.displayName)
            val hash3Marker = resumedByHash.getValue("hash3")
            assertEquals(UiMessage.Raw("Carol"), hash3Marker.displayName)
            assertEquals("icon3", hash3Marker.iconName)

            // Pause and resume an unchanged marker list: readiness still cycles so focus retries.
            viewModel.setPollingOwnerResumed("MAP", false)
            runCurrent()
            assertFalse(viewModel.state.value.contactMarkersReady)
            val snapshot = viewModel.state.value.contactMarkers

            viewModel.setPollingOwnerResumed("MAP", true)
            runCurrent()
            assertTrue(viewModel.state.value.contactMarkersReady)
            val resumedUnchanged = viewModel.state.value.contactMarkers
            assertEquals(snapshot, resumedUnchanged)
        }

    private fun createViewModel(): MapViewModel =
        MapViewModel(
            savedStateHandle,
            contactRepository,
            receivedLocationDao,
            locationSharingManager,
            announceDao,
            conversationDao,
            settingsRepository,
            mapTileSourceManager,
            telemetryCollectorManager,
            offlineMapRegionRepository,
            reticulumProtocol,
            interfaceFirstSeenDao,
        )

    private fun <T> trackedActiveFlow(
        source: Flow<T>,
        active: AtomicInteger,
        emissions: AtomicInteger? = null,
    ): Flow<T> =
        flow {
            active.incrementAndGet()
            try {
                source.collect { value ->
                    emissions?.incrementAndGet()
                    emit(value)
                }
            } finally {
                active.decrementAndGet()
            }
        }

    private fun receivedLocation(
        senderHash: String,
        latitude: Double = 37.7749,
        longitude: Double = -122.4194,
        timestamp: Long = System.currentTimeMillis(),
        expiresAt: Long? = null,
        appearanceJson: String? = null,
    ) = ReceivedLocationEntity(
        id = "loc-$senderHash-$latitude-$longitude",
        senderHash = senderHash,
        latitude = latitude,
        longitude = longitude,
        accuracy = 10f,
        timestamp = timestamp,
        expiresAt = expiresAt,
        receivedAt = timestamp,
        appearanceJson = appearanceJson,
    )

    private fun testContact(
        destinationHash: String,
        displayName: String,
    ): EnrichedContact =
        TestFactories.createEnrichedContact(
            destinationHash = destinationHash,
            displayName = displayName,
        )

    private fun testAnnounce(
        destinationHash: String,
        peerName: String,
        iconName: String? = null,
    ): MapAnnounceLookup =
        MapAnnounceLookup(
            destinationHash = destinationHash,
            peerName = peerName,
            publicKey = ByteArray(32),
            iconName = iconName,
        )

    // Helper function to create mock Location
    // Location is an Android framework class that requires relaxed mocking
    @Suppress("NoRelaxedMocks")
    private fun createMockLocation(
        lat: Double,
        lng: Double,
    ): Location {
        val location = mockk<Location>(relaxed = true)
        every { location.latitude } returns lat
        every { location.longitude } returns lng
        return location
    }
}
