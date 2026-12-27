package network.columba.app.service

import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.os.Looper
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.Task
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import network.columba.app.util.LocationCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryLocationTrackerTest {
    private val mockContext = mockk<Context>(relaxed = true)
    private val clock = TrackerMutableClock(1_000_000L)
    private val platformRegistrations = mutableListOf<TrackerPlatformRegistration>()
    private val platformCallbacks = mutableMapOf<LocationListener, (Location) -> Unit>()
    private val removedListeners = mutableListOf<LocationListener>()
    private var nextPlatformFailure: Throwable? = null
    private var currentLocation: Location? = null
    private var currentLocationFailure: Throwable? = null
    private var currentLocationCallCount = 0
    private var lastKnownLocation: Location? = null

    @Suppress("NoRelaxedMocks") // Android Context requires relaxed mock
    @Before
    fun setup() {
        mockkObject(LocationCompat)
        every { LocationCompat.isPlayServicesAvailable(any()) } returns false
        every { LocationCompat.getLastKnownLocation(any()) } answers { lastKnownLocation }
        every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
            val failure = nextPlatformFailure
            if (failure != null) {
                nextPlatformFailure = null
                throw failure
            }
            val interval = secondArg<Long>()
            val callback = thirdArg<(Location) -> Unit>()
            val listener = mockk<LocationListener>(relaxed = true)
            platformRegistrations += TrackerPlatformRegistration(listener, interval)
            platformCallbacks[listener] = callback
            listener
        }
        every { LocationCompat.removeLocationUpdates(any(), any()) } answers {
            removedListeners += secondArg<LocationListener>()
        }
        every { LocationCompat.getCurrentLocation(any(), any(), any()) } answers {
            currentLocationCallCount++
            val failure = currentLocationFailure
            if (failure != null) throw failure
            val callback = thirdArg<(Location?) -> Unit>()
            callback(currentLocation)
        }
    }

    @After
    fun tearDown() {
        unmockkObject(LocationCompat)
    }

    @Suppress("NoRelaxedMocks") // Android LocationListener requires a relaxed mock
    @Test
    fun `concurrent updates register one listener and disabling removes every registration`() {
        val registrations = AtomicInteger()
        every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
            val registrationCount = registrations.incrementAndGet()
            if (registrationCount == 1) {
                Thread.sleep(100)
            }
            val listener = mockk<LocationListener>(relaxed = true)
            platformRegistrations += TrackerPlatformRegistration(listener, secondArg())
            listener
        }
        val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
        val start = CountDownLatch(1)
        val done = CountDownLatch(8)
        val executor = Executors.newFixedThreadPool(8)

        try {
            repeat(8) {
                executor.execute {
                    start.await()
                    tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
                    done.countDown()
                }
            }
            start.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }

        assertTrue(tracker.isTracking)
        assertEquals(1, registrations.get())
        assertEquals(1, platformRegistrations.size)

        tracker.update(shouldTrack = false, sendIntervalMs = 300_000L)

        assertFalse(tracker.isTracking)
        assertEquals(1, removedListeners.size)
        assertEquals(platformRegistrations.single().listener, removedListeners.single())
    }

    @Test
    fun `disabled update creates no periodic subscription`() {
        val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)

        tracker.update(shouldTrack = false, sendIntervalMs = 300_000L)

        assertFalse(tracker.isTracking)
        assertTrue(platformRegistrations.isEmpty())
        assertTrue(removedListeners.isEmpty())
    }

    @Test
    fun `platform updates register once adapt interval and avoid overlap`() {
        val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertTrue(tracker.isTracking)
        assertEquals(1, platformRegistrations.size)
        assertEquals(270_000L, platformRegistrations.single().intervalMs)
        val firstListener = platformRegistrations.single().listener

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertEquals(1, platformRegistrations.size)
        assertTrue(removedListeners.isEmpty())

        tracker.update(shouldTrack = true, sendIntervalMs = 600_000L)
        assertEquals(2, platformRegistrations.size)
        assertEquals(570_000L, platformRegistrations.last().intervalMs)
        assertEquals(listOf(firstListener), removedListeners)
        val secondListener = platformRegistrations.last().listener
        assertTrue(firstListener != secondListener)

        tracker.stop()
        assertFalse(tracker.isTracking)
        assertEquals(2, removedListeners.size)
        assertEquals(secondListener, removedListeners.last())
    }

    @Test
    fun `revoked permission leaves tracker inactive and later update retries`() {
        val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
        nextPlatformFailure = SecurityException("location permission revoked")

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)

        assertFalse(tracker.isTracking)
        assertTrue(platformRegistrations.isEmpty())
        assertTrue(removedListeners.isEmpty())

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertTrue(tracker.isTracking)
        assertEquals(1, platformRegistrations.size)

        tracker.stop()
        assertFalse(tracker.isTracking)
        assertEquals(1, removedListeners.size)
    }

    @Test
    fun `stop during registration removes periodic subscription but preserves explicit one-shot`() =
        runTest {
            val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
            tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
            val listener = platformRegistrations.single().listener
            currentLocation =
                createLocation(
                    latitude = 48.8566,
                    longitude = 2.3522,
                    accuracy = 5f,
                    timeMs = clock.millis(),
                )

            tracker.stop()

            assertFalse(tracker.isTracking)
            assertEquals(listOf(listener), removedListeners)
            assertSame(currentLocation, tracker.getTelemetryLocation())
            assertEquals(1, currentLocationCallCount)
            assertEquals(1, platformRegistrations.size)
        }

    @Test
    fun `cache freshness uses clock and falls back to one-shot once per stale window`() =
        runTest {
            val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
            tracker.update(shouldTrack = true, sendIntervalMs = 60_000L)
            val listener = platformRegistrations.single().listener
            val cached =
                createLocation(
                    latitude = 48.8566,
                    longitude = 2.3522,
                    accuracy = 5f,
                    timeMs = clock.millis(),
                )
            platformCallbacks.getValue(listener).invoke(cached)

            assertSame(cached, tracker.getTelemetryLocation())
            assertEquals(0, currentLocationCallCount)

            clock.advance(121_000L)
            currentLocation =
                createLocation(
                    latitude = 48.85,
                    longitude = 2.35,
                    accuracy = 8f,
                    timeMs = clock.millis(),
                )
            assertSame(currentLocation, tracker.getTelemetryLocation())
            assertEquals(1, currentLocationCallCount)

            assertSame(currentLocation, tracker.getTelemetryLocation())
            assertEquals(1, currentLocationCallCount)
        }

    @Test
    fun `one-shot permission revocation returns null without throwing and stale fixes are rejected`() =
        runTest {
            val tracker = TelemetryLocationTracker(mockContext, useGms = false, fusedLocationClient = null, clock)
            tracker.update(shouldTrack = true, sendIntervalMs = 60_000L)
            currentLocationFailure = SecurityException("location permission revoked")

            assertNull(tracker.getTelemetryLocation())
            assertEquals(1, currentLocationCallCount)

            currentLocationFailure = null
            currentLocation =
                createLocation(
                    latitude = 48.85,
                    longitude = 2.35,
                    accuracy = 8f,
                    timeMs = clock.millis() - 600_000L,
                )
            assertNull(tracker.getTelemetryLocation())
            assertEquals(2, currentLocationCallCount)
        }

    @Suppress("NoRelaxedMocks") // Google Play Services framework Task/provider mocks require relaxed mocks.
    @Test
    fun `gms tracking uses balanced power interval and removes its own callback`() {
        val mockTask = mockk<Task<Void>>(relaxed = true)
        val fused = mockk<FusedLocationProviderClient>(relaxed = true)
        val requests = mutableListOf<LocationRequest>()
        val callbacks = mutableListOf<LocationCallback>()
        val removedCallbacks = mutableListOf<LocationCallback>()
        var fusedFailure: Throwable? = null
        every {
            fused.requestLocationUpdates(any<LocationRequest>(), any<LocationCallback>(), any<Looper>())
        } answers {
            val failure = fusedFailure
            if (failure != null) {
                fusedFailure = null
                throw failure
            }
            requests += firstArg<LocationRequest>()
            callbacks += secondArg<LocationCallback>()
            mockTask
        }
        every { fused.removeLocationUpdates(any<LocationCallback>()) } answers {
            removedCallbacks += firstArg<LocationCallback>()
            mockTask
        }
        val tracker = TelemetryLocationTracker(mockContext, useGms = true, fusedLocationClient = fused, clock)

        fusedFailure = SecurityException("location permission revoked")
        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertFalse(tracker.isTracking)
        assertTrue(requests.isEmpty())

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertTrue(tracker.isTracking)
        assertEquals(1, requests.size)
        val request = requests.single()
        assertEquals(Priority.PRIORITY_BALANCED_POWER_ACCURACY, request.priority)
        assertEquals(270_000L, request.intervalMillis)
        assertEquals(60_000L, request.minUpdateIntervalMillis)

        tracker.update(shouldTrack = true, sendIntervalMs = 300_000L)
        assertEquals(1, requests.size)

        tracker.stop()
        assertFalse(tracker.isTracking)
        assertEquals(listOf(callbacks.single()), removedCallbacks)
        assertTrue(platformRegistrations.isEmpty())
    }

    @Suppress("NoRelaxedMocks") // Android Location requires relaxed mocking
    private fun createLocation(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        timeMs: Long,
    ): Location {
        val location = mockk<Location>(relaxed = true)
        every { location.latitude } returns latitude
        every { location.longitude } returns longitude
        every { location.accuracy } returns accuracy
        every { location.time } returns timeMs
        return location
    }
}

private data class TrackerPlatformRegistration(
    val listener: LocationListener,
    val intervalMs: Long,
)

private class TrackerMutableClock(
    private val startAtMillis: Long,
) : Clock() {
    private var offsetMillis: Long = startAtMillis

    fun advance(ms: Long) {
        offsetMillis += ms
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant = Instant.ofEpochMilli(offsetMillis)
}
