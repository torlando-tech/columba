package network.columba.app.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import android.os.Looper
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.OnCompleteListener
import com.google.android.gms.tasks.Task
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.unmockkConstructor
import io.mockk.unmockkObject
import io.mockk.unmockkStatic
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.dao.ReceivedLocationDao
import network.columba.app.data.db.entity.ReceivedLocationEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.domain.util.HexCodec
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.LocationTelemetry
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.ui.model.SharingDuration
import network.columba.app.util.LocationCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LocationSharingManagerTest {
    private val contactA = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
    private val contactB = "b1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
    private val baseTimeMs = 1_000_000L

    private lateinit var mockContext: Context
    private lateinit var mockRnsLxmf: RnsLxmf
    private lateinit var mockRnsTelemetry: RnsTelemetry
    private lateinit var mockDao: ReceivedLocationDao
    private lateinit var mockSettings: SettingsRepository
    private lateinit var mockIdentityRepository: IdentityRepository
    private lateinit var clock: SharingMutableClock
    private var locationServicesMocked = false
    private val gmsTasks = ArrayDeque<ControlledGmsTask>()
    private val gmsRequestedCallbacks = mutableListOf<LocationCallback>()
    private val gmsRemovedCallbacks = mutableListOf<LocationCallback>()

    private val incomingTelemetryFlow = kotlinx.coroutines.flow.MutableSharedFlow<LocationTelemetry>(extraBufferCapacity = 10)
    private val precisionRadiusFlow = kotlinx.coroutines.flow.MutableStateFlow(0)
    private val locationSharingEnabledFlow = kotlinx.coroutines.flow.MutableStateFlow(true)
    private val platformRegistrations = mutableListOf<SharingPlatformRegistration>()
    private val platformCallbacks = mutableMapOf<LocationListener, (Location) -> Unit>()
    private val removedListeners = mutableListOf<LocationListener>()
    private val sentTelemetry = mutableListOf<SentTelemetry>()
    private val insertedLocations = mutableListOf<ReceivedLocationEntity>()
    private var nextPlatformFailure: Throwable? = null
    private var lastKnownLocation: Location? = null
    private var cleanupCount = 0
    private var identityGate: CompletableDeferred<Unit>? = null

    @Suppress("NoRelaxedMocks") // Android Context requires relaxed mock
    @Before
    fun setup() {
        mockContext = mockk(relaxed = true)
        mockRnsLxmf = mockk()
        mockRnsTelemetry = mockk()
        mockDao = mockk()
        mockSettings = mockk()
        mockIdentityRepository = mockk()

        every { mockSettings.locationPrecisionRadiusFlow } returns precisionRadiusFlow
        every { mockSettings.locationSharingEnabledFlow } returns locationSharingEnabledFlow
        coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null

        every { mockRnsTelemetry.locationTelemetryFlow } returns incomingTelemetryFlow
        coEvery { mockRnsLxmf.getLxmfIdentity() } coAnswers {
            val gate = identityGate
            if (gate != null) {
                identityGate = null
                gate.await()
            }
            Result.success(
                Identity(
                    hash = ByteArray(16) { 0x01 },
                    publicKey = ByteArray(32) { 0x02 },
                    privateKey = null,
                ),
            )
        }
        coEvery { mockRnsTelemetry.sendLocationTelemetry(any(), any(), any(), any()) } coAnswers {
            sentTelemetry +=
                SentTelemetry(
                    destinationHex = HexCodec.encode(firstArg()),
                    telemetry = secondArg(),
                )
            Result.success(
                MessageReceipt(
                    messageHash = ByteArray(16) { 0x11 },
                    timestamp = clock.millis(),
                    destinationHash = ByteArray(16) { 0x22 },
                ),
            )
        }

        coEvery { mockDao.insert(any()) } answers {
            insertedLocations += firstArg<ReceivedLocationEntity>()
        }
        coEvery { mockDao.deleteExpiredLocations(any()) } answers {
            cleanupCount++
            Unit
        }
        coEvery { mockDao.deleteLocationsForSender(any()) } just Runs
        coEvery { mockDao.getLatestLocationForSender(any()) } returns null

        mockkObject(LocationCompat)
        every { LocationCompat.isPlayServicesAvailable(any()) } returns false
        every { LocationCompat.getLastKnownLocation(any()) } answers { lastKnownLocation }
        every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
            val failure = nextPlatformFailure
            if (failure != null) {
                nextPlatformFailure = null
                throw failure
            }
            val intervalMs = secondArg<Long>()
            val callback = thirdArg<(Location) -> Unit>()
            val listener = mockk<LocationListener>(relaxed = true)
            platformRegistrations += SharingPlatformRegistration(listener, intervalMs)
            platformCallbacks[listener] = callback
            listener
        }
        every { LocationCompat.removeLocationUpdates(any(), any()) } answers {
            removedListeners += secondArg<LocationListener>()
        }
        every { LocationCompat.getCurrentLocation(any(), any(), any()) } answers {
            val callback = thirdArg<(Location?) -> Unit>()
            callback(null)
        }
    }

    @After
    fun tearDown() {
        if (locationServicesMocked) {
            unmockkStatic(LocationServices::class)
            locationServicesMocked = false
        }
        unmockkObject(LocationCompat)
    }

    private fun installClock(scheduler: TestCoroutineScheduler): SharingMutableClock {
        val mutableClock = SharingMutableClock(baseTimeMs - scheduler.currentTime)
        mutableClock.scheduler = scheduler
        clock = mutableClock
        return mutableClock
    }

    @Suppress("NoRelaxedMocks") // Play Services provider and Task need relaxed mocks
    private fun controlledGmsTask(
        success: Boolean,
        failure: Exception? = null,
    ): ControlledGmsTask {
        val task = mockk<Task<Void>>(relaxed = true)
        var listener: OnCompleteListener<Void>? = null
        every { task.isSuccessful } returns success
        every { task.exception } returns failure
        every { task.addOnCompleteListener(any<OnCompleteListener<Void>>()) } answers {
            listener = firstArg()
            task
        }
        return ControlledGmsTask(task) { listener?.onComplete(task) }
    }

    @Suppress("NoRelaxedMocks") // Play Services provider needs a relaxed mock
    private fun installGmsClient(vararg tasks: ControlledGmsTask) {
        gmsTasks.addAll(tasks)
        every { LocationCompat.isPlayServicesAvailable(any()) } returns true
        val client = mockk<FusedLocationProviderClient>(relaxed = true)
        mockkStatic(LocationServices::class)
        locationServicesMocked = true
        every { LocationServices.getFusedLocationProviderClient(any<Context>()) } returns client
        every { client.requestLocationUpdates(any<LocationRequest>(), any<LocationCallback>(), any<Looper>()) } answers {
            gmsRequestedCallbacks += secondArg<LocationCallback>()
            gmsTasks.removeFirst().task
        }
        every { client.removeLocationUpdates(any<LocationCallback>()) } answers {
            gmsRemovedCallbacks += firstArg<LocationCallback>()
            mockk<Task<Void>>(relaxed = true)
        }
        every { mockContext.mainLooper } returns mockk<Looper>(relaxed = true)
    }

    @Suppress("NoRelaxedMocks") // Models GMS callback registration completing after cancellation.
    private fun installGmsClientWithDeferredRegistration(task: ControlledGmsTask): () -> Unit {
        every { LocationCompat.isPlayServicesAvailable(any()) } returns true
        val client = mockk<FusedLocationProviderClient>(relaxed = true)
        mockkStatic(LocationServices::class)
        locationServicesMocked = true
        every { LocationServices.getFusedLocationProviderClient(any<Context>()) } returns client
        var pendingCallback: LocationCallback? = null
        var registered = false
        every { client.requestLocationUpdates(any<LocationRequest>(), any<LocationCallback>(), any<Looper>()) } answers {
            pendingCallback = secondArg()
            task.task
        }
        every { client.removeLocationUpdates(any<LocationCallback>()) } answers {
            if (registered) {
                gmsRemovedCallbacks += firstArg<LocationCallback>()
            }
            mockk<Task<Void>>(relaxed = true)
        }
        every { mockContext.mainLooper } returns mockk<Looper>(relaxed = true)
        return {
            val callback = pendingCallback ?: error("expected pending GMS callback")
            registered = true
            gmsRequestedCallbacks += callback
            task.complete()
        }
    }

    private fun createManager(scope: CoroutineScope): LocationSharingManager =
        LocationSharingManager(
            context = mockContext,
            rnsLxmf = mockRnsLxmf,
            rnsTelemetry = mockRnsTelemetry,
            receivedLocationDao = mockDao,
            settingsRepository = mockSettings,
            identityRepository = mockIdentityRepository,
            scope = scope,
            timeProvider = clock,
        )

    @Suppress("NoRelaxedMocks") // Android Location requires relaxed mocking
    private fun testLocation(): Location {
        val location = mockk<Location>(relaxed = true)
        every { location.latitude } returns 48.8566
        every { location.longitude } returns 2.3522
        every { location.accuracy } returns 5f
        every { location.time } returns clock.millis()
        return location
    }

    @Test
    fun `finite session expires strictly after endTime and stops last owner`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()

            assertEquals(1, platformRegistrations.size)
            val listener = platformRegistrations.single().listener
            val session = manager.activeSessions.value.single()
            assertEquals(baseTimeMs + 900_000L, session.endTime)
            assertTrue(events.filterIsInstance<SharingEvent.Started>().single().contactCount == 1)

            advanceTimeBy(900_000L)
            runCurrent()
            assertEquals("session remains active at exact endTime equality", 1, manager.activeSessions.value.size)
            assertTrue(removedListeners.isEmpty())
            assertTrue(events.none { it is SharingEvent.SessionsExpired })

            advanceTimeBy(1L)
            runCurrent()
            assertTrue(manager.activeSessions.value.isEmpty())
            assertFalse(manager.isSharing.value)
            assertEquals(listOf(listener), removedListeners)
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `indefinite session keeps sharing active without an expiry timer`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.INDEFINITE,
            )
            runCurrent()

            val session = manager.activeSessions.value.single()
            assertNull(session.endTime)
            assertEquals(1, platformRegistrations.size)

            advanceTimeBy(3_600_000L)
            runCurrent()
            assertEquals(1, manager.activeSessions.value.size)
            assertTrue(manager.isSharing.value)
            assertTrue(removedListeners.isEmpty())
            assertEquals(1, platformRegistrations.size)
            assertTrue(events.none { it is SharingEvent.SessionsExpired })
            assertTrue(cleanupCount >= 1)
        }

    @Test
    fun `session edits re-arm to the new earliest finite expiry`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            advanceTimeBy(300_000L)
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(2, manager.activeSessions.value.size)
            assertEquals(1, platformRegistrations.size)
            val sessionB = manager.activeSessions.value.first { it.destinationHash == contactB }
            assertEquals(baseTimeMs + 300_000L + 3_600_000L, sessionB.endTime)

            advanceTimeBy(600_001L)
            runCurrent()
            assertEquals(listOf(contactB), manager.activeSessions.value.map { it.destinationHash })
            assertTrue(removedListeners.isEmpty())
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )

            advanceTimeBy(2_999_999L)
            runCurrent()
            assertEquals("remaining session stays active at exact endTime equality", 1, manager.activeSessions.value.size)
            advanceTimeBy(1L)
            runCurrent()
            assertTrue(manager.activeSessions.value.isEmpty())
            assertFalse(manager.isSharing.value)
            assertEquals(1, removedListeners.size)
            assertEquals(
                listOf(1, 1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `concurrent expiry and explicit stop never restore a recipient`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            val sessions = manager.activeSessions.value
            clock.jumpWallClock(900_001L)

            runConcurrentExpiryMutation(
                manager = manager,
                sessions = sessions,
                onMutation = { manager.stopSharing(contactB) },
                runCurrentAction = { runCurrent() },
            )

            assertTrue(manager.activeSessions.value.isEmpty())
            assertFalse(manager.isSharing.value)
        }

    @Test
    fun `concurrent expiry and addition never discard a newly added recipient`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val sessions = manager.activeSessions.value
            clock.jumpWallClock(900_001L)
            val contactC = "c1c2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"

            runConcurrentExpiryMutation(
                manager = manager,
                sessions = sessions,
                onMutation = {
                    manager.startSharing(
                        contactHashes = listOf(contactC),
                        displayNames = mapOf(contactC to "Carol"),
                        duration = SharingDuration.ONE_HOUR,
                    )
                },
                runCurrentAction = { runCurrent() },
            )

            assertEquals(listOf(contactC), manager.activeSessions.value.map { it.destinationHash })
            assertTrue(manager.isSharing.value)
        }

    @Test
    fun `new finite share re-arms expiry when the exiting timer finishes late`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val exitingOwner = activeSessionExpiryOwner(manager)
            val exitingWorker = sessionExpiryJob(manager) ?: error("expected active expiry worker")
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )

            // The active worker was signalled instead of replaced; it stops without
            // cleanup before the newly committed finite session is reconciled.
            exitingWorker.cancel()
            runCurrent()
            finishSessionExpiryWorker(manager, exitingOwner)
            runCurrent()

            advanceTimeBy(900_001L)
            runCurrent()

            assertTrue(manager.activeSessions.value.isEmpty())
            assertFalse(manager.isSharing.value)
        }

    @Test
    fun `stopping finite session sends cease and re-arms expiry to the remaining owner`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(2, manager.activeSessions.value.size)
            assertEquals(1, platformRegistrations.size)
            val listener = platformRegistrations.single().listener

            manager.stopSharing(contactA)
            runCurrent()
            assertEquals(listOf(contactB), manager.activeSessions.value.map { it.destinationHash })
            assertEquals(1, sentTelemetry.size)
            assertTrue(sentTelemetry.single().telemetry.cease)
            assertEquals(contactA, sentTelemetry.single().destinationHex)
            assertEquals(
                listOf(SharingEvent.Stopped(contactA)),
                events.filterIsInstance<SharingEvent.Stopped>(),
            )

            advanceTimeBy(900_001L)
            runCurrent()
            assertEquals("stopped A must not emit an expiry event later", listOf(contactB), manager.activeSessions.value.map { it.destinationHash })
            assertTrue(events.filterIsInstance<SharingEvent.SessionsExpired>().isEmpty())
            assertTrue(removedListeners.isEmpty())

            advanceTimeBy(2_699_999L)
            runCurrent()
            assertEquals("remaining B stays active at exact endTime equality", 1, manager.activeSessions.value.size)
            advanceTimeBy(1L)
            runCurrent()
            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(listOf(listener), removedListeners)
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `stopping an owner during in-flight send prevents stale send while cease still emits`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            val gate = CompletableDeferred<Unit>()
            identityGate = gate
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.isEmpty())

            manager.stopSharing(contactA)
            runCurrent()
            assertEquals(1, sentTelemetry.size)
            assertTrue(sentTelemetry.single().telemetry.cease)
            assertEquals(contactA, sentTelemetry.single().destinationHex)

            gate.complete(Unit)
            runCurrent()
            assertEquals("stale in-flight location send must not reach removed owner", 1, sentTelemetry.size)
            assertTrue(sentTelemetry.single().telemetry.cease)
            assertEquals(
                listOf(SharingEvent.Stopped(contactA)),
                events.filterIsInstance<SharingEvent.Stopped>(),
            )
        }

    @Test
    fun `queued location update does not reach recipient replaced during identity retrieval`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            val gate = CompletableDeferred<Unit>()
            identityGate = gate
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.isEmpty())

            manager.stopSharing(contactA)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            assertEquals(listOf(contactB), manager.activeSessions.value.map { it.destinationHash })

            gate.complete(Unit)
            runCurrent()

            assertEquals(1, sentTelemetry.size)
            assertTrue(sentTelemetry.single().telemetry.cease)
            assertEquals(contactA, sentTelemetry.single().destinationHex)
        }

    @Test
    fun `restarting the same recipient during identity retrieval does not inherit the queued update`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener
            val originalSession = manager.activeSessions.value.single()

            val gate = CompletableDeferred<Unit>()
            identityGate = gate
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.isEmpty())

            manager.stopSharing(contactA)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()

            gate.complete(Unit)
            runCurrent()

            val replacementSession = manager.activeSessions.value.single()
            assertEquals(originalSession, replacementSession)
            assertEquals(1, sentTelemetry.size)
            assertTrue(sentTelemetry.single().telemetry.cease)
            assertEquals(contactA, sentTelemetry.single().destinationHex)
        }

    @Test
    fun `retaining a recipient keeps queued update there while new recipient gets an independent update`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            val gate = CompletableDeferred<Unit>()
            identityGate = gate
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.isEmpty())

            lastKnownLocation = testLocation()
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            assertEquals(
                listOf(contactA, contactB),
                manager.activeSessions.value.map { it.destinationHash },
            )
            assertEquals(listOf(contactA, contactB), sentTelemetry.map { it.destinationHex })
            assertTrue(sentTelemetry.all { !it.telemetry.cease })

            sentTelemetry.clear()
            gate.complete(Unit)
            runCurrent()

            assertEquals(
                "queued update must only reach the retained original recipient",
                listOf(contactA),
                sentTelemetry.map { it.destinationHex },
            )
            assertFalse(sentTelemetry.single().telemetry.cease)
        }

    @Test
    fun `master gate disabled during in-flight send prevents outbound location`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            val gate = CompletableDeferred<Unit>()
            identityGate = gate
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.isEmpty())

            locationSharingEnabledFlow.value = false
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertTrue("master gate off must suppress in-flight location send", sentTelemetry.isEmpty())
            assertEquals(1, manager.activeSessions.value.size)
        }

    @Test
    fun `location arrival after expiry never sends and expires the session`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            clock.jumpWallClock(900_001L)
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()

            assertTrue(sentTelemetry.isEmpty())
            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(listOf(listener), removedListeners)
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `location arrival at exact endTime is allowed and preserves expiry boundary`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener
            val expectedEnd = baseTimeMs + 900_000L

            clock.jumpWallClock(900_000L)
            platformCallbacks.getValue(listener).invoke(testLocation())
            runCurrent()

            assertEquals(1, sentTelemetry.size)
            val sent = sentTelemetry.single()
            assertFalse(sent.telemetry.cease)
            assertEquals(expectedEnd, sent.telemetry.expires)
            assertEquals(expectedEnd, sent.telemetry.ts)
            assertEquals(1, manager.activeSessions.value.size)
            assertTrue(events.none { it is SharingEvent.SessionsExpired })
        }

    @Test
    fun `precision radius coarsens outbound telemetry to allowed accuracy`() =
        runTest {
            installClock(testScheduler)
            precisionRadiusFlow.value = 500
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener
            val raw = testLocation()

            platformCallbacks.getValue(listener).invoke(raw)
            runCurrent()

            assertEquals(1, sentTelemetry.size)
            val telemetry = sentTelemetry.single().telemetry
            assertFalse(telemetry.cease)
            assertEquals(500, telemetry.approxRadius)
            assertEquals(500f, telemetry.acc, 0.001f)
            val gridSizeDegrees = 500 / 111_000.0
            val expectedLat = (raw.latitude / gridSizeDegrees).roundToInt() * gridSizeDegrees
            val expectedLng = (raw.longitude / gridSizeDegrees).roundToInt() * gridSizeDegrees
            assertEquals(expectedLat, telemetry.lat, 1e-9)
            assertEquals(expectedLng, telemetry.lng, 1e-9)
            assertTrue(telemetry.lat != raw.latitude)
            assertTrue(telemetry.lng != raw.longitude)
            assertEquals(baseTimeMs + 3_600_000L, telemetry.expires)
        }

    @Test
    fun `precise radius zero sends the raw fix with original accuracy`() =
        runTest {
            installClock(testScheduler)
            precisionRadiusFlow.value = 0
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener
            val raw = testLocation()

            platformCallbacks.getValue(listener).invoke(raw)
            runCurrent()

            assertEquals(1, sentTelemetry.size)
            val telemetry = sentTelemetry.single().telemetry
            assertEquals(0, telemetry.approxRadius)
            assertEquals(5f, telemetry.acc, 0.001f)
            assertEquals(raw.latitude, telemetry.lat, 1e-9)
            assertEquals(raw.longitude, telemetry.lng, 1e-9)
        }

    @Test
    fun `incoming listener and maintenance cleanup stay independent of outgoing sessions`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            assertTrue(platformRegistrations.isEmpty())
            assertTrue(removedListeners.isEmpty())

            incomingTelemetryFlow.emit(
                LocationTelemetry(
                    lat = 1.0,
                    lng = 2.0,
                    acc = 3f,
                    ts = baseTimeMs,
                    sourceHash = "abcdef",
                ),
            )
            runCurrent()
            assertEquals(1, insertedLocations.size)
            assertEquals("abcdef", insertedLocations.single().senderHash)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(1, cleanupCount)
            assertTrue(manager.activeSessions.value.isEmpty())
            assertTrue(platformRegistrations.isEmpty())

            incomingTelemetryFlow.emit(
                LocationTelemetry(
                    lat = 3.0,
                    lng = 4.0,
                    acc = 6f,
                    ts = baseTimeMs + 300_000L,
                    sourceHash = "123abc",
                ),
            )
            runCurrent()
            assertEquals(2, insertedLocations.size)
            assertEquals("123abc", insertedLocations.last().senderHash)
            assertTrue(removedListeners.isEmpty())
        }

    @Test
    fun `backward clock correction resets maintenance cleanup deadline`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            assertEquals(0, cleanupCount)

            clock.jumpWallClock(-86_400_000L)
            manager.signalSessionClockChanged()
            runCurrent()
            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(1, cleanupCount)
        }

    @Test
    fun `wake clock signal runs maintenance cleanup without waiting full interval`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            assertEquals(0, cleanupCount)

            clock.jumpWallClock(300_000L)
            manager.signalSessionClockChanged()
            runCurrent()
            assertEquals(1, cleanupCount)
        }

    @Test
    fun `maintenance cleanup rechecks wall clock after bounded wait without wake broadcast`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            assertEquals(0, cleanupCount)

            clock.jumpWallClock(300_000L)
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(1, cleanupCount)
        }

    @Test
    fun `manager registers receiver for device wake and wall clock changes`() =
        runTest {
            installClock(testScheduler)
            mockkStatic(ContextCompat::class)
            mockkConstructor(IntentFilter::class)
            var filter: IntentFilter? = null
            val actions = mutableListOf<String>()
            try {
                every { anyConstructed<IntentFilter>().addAction(any()) } answers {
                    actions += firstArg<String>()
                    self as IntentFilter
                }
                every { ContextCompat.registerReceiver(any(), any(), any(), any()) } answers {
                    filter = thirdArg<IntentFilter>()
                    null
                }
                createManager(backgroundScope)
                runCurrent()
                assertNotNull(filter)
                assertEquals(
                    listOf(
                        Intent.ACTION_TIME_CHANGED,
                        Intent.ACTION_TIMEZONE_CHANGED,
                        Intent.ACTION_SCREEN_ON,
                        Intent.ACTION_USER_PRESENT,
                    ),
                    actions,
                )
            } finally {
                unmockkConstructor(IntentFilter::class)
                unmockkStatic(ContextCompat::class)
            }
        }

    @Test
    fun `GMS registration failure clears state and allows retry`() =
        runTest {
            installClock(testScheduler)
            val failingTask = controlledGmsTask(success = false, failure = RuntimeException("gms unavailable"))
            val retryTask = controlledGmsTask(success = true)
            installGmsClient(failingTask, retryTask)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(1, manager.activeSessions.value.size)
            assertTrue(platformRegistrations.isEmpty())
            assertEquals(1, gmsRequestedCallbacks.size)
            val firstCallback = gmsRequestedCallbacks.single()
            failingTask.complete()
            runCurrent()
            assertEquals(
                listOf(SharingEvent.Error("Unable to start location updates")),
                events.filterIsInstance<SharingEvent.Error>(),
            )

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(2, gmsRequestedCallbacks.size)
            val retryCallback = gmsRequestedCallbacks.last()
            assertTrue(firstCallback !== retryCallback)
            retryTask.complete()
            runCurrent()
            assertEquals(1, manager.activeSessions.value.size)
            assertTrue(gmsRemovedCallbacks.none { it === retryCallback })

            manager.stopSharing(null)
            runCurrent()
            assertEquals(1, gmsRemovedCallbacks.count { it === retryCallback })
        }

    @Test
    fun `GMS callback registered after stop cancellation is removed when task completes`() =
        runTest {
            installClock(testScheduler)
            val task = controlledGmsTask(success = true)
            val finishRegistration = installGmsClientWithDeferredRegistration(task)
            val manager = createManager(backgroundScope)
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertTrue(gmsRequestedCallbacks.isEmpty())

            manager.stopSharing(null)
            runCurrent()
            assertTrue(gmsRemovedCallbacks.isEmpty())

            finishRegistration()
            runCurrent()
            assertEquals(1, gmsRequestedCallbacks.size)
            val callback = gmsRequestedCallbacks.single()
            assertEquals(1, gmsRemovedCallbacks.count { it === callback })
        }

    @Test
    fun `stale GMS completion after restart does not remove replacement callback`() =
        runTest {
            installClock(testScheduler)
            val firstTask = controlledGmsTask(success = true)
            val secondTask = controlledGmsTask(success = true)
            installGmsClient(firstTask, secondTask)
            val manager = createManager(backgroundScope)
            runCurrent()

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(1, gmsRequestedCallbacks.size)
            val firstCallback = gmsRequestedCallbacks.single()
            firstTask.complete()

            manager.stopSharing(null)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(2, gmsRequestedCallbacks.size)
            val replacementCallback = gmsRequestedCallbacks.last()
            assertTrue(firstCallback !== replacementCallback)
            assertTrue(gmsRemovedCallbacks.none { it === replacementCallback })

            secondTask.complete()
            runCurrent()
            assertEquals(listOf(contactB), manager.activeSessions.value.map { it.destinationHash })
            assertTrue(gmsRemovedCallbacks.none { it === replacementCallback })

            manager.stopSharing(null)
            runCurrent()
            assertEquals(1, gmsRemovedCallbacks.count { it === replacementCallback })
        }

    @Test
    fun `bounded wait rechecks wall clock and expires session after sleep without broadcast`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            clock.jumpWallClock(900_001L)
            advanceTimeBy(60_000L)
            runCurrent()

            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(listOf(listener), removedListeners)
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `wall clock jump re-arms expiry promptly without waiting remaining monotonic delay`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.FIFTEEN_MINUTES,
            )
            runCurrent()
            val listener = platformRegistrations.single().listener

            clock.jumpWallClock(900_001L)
            manager.signalSessionClockChanged()
            runCurrent()

            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(listOf(listener), removedListeners)
            assertEquals(
                listOf(1),
                events.filterIsInstance<SharingEvent.SessionsExpired>().map { it.count },
            )
        }

    @Test
    fun `revoked permission emits error without leaking registration and later retries`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            val events = mutableListOf<SharingEvent>()
            backgroundScope.launch { manager.sharingEvents.collect { events += it } }
            runCurrent()

            nextPlatformFailure = SecurityException("location permission revoked")
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()

            assertTrue(platformRegistrations.isEmpty())
            assertTrue(removedListeners.isEmpty())
            assertEquals(
                listOf(SharingEvent.Error("Location permission required")),
                events.filterIsInstance<SharingEvent.Error>(),
            )

            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(1, platformRegistrations.size)
            val listener = platformRegistrations.single().listener

            manager.stopSharing(null)
            runCurrent()
            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(listOf(listener), removedListeners)
        }

    @Test
    fun `overlapping sharing and tracker owners keep independent registrations and removals`() =
        runTest {
            installClock(testScheduler)
            val manager = createManager(backgroundScope)
            runCurrent()
            manager.startSharing(
                contactHashes = listOf(contactA),
                displayNames = mapOf(contactA to "Alice"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals(1, platformRegistrations.size)
            val sharingListener = platformRegistrations.single().listener
            assertEquals(60_000L, platformRegistrations.single().intervalMs)

            manager.startSharing(
                contactHashes = listOf(contactB),
                displayNames = mapOf(contactB to "Bob"),
                duration = SharingDuration.ONE_HOUR,
            )
            runCurrent()
            assertEquals("second sharing owner must not duplicate updates", 1, platformRegistrations.size)

            val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
            tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
            assertTrue(tracker.isTracking)
            assertEquals(2, platformRegistrations.size)
            val trackerListener = platformRegistrations.last().listener
            assertEquals(270_000L, platformRegistrations.last().intervalMs)
            assertTrue(sharingListener != trackerListener)

            tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
            assertEquals("same tracker interval must not re-register", 2, platformRegistrations.size)

            tracker.stop()
            assertFalse(tracker.isTracking)
            assertEquals(listOf(trackerListener), removedListeners)
            assertEquals(2, manager.activeSessions.value.size)

            platformCallbacks.getValue(sharingListener).invoke(testLocation())
            runCurrent()
            assertTrue(sentTelemetry.any { !it.telemetry.cease })
            assertEquals(listOf(trackerListener), removedListeners)

            manager.stopSharing(null)
            runCurrent()
            assertTrue(manager.activeSessions.value.isEmpty())
            assertEquals(2, removedListeners.size)
            assertEquals(sharingListener, removedListeners.last())
        }
}

private fun activeSessionsFlow(manager: LocationSharingManager): MutableStateFlow<List<SharingSession>> {
    val field = LocationSharingManager::class.java.getDeclaredField("_activeSessions")
    field.isAccessible = true
    @Suppress("UNCHECKED_CAST")
    return field.get(manager) as MutableStateFlow<List<SharingSession>>
}

private fun activeSessionExpiryOwner(manager: LocationSharingManager): Long {
    val field = LocationSharingManager::class.java.getDeclaredField("activeSessionExpiryOwner")
    field.isAccessible = true
    return field.getLong(manager)
}

private fun sessionExpiryJob(manager: LocationSharingManager): Job? {
    val field = LocationSharingManager::class.java.getDeclaredField("sessionExpiryJob")
    field.isAccessible = true
    return field.get(manager) as Job?
}

private fun finishSessionExpiryWorker(
    manager: LocationSharingManager,
    owner: Long,
) {
    val method = LocationSharingManager::class.java.getDeclaredMethod("finishSessionExpiryWorker", java.lang.Long.TYPE)
    method.isAccessible = true
    method.invoke(manager, owner)
}

private class PausingSessionList(
    private val delegate: List<SharingSession>,
    private val paused: CountDownLatch,
    private val release: CountDownLatch,
) : AbstractList<SharingSession>() {
    private val pauseTriggered = AtomicBoolean(false)

    override val size: Int get() = delegate.size

    override fun get(index: Int): SharingSession {
        val inExpiryMutation =
            Thread.currentThread().stackTrace.any { it.methodName == "checkExpiredSessions" }
        if (inExpiryMutation && pauseTriggered.compareAndSet(false, true)) {
            paused.countDown()
            if (!release.await(5, TimeUnit.SECONDS)) {
                error("Timed out waiting to release the paused expiry mutation")
            }
        }
        return delegate[index]
    }
}

private fun runConcurrentExpiryMutation(
    manager: LocationSharingManager,
    sessions: List<SharingSession>,
    onMutation: () -> Unit,
    runCurrentAction: () -> Unit,
) {
    val paused = CountDownLatch(1)
    val release = CountDownLatch(1)
    val mutationStarted = CountDownLatch(1)
    val mutationDone = CountDownLatch(1)
    val mutationFailure = AtomicReference<Throwable?>(null)
    val controllerFailure = AtomicReference<Throwable?>(null)

    // StateFlow skips assignments whose list content equals the retained list, so
    // clear it first to guarantee the pausing list becomes the observed value.
    activeSessionsFlow(manager).value = emptyList()
    activeSessionsFlow(manager).value =
        PausingSessionList(
            delegate = sessions,
            paused = paused,
            release = release,
        )

    val mutator =
        Thread {
            mutationStarted.countDown()
            try {
                onMutation()
            } catch (failure: Throwable) {
                mutationFailure.set(failure)
            } finally {
                mutationDone.countDown()
            }
        }

    val controller =
        Thread {
            try {
                try {
                    if (!paused.await(5, TimeUnit.SECONDS)) {
                        error("Timed out waiting for expiry to pause")
                    }
                    mutator.start()
                    if (!mutationStarted.await(5, TimeUnit.SECONDS)) {
                        error("Timed out waiting for concurrent mutation to start")
                    }
                    // If the mutation is unserialized it completes during this window and
                    // expiry then overwrites its result. When serialized, it blocks on the
                    // lock and resumes after expiry commits.
                    mutationDone.await(150, TimeUnit.MILLISECONDS)
                } finally {
                    release.countDown()
                }
                if (!mutationDone.await(5, TimeUnit.SECONDS)) {
                    error("Timed out waiting for concurrent mutation to finish")
                }
                mutator.join(5_000L)
            } catch (failure: Throwable) {
                controllerFailure.set(failure)
            }
        }

    controller.start()
    manager.signalSessionClockChanged()
    runCurrentAction()
    controller.join(6_000L)
    if (controller.isAlive) error("Timed out waiting for concurrent expiry controller")
    controllerFailure.get()?.let { throw AssertionError("Concurrent expiry controller failed", it) }
    mutationFailure.get()?.let { throw AssertionError("Concurrent mutation failed", it) }
    runCurrentAction()
}

private data class SharingPlatformRegistration(
    val listener: LocationListener,
    val intervalMs: Long,
)

private data class SentTelemetry(
    val destinationHex: String,
    val telemetry: LocationTelemetry,
)

private data class ControlledGmsTask(
    val task: Task<Void>,
    val complete: () -> Unit,
)

private class SharingMutableClock(
    private val startAtMillis: Long,
) : Clock() {
    var scheduler: TestCoroutineScheduler? = null
    private var offsetMillis: Long = startAtMillis

    fun jumpWallClock(ms: Long) {
        offsetMillis += ms
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant {
        val scheduler = scheduler
        return Instant.ofEpochMilli(
            if (scheduler != null) offsetMillis + scheduler.currentTime else offsetMillis,
        )
    }
}
