package network.columba.app.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.Location
import android.location.LocationListener
import androidx.core.content.ContextCompat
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
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.domain.util.HexCodec
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.rns.api.model.Identity
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.util.LocationCompat
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryCollectorManagerSchedulingTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var mockContext: Context
    private lateinit var mockSettingsRepository: SettingsRepository
    private lateinit var mockRnsCore: RnsCore
    private lateinit var mockRnsLxmf: RnsLxmf
    private lateinit var mockRnsTelemetry: RnsTelemetry
    private lateinit var mockIdentityRepository: network.columba.app.data.repository.IdentityRepository
    private lateinit var manager: TelemetryCollectorManager

    private val collectorAddressFlow = MutableStateFlow<String?>(null)
    private val collectorEnabledFlow = MutableStateFlow(false)
    private val sendIntervalFlow = MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS)
    private val lastSendTimeFlow = MutableStateFlow<Long?>(null)
    private val networkStatusFlow = MutableStateFlow<NetworkStatus>(NetworkStatus.INITIALIZING)
    private val hostModeEnabledFlow = MutableStateFlow(false)
    private val requestEnabledFlow = MutableStateFlow(false)
    private val requestIntervalFlow = MutableStateFlow(SettingsRepository.DEFAULT_TELEMETRY_REQUEST_INTERVAL_SECONDS)
    private val lastRequestTimeFlow = MutableStateFlow<Long?>(null)
    private val allowedRequestersFlow = MutableStateFlow<Set<String>>(emptySet())
    private val locationSharingEnabledFlow = MutableStateFlow(true)
    private val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(null)
    private val baseTimeMs = 1_000_000L
    private val collectorHash = "b1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
    private val secondCollectorHash = "c1c2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
    private val expectedCollectorHex = HexCodec.encode(HexCodec.decodeChunkedPadded(collectorHash))
    private val expectedSecondCollectorHex = HexCodec.encode(HexCodec.decodeChunkedPadded(secondCollectorHash))

    private lateinit var clock: SchedulerMutableClock
    private var activeIdentityEntity: LocalIdentityEntity? = null
    private var sendCount = 0
    private var requestCount = 0
    private var ownStoreCount = 0
    private var sendShouldFail = false
    private var requestShouldFail = false
    private var throwNextSend = false
    private var throwNextRequest = false
    private var sendGate: CompletableDeferred<Unit>? = null
    private val sendDestinations = mutableListOf<String>()
    private val requestDestinations = mutableListOf<String>()

    @Suppress("NoRelaxedMocks", "LongMethod", "ThrowsCount")
    // Android Context requires relaxed mock; shared fake transport callbacks include bounded-loop throws.
    @Before
    fun setup() {
        mockContext = mockk(relaxed = true)
        mockSettingsRepository = mockk()
        mockRnsCore = mockk()
        mockRnsLxmf = mockk()
        mockRnsTelemetry = mockk()
        mockIdentityRepository = mockk()
        clock = SchedulerMutableClock(baseTimeMs - testDispatcher.scheduler.currentTime)
        clock.scheduler = testDispatcher.scheduler

        every { mockSettingsRepository.telemetryCollectorAddressFlow } returns collectorAddressFlow
        every { mockSettingsRepository.telemetryCollectorEnabledFlow } returns collectorEnabledFlow
        every { mockSettingsRepository.telemetrySendIntervalSecondsFlow } returns sendIntervalFlow
        every { mockSettingsRepository.lastTelemetrySendTimeFlow } returns lastSendTimeFlow
        every { mockSettingsRepository.telemetryHostModeEnabledFlow } returns hostModeEnabledFlow
        every { mockSettingsRepository.telemetryRequestEnabledFlow } returns requestEnabledFlow
        every { mockSettingsRepository.telemetryRequestIntervalSecondsFlow } returns requestIntervalFlow
        every { mockSettingsRepository.lastTelemetryRequestTimeFlow } returns lastRequestTimeFlow
        every { mockSettingsRepository.telemetryAllowedRequestersFlow } returns allowedRequestersFlow
        every { mockSettingsRepository.locationSharingEnabledFlow } returns locationSharingEnabledFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        every { mockRnsCore.networkStatus } returns networkStatusFlow

        coEvery { mockIdentityRepository.getActiveIdentitySync() } answers { activeIdentityEntity }
        coEvery { mockSettingsRepository.saveTelemetryCollectorAddress(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetryCollectorEnabled(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetrySendIntervalSeconds(any()) } answers {
            sendIntervalFlow.value = firstArg()
        }
        coEvery { mockSettingsRepository.saveTelemetryRequestIntervalSeconds(any()) } answers {
            requestIntervalFlow.value = firstArg()
        }
        coEvery { mockSettingsRepository.saveLastTelemetrySendTime(any()) } answers {
            lastSendTimeFlow.value = firstArg()
        }
        coEvery { mockSettingsRepository.saveLastTelemetryRequestTime(any()) } answers {
            lastRequestTimeFlow.value = firstArg()
        }
        coEvery { mockSettingsRepository.saveTelemetryHostModeEnabled(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetryRequestEnabled(any()) } just Runs
        coEvery { mockRnsTelemetry.setTelemetryCollectorMode(any()) } returns Result.success(Unit)
        coEvery { mockRnsTelemetry.setTelemetryAllowedRequesters(any()) } returns Result.success(Unit)
        coEvery { mockRnsTelemetry.storeOwnTelemetry(any(), any()) } answers {
            ownStoreCount++
            Result.success(Unit)
        }

        mockkObject(LocationCompat)
        every { LocationCompat.isPlayServicesAvailable(any()) } returns false
        every { LocationCompat.getLastKnownLocation(any()) } returns null
        every { LocationCompat.requestLocationUpdates(any(), any(), any()) } returns mockk(relaxed = true)
        every { LocationCompat.removeLocationUpdates(any(), any()) } just Runs
        every { LocationCompat.getCurrentLocation(any(), any(), any()) } answers {
            val callback = thirdArg<(Location?) -> Unit>()
            val location = Location("test").apply {
                latitude = 48.8566
                longitude = 2.3522
                accuracy = 5f
                time = 0L
            }
            callback(location)
        }

        coEvery { mockRnsLxmf.getLxmfIdentity() } returns
            Result.success(
                Identity(
                    hash = ByteArray(16) { 0x01 },
                    publicKey = ByteArray(32) { 0x02 },
                    privateKey = null,
                ),
            )
        coEvery { mockRnsTelemetry.sendLocationTelemetry(any(), any(), any(), any()) } coAnswers {
            val gate = sendGate
            if (gate != null) {
                sendGate = null
                gate.await()
            }
            sendCount++
            sendDestinations += HexCodec.encode(firstArg())
            if (sendCount > 12) {
                throw AssertionError("busy loop: >12 consecutive immediate sends")
            }
            if (throwNextSend) {
                throwNextSend = false
                error("synthetic send failure")
            }
            if (sendShouldFail) {
                Result.failure(IllegalStateException("synthetic private peer unreachable"))
            } else {
                Result.success(
                    MessageReceipt(
                        messageHash = ByteArray(16) { 0x11 },
                        timestamp = timeProviderMillis(),
                        destinationHash = ByteArray(16) { 0x22 },
                    ),
                )
            }
        }
        coEvery { mockRnsTelemetry.sendTelemetryRequest(any(), any(), any(), any()) } coAnswers {
            requestCount++
            requestDestinations += HexCodec.encode(firstArg())
            if (requestCount > 12) {
                throw AssertionError("busy loop: >12 consecutive immediate requests")
            }
            if (throwNextRequest) {
                throwNextRequest = false
                error("synthetic request failure")
            }
            if (requestShouldFail) {
                Result.failure(IllegalStateException("synthetic private collector unreachable"))
            } else {
                Result.success(
                    MessageReceipt(
                        messageHash = ByteArray(16) { 0x33 },
                        timestamp = timeProviderMillis(),
                        destinationHash = ByteArray(16) { 0x44 },
                    ),
                )
            }
        }
    }

    private fun timeProviderMillis(): Long = clock.millis()

    @After
    fun tearDown() {
        if (::manager.isInitialized) {
            manager.stop()
        }
        unmockkObject(LocationCompat)
        testScope.cancel()
    }

    @Test
    fun `start registers receiver for device wake and wall clock changes`() =
        testScope.runTest {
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
                manager = createManager()
                manager.start()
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
                manager.stop()
            } finally {
                unmockkConstructor(IntentFilter::class)
                unmockkStatic(ContextCompat::class)
            }
        }

    @Test
    fun `due offline work parks across many intervals and resumes once on readiness`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs - 300_000L
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            assertEquals(1, sendCount)

            networkStatusFlow.value = NetworkStatus.CONNECTING
            runCurrent()
            advanceTimeBy(300_001L)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(7_200_000L)
            runCurrent()
            assertEquals(1, sendCount)

            val readyAtMs = clock.millis()
            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(readyAtMs, lastSendTimeFlow.value)

            networkStatusFlow.value = NetworkStatus.CONNECTING
            runCurrent()
            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals("rapid READY toggles must not duplicate due work", 2, sendCount)

            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(2, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(3, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `starting offline parks send and request directions then executes independently`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            requestEnabledFlow.value = true
            sendIntervalFlow.value = 300
            requestIntervalFlow.value = 600
            lastSendTimeFlow.value = baseTimeMs
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.INITIALIZING

            manager = createManager()
            manager.start()
            runCurrent()

            advanceTimeBy(3_600_000L)
            runCurrent()
            assertEquals(0, sendCount)
            assertEquals(0, requestCount)

            val readyAtMs = clock.millis()
            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(1, requestCount)
            assertEquals(readyAtMs, lastSendTimeFlow.value)
            assertEquals(readyAtMs, lastRequestTimeFlow.value)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(1, requestCount)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(3, sendCount)
            assertEquals(2, requestCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `two hours at thirty minute intervals performs four boundary sends`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 1800
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            assertEquals(0, sendCount)

            repeat(4) { index ->
                advanceTimeBy(1_800_000L)
                runCurrent()
                assertEquals(index + 1, sendCount)
                assertEquals(baseTimeMs + (index + 1) * 1_800_000L, lastSendTimeFlow.value)
            }

            assertEquals(4, sendCount)
            assertEquals(listOf(expectedCollectorHex, expectedCollectorHex, expectedCollectorHex, expectedCollectorHex), sendDestinations)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `interval edits at minute four reschedule longer and execute shorter once`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(240_000L)
            runCurrent()
            assertEquals(0, sendCount)

            manager.setSendIntervalSeconds(600)
            runCurrent()
            assertEquals(0, sendCount)
            advanceTimeBy(359_999L)
            runCurrent()
            assertEquals(0, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(240_000L)
            runCurrent()
            manager.setSendIntervalSeconds(60)
            runCurrent()
            assertEquals("shorter edit runs one overdue operation immediately", 2, sendCount)

            advanceTimeBy(59_999L)
            runCurrent()
            assertEquals(2, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(3, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `manual send and request just before due advance both directions without duplicates`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            requestEnabledFlow.value = true
            sendIntervalFlow.value = 300
            requestIntervalFlow.value = 600
            lastSendTimeFlow.value = baseTimeMs
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(240_000L)
            runCurrent()

            assertEquals(TelemetrySendResult.Success, manager.sendTelemetryNow())
            assertEquals(TelemetryRequestResult.Success, manager.requestTelemetryNow())
            assertEquals(1, sendCount)
            assertEquals(1, requestCount)
            runCurrent()

            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(1, requestCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(1, requestCount)

            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(1, requestCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(3, sendCount)
            assertEquals(2, requestCount)
            assertEquals(
                listOf(expectedCollectorHex, expectedCollectorHex),
                requestDestinations,
            )

            manager.stop()
            runCurrent()
        }

    @Test
    fun `failed send and request operations advance anchors and retry after interval`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            requestEnabledFlow.value = true
            sendIntervalFlow.value = 300
            requestIntervalFlow.value = 600
            lastSendTimeFlow.value = baseTimeMs
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY
            sendShouldFail = true
            requestShouldFail = true

            manager = createManager()
            manager.start()
            runCurrent()

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(0, requestCount)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(1, requestCount)
            runCurrent()
            assertEquals(2, sendCount)
            assertEquals(1, requestCount)

            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(3, sendCount)
            assertEquals(1, requestCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `exception recovery waits its independent bound then resumes normal cadence`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY
            throwNextSend = true

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(4_999L)
            runCurrent()
            assertEquals(1, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(294_999L)
            runCurrent()
            assertEquals(1, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(2, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `stop during exception recovery does not resurrect the stopped job`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY
            throwNextSend = true

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(300_000L)
            runCurrent()
            assertEquals(1, sendCount)

            manager.stop()
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(1, sendCount)
        }

    @Test
    fun `stop cancels parked work and readiness changes cannot resurrect it`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()

            manager.stop()
            runCurrent()
            advanceTimeBy(600_000L)
            runCurrent()
            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals(0, sendCount)
        }

    @Test
    fun `stop then restart keeps the persisted deadline and does not duplicate work`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(0, sendCount)

            manager.stop()
            runCurrent()
            manager.start()
            runCurrent()
            assertEquals(0, sendCount)

            advanceTimeBy(239_999L)
            runCurrent()
            assertEquals(0, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `bounded wait rechecks wall time and sends overdue without wake broadcast`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(0, sendCount)

            clock.advance(300_000L)
            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(baseTimeMs + 420_000L, lastSendTimeFlow.value)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `wall clock forward jump wakes immediately and backward jump extends wait`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()

            clock.advance(300_000L)
            manager.signalWallClockChanged()
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(baseTimeMs + 360_000L, lastSendTimeFlow.value)

            advanceTimeBy(299_999L)
            runCurrent()
            assertEquals(1, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(2, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `wall clock backward jump recalculates the wait without early send`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(60_000L)
            runCurrent()

            clock.advance(-120_000L)
            manager.signalWallClockChanged()
            runCurrent()
            advanceTimeBy(240_000L)
            runCurrent()
            assertEquals("old timeout point must not fire early", 0, sendCount)
            advanceTimeBy(120_000L)
            runCurrent()
            assertEquals(1, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `collector change while offline parked sends only to the new collector`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs - 300_000L
            networkStatusFlow.value = NetworkStatus.INITIALIZING

            manager = createManager()
            manager.start()
            runCurrent()
            assertEquals(0, sendCount)

            collectorAddressFlow.value = secondCollectorHash
            runCurrent()
            assertEquals(0, sendCount)

            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(listOf(expectedSecondCollectorHex), sendDestinations)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `identity change before deadline is rechecked before local store send`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            advanceTimeBy(240_000L)
            runCurrent()
            assertEquals(0, sendCount)

            activeIdentityEntity =
                LocalIdentityEntity(
                    identityHash = "0123456789abcdef0123456789abcdef",
                    displayName = "Me",
                    destinationHash = collectorHash,
                    filePath = "/tmp/id",
                    createdTimestamp = 1L,
                    lastUsedTimestamp = 1L,
                    isActive = true,
                )
            activeIdentityFlow.value = activeIdentityEntity
            runCurrent()
            assertEquals(0, sendCount)
            assertEquals(0, ownStoreCount)

            advanceTimeBy(60_000L)
            runCurrent()
            assertEquals(0, sendCount)
            assertEquals(1, ownStoreCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `offline transition during in-flight send does not duplicate work`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs - 300_000L
            networkStatusFlow.value = NetworkStatus.READY

            val gate = CompletableDeferred<Unit>()
            sendGate = gate

            manager = createManager()
            manager.start()
            runCurrent()
            assertEquals(0, sendCount)

            networkStatusFlow.value = NetworkStatus.INITIALIZING
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            assertEquals(1, sendCount)

            advanceTimeBy(300_001L)
            runCurrent()
            advanceTimeBy(3_600_000L)
            runCurrent()
            assertEquals(1, sendCount)

            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            assertEquals(2, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `request-only telemetry never starts periodic location tracking`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = false
            requestEnabledFlow.value = true
            requestIntervalFlow.value = 300
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()

            verify(exactly = 0) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            assertEquals(0, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `disabled or missing collector telemetry never starts periodic location tracking`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = false
            sendIntervalFlow.value = 300
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            verify(exactly = 0) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            assertEquals(0, sendCount)
            manager.stop()
            runCurrent()

            collectorAddressFlow.value = null
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300

            manager = createManager()
            manager.start()
            runCurrent()
            verify(exactly = 0) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            assertEquals(0, sendCount)

            manager.stop()
            runCurrent()
        }

    @Test
    fun `enabled periodic send starts tracker once and disabling stops it`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()

            verify(exactly = 1) { LocationCompat.requestLocationUpdates(mockContext, 270_000L, any()) }
            assertEquals(0, sendCount)

            collectorEnabledFlow.value = false
            runCurrent()
            verify(exactly = 1) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            verify(exactly = 1) { LocationCompat.removeLocationUpdates(mockContext, any()) }

            manager.stop()
            runCurrent()
            verify(exactly = 1) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            verify(exactly = 1) { LocationCompat.removeLocationUpdates(any(), any()) }
        }

    @Test
    fun `network transitions do not duplicate or stop tracker registration`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.INITIALIZING

            manager = createManager()
            manager.start()
            runCurrent()
            verify(exactly = 1) { LocationCompat.requestLocationUpdates(any(), any(), any()) }

            networkStatusFlow.value = NetworkStatus.CONNECTING
            runCurrent()
            networkStatusFlow.value = NetworkStatus.READY
            runCurrent()
            networkStatusFlow.value = NetworkStatus.CONNECTING
            runCurrent()

            assertEquals(0, sendCount)
            assertEquals(0, requestCount)
            verify(exactly = 1) { LocationCompat.requestLocationUpdates(any(), any(), any()) }
            verify(exactly = 0) { LocationCompat.removeLocationUpdates(any(), any()) }

            manager.stop()
            runCurrent()
            verify(exactly = 1) { LocationCompat.removeLocationUpdates(any(), any()) }
        }

    @Test
    fun `startup waits for complete persisted settings before executing or tracking`() =
        testScope.runTest {
            val delayedIntervalFlow = MutableSharedFlow<Int>()
            val delayedLastSendFlow = MutableSharedFlow<Long?>()
            every { mockSettingsRepository.telemetrySendIntervalSecondsFlow } returns delayedIntervalFlow
            every { mockSettingsRepository.lastTelemetrySendTimeFlow } returns delayedLastSendFlow
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            requestEnabledFlow.value = false
            requestIntervalFlow.value = 300
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            runCurrent()
            assertEquals(0, sendCount)
            assertEquals(0, requestCount)
            verify(exactly = 0) { LocationCompat.requestLocationUpdates(any(), any(), any()) }

            delayedIntervalFlow.emit(3600)
            runCurrent()
            assertEquals("missing persisted timestamp must keep scheduling gated", 0, sendCount)
            assertEquals(0, requestCount)
            verify(exactly = 0) { LocationCompat.requestLocationUpdates(any(), any(), any()) }

            delayedLastSendFlow.emit(baseTimeMs - 60_000L)
            runCurrent()
            assertEquals(0, sendCount)
            assertEquals(0, requestCount)
            verify(exactly = 1) { LocationCompat.requestLocationUpdates(mockContext, 3_570_000L, any()) }

            advanceTimeBy(3_539_999L)
            runCurrent()
            assertEquals(0, sendCount)
            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, sendCount)
            assertEquals(0, requestCount)

            manager.stop()
            runCurrent()
        }

    @Suppress("NoRelaxedMocks") // Android LocationListener requires a relaxed mock
    @Test
    fun `concurrent enable and address initialization creates one worker and one location registration`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val addressWaiting = CountDownLatch(1)
            val enabledWaiting = CountDownLatch(1)
            val releaseSettings = CountDownLatch(1)
            every { mockSettingsRepository.telemetryCollectorAddressFlow } returns
                flow {
                    addressWaiting.countDown()
                    check(releaseSettings.await(5, TimeUnit.SECONDS))
                    emit(collectorHash)
                }
            every { mockSettingsRepository.telemetryCollectorEnabledFlow } returns
                flow {
                    enabledWaiting.countDown()
                    check(releaseSettings.await(5, TimeUnit.SECONDS))
                    emit(true)
                }
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            requestEnabledFlow.value = false
            requestIntervalFlow.value = 300
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            val registrationCount = AtomicInteger()
            val firstRegistration = CountDownLatch(1)
            every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
                registrationCount.incrementAndGet()
                firstRegistration.countDown()
                Thread.sleep(100)
                mockk<LocationListener>(relaxed = true)
            }
            val manager = createManager(scope)

            try {
                manager.start()
                assertTrue(addressWaiting.await(5, TimeUnit.SECONDS))
                assertTrue(enabledWaiting.await(5, TimeUnit.SECONDS))
                Thread.sleep(100)
                releaseSettings.countDown()
                assertTrue(firstRegistration.await(5, TimeUnit.SECONDS))
                Thread.sleep(250)

                assertEquals(1, registrationCount.get())
                assertEquals(2, scope.coroutineContext.job.children.count { it.isActive })
                assertEquals(0, sendCount)
            } finally {
                manager.stop()
                scope.cancel()
                withTimeout(5_000L) {
                    scope.coroutineContext.job.children.toList().forEach { it.join() }
                }
            }
        }

    @Suppress("NoRelaxedMocks") // Android LocationListener requires a relaxed mock
    @Test
    fun `repeated concurrent starts are idempotent`() =
        runBlocking {
            val dispatcher = BlockingFirstDispatchDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            requestEnabledFlow.value = false
            requestIntervalFlow.value = 300
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            val registrationCount = AtomicInteger()
            val firstRegistration = CountDownLatch(1)
            every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
                registrationCount.incrementAndGet()
                firstRegistration.countDown()
                mockk<LocationListener>(relaxed = true)
            }
            val manager = createManager(scope)

            try {
                val firstStart = Thread { manager.start() }
                firstStart.start()
                assertTrue(dispatcher.firstDispatchStarted.await(5, TimeUnit.SECONDS))

                val gate = CountDownLatch(1)
                val startsDone = CountDownLatch(7)
                val otherStarts =
                    List(7) {
                        Thread {
                            gate.await()
                            manager.start()
                            startsDone.countDown()
                        }
                    }
                otherStarts.forEach { it.start() }
                gate.countDown()
                startsDone.await(250, TimeUnit.MILLISECONDS)
                dispatcher.releaseFirstDispatch.countDown()
                firstStart.join(5_000L)
                assertTrue(startsDone.await(5, TimeUnit.SECONDS))
                otherStarts.forEach { it.join(5_000L) }
                assertTrue(firstRegistration.await(5, TimeUnit.SECONDS))
                Thread.sleep(250)

                assertEquals(1, registrationCount.get())
                assertEquals(2, scope.coroutineContext.job.children.count { it.isActive })
                assertEquals(0, sendCount)
            } finally {
                manager.stop()
                scope.cancel()
                withTimeout(5_000L) {
                    scope.coroutineContext.job.children.toList().forEach { it.join() }
                }
            }
        }

    @Suppress("NoRelaxedMocks") // Android LocationListener requires a relaxed mock
    @Test
    fun `stopping during initialization leaves no surviving workers`() =
        runBlocking {
            val dispatcher = BlockingFirstDispatchDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 300
            lastSendTimeFlow.value = baseTimeMs
            requestEnabledFlow.value = false
            requestIntervalFlow.value = 300
            lastRequestTimeFlow.value = baseTimeMs
            networkStatusFlow.value = NetworkStatus.READY

            val registrations = AtomicInteger()
            val removals = AtomicInteger()
            every { LocationCompat.requestLocationUpdates(any(), any(), any()) } answers {
                registrations.incrementAndGet()
                mockk<LocationListener>(relaxed = true)
            }
            every { LocationCompat.removeLocationUpdates(any(), any()) } answers {
                removals.incrementAndGet()
                Unit
            }
            val manager = createManager(scope)

            try {
                val startThread = Thread { manager.start() }
                startThread.start()
                assertTrue(dispatcher.firstDispatchStarted.await(5, TimeUnit.SECONDS))

                val stopDone = CountDownLatch(1)
                val stopThread =
                    Thread {
                        manager.stop()
                        stopDone.countDown()
                    }
                stopThread.start()
                stopDone.await(200, TimeUnit.MILLISECONDS)
                dispatcher.releaseFirstDispatch.countDown()
                startThread.join(5_000L)
                assertTrue(stopDone.await(5, TimeUnit.SECONDS))
                stopThread.join(5_000L)
                Thread.sleep(500)

                assertEquals(0, scope.coroutineContext.job.children.count { it.isActive })
                assertEquals(registrations.get(), removals.get())
                assertEquals(0, sendCount)
            } finally {
                manager.stop()
                scope.cancel()
                withTimeout(5_000L) {
                    scope.coroutineContext.job.children.toList().forEach { it.join() }
                }
            }
        }

    @Test
    fun `invalid interval never creates repeating immediate sends`() =
        testScope.runTest {
            collectorAddressFlow.value = collectorHash
            collectorEnabledFlow.value = true
            sendIntervalFlow.value = 0
            networkStatusFlow.value = NetworkStatus.READY

            manager = createManager()
            manager.start()
            manager.ensureLocationTrackerActive()
            advanceUntilIdle()

            assertEquals(0, sendCount)
            manager.stop()
        }

    private fun createManager(scope: CoroutineScope = testScope): TelemetryCollectorManager =
        TelemetryCollectorManager(
            context = mockContext,
            settingsRepository = mockSettingsRepository,
            rnsCore = mockRnsCore,
            rnsLxmf = mockRnsLxmf,
            rnsTelemetry = mockRnsTelemetry,
            identityRepository = mockIdentityRepository,
            scope = scope,
            timeProvider = clock,
        )
}

private class BlockingFirstDispatchDispatcher : CoroutineDispatcher() {
    val firstDispatchStarted = CountDownLatch(1)
    val releaseFirstDispatch = CountDownLatch(1)
    private val firstDispatch = AtomicBoolean(true)

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        if (firstDispatch.compareAndSet(true, false)) {
            firstDispatchStarted.countDown()
            check(releaseFirstDispatch.await(5, TimeUnit.SECONDS)) { "Timed out waiting to release first dispatch" }
        }
        Dispatchers.Default.dispatch(context, block)
    }
}

private class SchedulerMutableClock(
    private val startAtMillis: Long,
) : Clock() {
    var scheduler: TestCoroutineScheduler? = null
    private var offsetMillis: Long = startAtMillis

    fun advance(ms: Long) {
        offsetMillis += ms
    }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant {
        val s = scheduler
        return Instant.ofEpochMilli(
            if (s != null) offsetMillis + s.currentTime else offsetMillis,
        )
    }
}
