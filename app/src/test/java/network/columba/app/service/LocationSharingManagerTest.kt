package network.columba.app.service

import android.content.Context
import android.location.Location
import android.location.LocationListener
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
        unmockkObject(LocationCompat)
    }

    private fun installClock(scheduler: TestCoroutineScheduler): SharingMutableClock {
        val mutableClock = SharingMutableClock(baseTimeMs - scheduler.currentTime)
        mutableClock.scheduler = scheduler
        clock = mutableClock
        return mutableClock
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

private data class SharingPlatformRegistration(
    val listener: LocationListener,
    val intervalMs: Long,
)

private data class SentTelemetry(
    val destinationHex: String,
    val telemetry: LocationTelemetry,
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
