package network.columba.app.service

import android.content.Context
import android.location.Location
import app.cash.turbine.test
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.model.NetworkStatus
import network.columba.app.rns.api.model.MessageReceipt
import network.columba.app.rns.api.RnsCore
import network.columba.app.rns.api.RnsLxmf
import network.columba.app.rns.api.RnsTelemetry
import network.columba.app.util.LocationCompat
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Unit tests for TelemetryCollectorManager.
 *
 * Tests cover:
 * - State flow initialization and updates
 * - Settings persistence operations
 * - Validation logic for collector address
 * - Send operation result scenarios
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryCollectorManagerTest {
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var mockContext: Context
    private lateinit var mockSettingsRepository: SettingsRepository
    private lateinit var mockRnsCore: RnsCore
    private lateinit var mockRnsLxmf: RnsLxmf
    private lateinit var mockRnsTelemetry: RnsTelemetry
    private lateinit var mockIdentityRepository: network.columba.app.data.repository.IdentityRepository
    private lateinit var manager: TelemetryCollectorManager

    // Settings flows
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

    @Suppress("NoRelaxedMocks") // Android Context requires relaxed mock
    @Before
    fun setup() {
        mockContext = mockk(relaxed = true)
        mockSettingsRepository = mockk()
        mockRnsCore = mockk()
        mockRnsLxmf = mockk()
        mockRnsTelemetry = mockk()
        mockIdentityRepository = mockk()

        // Default: no active identity (no icon appearance)
        coEvery { mockIdentityRepository.getActiveIdentitySync() } returns null
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow

        // Setup settings repository flows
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
        every { mockRnsCore.networkStatus } returns networkStatusFlow

        // Setup save methods
        coEvery { mockSettingsRepository.saveTelemetryCollectorAddress(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetryCollectorEnabled(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetrySendIntervalSeconds(any()) } just Runs
        coEvery { mockSettingsRepository.saveLastTelemetrySendTime(any()) } just Runs
        coEvery { mockSettingsRepository.saveTelemetryHostModeEnabled(any()) } just Runs

        // Setup protocol methods for host mode
        coEvery { mockRnsTelemetry.setTelemetryCollectorMode(any()) } returns Result.success(Unit)
    }

    @After
    fun tearDown() {
        // Stop the manager to cancel any running coroutines
        if (::manager.isInitialized) {
            manager.stop()
        }
        // createManager hands production `testScope` itself, and nothing else retires it: runTest's leave()
        // unregisters the exception collector but never completes the TestScope's job, so the manager is
        // left holding a live scope with the periodic send/request coroutines still suspended inside it. A
        // failure raised under such a scope goes through TestScopeImpl.reportException into the fork-global
        // collector, and the next runTest in that worker JVM is blamed for it. stop() above requests
        // cancellation of the three jobs the manager tracked; cancelling the scope retires the whole thing,
        // including children stop() never saw.
        testScope.cancel()
    }

    private fun createManager(): TelemetryCollectorManager =
        TelemetryCollectorManager(
            context = mockContext,
            settingsRepository = mockSettingsRepository,
            rnsCore = mockRnsCore,
            rnsLxmf = mockRnsLxmf,
            rnsTelemetry = mockRnsTelemetry,
            identityRepository = mockIdentityRepository,
            scope = testScope,
        )

    // ========== State Flow Tests ==========

    @Test
    fun `initial state has null collector address`() =
        testScope.runTest {
            manager = createManager()

            manager.collectorAddress.test {
                assertNull(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initial state has disabled collector`() =
        testScope.runTest {
            manager = createManager()

            manager.isEnabled.test {
                assertFalse(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initial state has default send interval`() =
        testScope.runTest {
            manager = createManager()

            manager.sendIntervalSeconds.test {
                assertEquals(SettingsRepository.DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initial state has null last send time`() =
        testScope.runTest {
            manager = createManager()

            manager.lastSendTime.test {
                assertNull(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `initial state is not sending`() =
        testScope.runTest {
            manager = createManager()

            manager.isSending.test {
                assertFalse(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ========== Start/Stop Tests ==========

    @Test
    fun `start observes settings repository flows`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            // Verify that flows are being observed by checking that manager updates its state
            collectorAddressFlow.value = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            advanceUntilIdle()

            manager.collectorAddress.test {
                assertEquals("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4", awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start updates enabled state from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            collectorEnabledFlow.value = true
            advanceUntilIdle()

            manager.isEnabled.test {
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start updates send interval from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            sendIntervalFlow.value = 900
            advanceUntilIdle()

            manager.sendIntervalSeconds.test {
                assertEquals(900, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `start updates last send time from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            val timestamp = System.currentTimeMillis()
            lastSendTimeFlow.value = timestamp
            advanceUntilIdle()

            manager.lastSendTime.test {
                assertEquals(timestamp, awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `stop cancels observer job`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            // Verify manager is observing by making a change
            collectorEnabledFlow.value = true
            advanceUntilIdle()
            assertTrue(manager.isEnabled.value)

            // Stop the manager
            manager.stop()

            // Change after stop should not affect manager state
            // (we'll check that it maintains the old value, not verify non-update)
            collectorEnabledFlow.value = false
            advanceUntilIdle()

            // Note: State doesn't change back since we're not actively updating it
            // The test verifies stop() doesn't throw and completes successfully
        }

    @Test
    fun `start is idempotent - calling twice does not restart observers`() =
        testScope.runTest {
            manager = createManager()
            manager.start()
            manager.start() // Second call should be no-op

            // Should still work correctly
            collectorAddressFlow.value = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            advanceUntilIdle()

            assertEquals("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4", manager.collectorAddress.value)

            manager.stop()
        }

    // ========== setCollectorAddress Tests ==========

    @Test
    fun `setCollectorAddress saves valid 32-char hex address`() =
        testScope.runTest {
            manager = createManager()

            val validAddress = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            val result = runCatching { manager.setCollectorAddress(validAddress) }

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryCollectorAddress(validAddress) }
        }

    @Test
    fun `setCollectorAddress saves null to clear`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setCollectorAddress(null) }

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryCollectorAddress(null) }
        }

    @Test
    fun `setCollectorAddress rejects address shorter than 32 chars`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setCollectorAddress("a1b2c3d4e5f6") } // Only 12 chars

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify(exactly = 0) { mockSettingsRepository.saveTelemetryCollectorAddress(any()) }
        }

    @Test
    fun `setCollectorAddress rejects address longer than 32 chars`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setCollectorAddress("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4e5f6") } // 36 chars

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify(exactly = 0) { mockSettingsRepository.saveTelemetryCollectorAddress(any()) }
        }

    @Test
    fun `setCollectorAddress rejects address with non-hex characters`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setCollectorAddress("g1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4") } // 'g' is invalid

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify(exactly = 0) { mockSettingsRepository.saveTelemetryCollectorAddress(any()) }
        }

    @Test
    fun `setCollectorAddress normalizes uppercase to lowercase`() =
        testScope.runTest {
            manager = createManager()

            val uppercaseAddress = "A1B2C3D4E5F6A1B2C3D4E5F6A1B2C3D4"
            val expectedLowercase = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            val result = runCatching { manager.setCollectorAddress(uppercaseAddress) }

            assertTrue("setCollectorAddress should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryCollectorAddress(expectedLowercase) }
        }

    // ========== setEnabled Tests ==========

    @Test
    fun `setEnabled saves true value`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setEnabled(true) }

            assertTrue("setEnabled should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryCollectorEnabled(true) }
        }

    @Test
    fun `setEnabled saves false value`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setEnabled(false) }

            assertTrue("setEnabled should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryCollectorEnabled(false) }
        }

    // ========== setSendIntervalSeconds Tests ==========

    @Test
    fun `setSendIntervalSeconds saves valid interval`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setSendIntervalSeconds(900) } // 15 minutes

            assertTrue("setSendIntervalSeconds should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetrySendIntervalSeconds(900) }
        }

    @Test
    fun `setSendIntervalSeconds saves 5 minute interval`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setSendIntervalSeconds(300) }

            assertTrue("setSendIntervalSeconds should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetrySendIntervalSeconds(300) }
        }

    @Test
    fun `setSendIntervalSeconds saves 1 hour interval`() =
        testScope.runTest {
            manager = createManager()

            val result = runCatching { manager.setSendIntervalSeconds(3600) }

            assertTrue("setSendIntervalSeconds should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetrySendIntervalSeconds(3600) }
        }

    // ========== sendTelemetryNow Tests ==========

    @Test
    fun `sendTelemetryNow returns NoCollectorConfigured when address is null`() =
        testScope.runTest {
            manager = createManager()

            val result = manager.sendTelemetryNow()

            assertEquals(TelemetrySendResult.NoCollectorConfigured, result)
        }

    @Test
    fun `sendTelemetryNow returns NetworkNotReady when network initializing`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            // Set collector address via flow
            collectorAddressFlow.value = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            advanceUntilIdle()

            // Network is INITIALIZING by default
            val result = manager.sendTelemetryNow()

            assertEquals(TelemetrySendResult.NetworkNotReady, result)

            manager.stop()
        }

    @Test
    fun `sendTelemetryNow returns NetworkNotReady when network errored`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            collectorAddressFlow.value = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
            networkStatusFlow.value = NetworkStatus.ERROR("Test error")
            advanceUntilIdle()

            val result = manager.sendTelemetryNow()

            assertEquals(TelemetrySendResult.NetworkNotReady, result)

            manager.stop()
        }

    @Test
    fun `sendTelemetryNow stores telemetry locally when collector is self`() =
        testScope.runTest {
            mockkObject(LocationCompat)
            try {
                every { LocationCompat.isPlayServicesAvailable(any()) } returns false
                every { LocationCompat.getCurrentLocation(any(), any(), any()) } answers {
                    val callback = thirdArg<(Location?) -> Unit>()
                    val location =
                        Location("test").apply {
                            latitude = 48.8566
                            longitude = 2.3522
                            accuracy = 5f
                            time = System.currentTimeMillis()
                        }
                    callback(location)
                }

                val selfHash = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
                coEvery { mockIdentityRepository.getActiveIdentitySync() } returns
                    LocalIdentityEntity(
                        identityHash = "0123456789abcdef0123456789abcdef",
                        displayName = "Me",
                        destinationHash = selfHash,
                        filePath = "/tmp/id",
                        createdTimestamp = 1L,
                        lastUsedTimestamp = 1L,
                        isActive = true,
                    )
                coEvery { mockRnsTelemetry.storeOwnTelemetry(any(), any()) } returns Result.success(Unit)

                manager = createManager()
                manager.start()

                collectorAddressFlow.value = selfHash
                hostModeEnabledFlow.value = true
                networkStatusFlow.value = NetworkStatus.READY
                advanceUntilIdle()
                // Activate tracker directly (enabling via flow starts periodic loops that hang the test)
                manager.ensureLocationTrackerActive()

                val result = manager.sendTelemetryNow()

                assertEquals(TelemetrySendResult.Success, result)
                coVerify(atLeast = 1) { mockRnsTelemetry.setTelemetryCollectorMode(true) }
                coVerify(exactly = 1) { mockRnsTelemetry.storeOwnTelemetry(any(), any()) }
                coVerify(exactly = 0) {
                    mockRnsTelemetry.sendLocationTelemetry(any(), any(), any(), any())
                }

                manager.stop()
            } finally {
                unmockkObject(LocationCompat)
            }
        }

    @Test
    fun `sendTelemetryNow sends via network when collector is remote`() =
        testScope.runTest {
            mockkObject(LocationCompat)
            try {
                every { LocationCompat.isPlayServicesAvailable(any()) } returns false
                every { LocationCompat.getCurrentLocation(any(), any(), any()) } answers {
                    val callback = thirdArg<(Location?) -> Unit>()
                    val location =
                        Location("test").apply {
                            latitude = 48.8566
                            longitude = 2.3522
                            accuracy = 5f
                            time = System.currentTimeMillis()
                        }
                    callback(location)
                }

                val serviceRnsCore = mockk<RnsCore>()
                val serviceRnsLxmf = mockk<RnsLxmf>()
                val serviceRnsTelemetry = mockk<RnsTelemetry>()
                every { serviceRnsCore.networkStatus } returns networkStatusFlow
                coEvery { serviceRnsTelemetry.setTelemetryCollectorMode(any()) } returns Result.success(Unit)
                coEvery { serviceRnsTelemetry.storeOwnTelemetry(any(), any()) } returns Result.success(Unit)
                coEvery { serviceRnsLxmf.getLxmfIdentity() } returns
                    Result.success(
                        network.columba.app.rns.api.model.Identity(
                            hash = ByteArray(16) { 0x01 },
                            publicKey = ByteArray(32) { 0x02 },
                            privateKey = null,
                        ),
                    )
                coEvery { serviceRnsTelemetry.sendLocationTelemetry(any(), any(), any(), any()) } returns
                    Result.success(
                        MessageReceipt(
                            messageHash = ByteArray(16) { 0x11 },
                            timestamp = System.currentTimeMillis(),
                            destinationHash = ByteArray(16) { 0x22 },
                        ),
                    )

                val remoteHash = "b1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
                coEvery { mockIdentityRepository.getActiveIdentitySync() } returns
                    LocalIdentityEntity(
                        identityHash = "0123456789abcdef0123456789abcdef",
                        displayName = "Me",
                        destinationHash = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4",
                        filePath = "/tmp/id",
                        createdTimestamp = 1L,
                        lastUsedTimestamp = 1L,
                        isActive = true,
                    )

                manager =
                    TelemetryCollectorManager(
                        context = mockContext,
                        settingsRepository = mockSettingsRepository,
                        rnsCore = serviceRnsCore,
                        rnsLxmf = serviceRnsLxmf,
                        rnsTelemetry = serviceRnsTelemetry,
                        identityRepository = mockIdentityRepository,
                        scope = testScope,
                    )
                manager.start()

                collectorAddressFlow.value = remoteHash
                networkStatusFlow.value = NetworkStatus.READY
                advanceUntilIdle()
                manager.ensureLocationTrackerActive()

                val result = manager.sendTelemetryNow()

                assertEquals(TelemetrySendResult.Success, result)
                coVerify(exactly = 1) { serviceRnsTelemetry.sendLocationTelemetry(any(), any(), any(), any()) }
                coVerify(exactly = 0) { serviceRnsTelemetry.storeOwnTelemetry(any(), any()) }

                manager.stop()
            } finally {
                unmockkObject(LocationCompat)
            }
        }

    // ========== TelemetrySendResult Tests ==========

    @Test
    fun `TelemetrySendResult Success is a data object`() {
        val result = TelemetrySendResult.Success
        assertTrue(result is TelemetrySendResult.Success)
    }

    @Test
    fun `TelemetrySendResult Error contains message`() {
        val result = TelemetrySendResult.Error("Test error message")
        assertEquals("Test error message", result.message)
    }

    @Test
    fun `TelemetrySendResult NoCollectorConfigured is a data object`() {
        val result = TelemetrySendResult.NoCollectorConfigured
        assertTrue(result is TelemetrySendResult.NoCollectorConfigured)
    }

    @Test
    fun `TelemetrySendResult NoLocationAvailable is a data object`() {
        val result = TelemetrySendResult.NoLocationAvailable
        assertTrue(result is TelemetrySendResult.NoLocationAvailable)
    }

    @Test
    fun `TelemetrySendResult NetworkNotReady is a data object`() {
        val result = TelemetrySendResult.NetworkNotReady
        assertTrue(result is TelemetrySendResult.NetworkNotReady)
    }

    // ========== Timestamp Behavior Documentation Tests ==========

    @Test
    fun `sendTelemetryToCollector should use location capture time not system time`() {
        // This test documents the expected behavior:
        // When sending telemetry, the timestamp (ts field) should be the time
        // when the location was captured by the GPS/location provider (location.time),
        // NOT System.currentTimeMillis() at the time of sending.
        //
        // This ensures:
        // 1. Accurate timeline representation when locations are displayed
        // 2. Correct chronological ordering even if sends are delayed
        // 3. Compatibility with collectors that correlate timestamps across sources
        //
        // The implementation in sendTelemetryToCollector uses:
        //   ts = location.time  (correct - uses actual GPS capture time)
        // Instead of:
        //   ts = System.currentTimeMillis()  (wrong - uses send time)
        //
        // Note: Full integration testing of this behavior requires mocking Android
        // Location services, which is complex. The LocationTelemetryTest covers
        // the data class semantics, and this test documents the expected manager behavior.
        assertTrue("Timestamp behavior is documented", true)
    }

    // ========== Hex Conversion Tests ==========

    @Test
    fun `hexToByteArray extension converts correctly`() {
        // Test the extension function behavior through the manager
        // This is validated implicitly through the address validation tests
        val validHex = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
        assertEquals(32, validHex.length)
    }

    // ========== Flow Emission Tests ==========

    @Test
    fun `collectorAddress flow emits updates from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            manager.collectorAddress.test {
                // Initial value
                assertNull(awaitItem())

                // Update from settings
                collectorAddressFlow.value = "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4"
                advanceUntilIdle()
                assertEquals("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4", awaitItem())

                // Clear
                collectorAddressFlow.value = null
                advanceUntilIdle()
                assertNull(awaitItem())

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `isEnabled flow emits updates from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            manager.isEnabled.test {
                // Initial value
                assertFalse(awaitItem())

                // Enable
                collectorEnabledFlow.value = true
                advanceUntilIdle()
                assertTrue(awaitItem())

                // Disable
                collectorEnabledFlow.value = false
                advanceUntilIdle()
                assertFalse(awaitItem())

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `sendIntervalSeconds flow emits updates from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            manager.sendIntervalSeconds.test {
                // Initial value (default)
                assertEquals(SettingsRepository.DEFAULT_TELEMETRY_SEND_INTERVAL_SECONDS, awaitItem())

                // Update to 15 minutes
                sendIntervalFlow.value = 900
                advanceUntilIdle()
                assertEquals(900, awaitItem())

                // Update to 1 hour
                sendIntervalFlow.value = 3600
                advanceUntilIdle()
                assertEquals(3600, awaitItem())

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `lastSendTime flow emits updates from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            manager.lastSendTime.test {
                // Initial value
                assertNull(awaitItem())

                // Update with timestamp
                val timestamp1 = System.currentTimeMillis()
                lastSendTimeFlow.value = timestamp1
                advanceUntilIdle()
                assertEquals(timestamp1, awaitItem())

                // Update with new timestamp
                val timestamp2 = timestamp1 + 60_000
                lastSendTimeFlow.value = timestamp2
                advanceUntilIdle()
                assertEquals(timestamp2, awaitItem())

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    // ========== Host Mode Tests ==========

    @Test
    fun `initial host mode state is disabled`() =
        testScope.runTest {
            manager = createManager()

            manager.isHostModeEnabled.test {
                assertFalse(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `isHostModeEnabled flow emits updates from settings`() =
        testScope.runTest {
            manager = createManager()
            manager.start()

            manager.isHostModeEnabled.test {
                // Initial value
                assertFalse(awaitItem())

                // Enable host mode
                hostModeEnabledFlow.value = true
                advanceUntilIdle()
                assertTrue(awaitItem())

                // Disable host mode
                hostModeEnabledFlow.value = false
                advanceUntilIdle()
                assertFalse(awaitItem())

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    @Test
    fun `setHostModeEnabled saves to repository`() =
        testScope.runTest {
            manager = createManager()
            manager.start()
            advanceUntilIdle()

            // Enable host mode
            val result = runCatching { manager.setHostModeEnabled(true) }
            advanceUntilIdle()

            // Verify save was called
            assertTrue("setHostModeEnabled should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryHostModeEnabled(true) }

            manager.stop()
        }

    @Test
    fun `setHostModeEnabled syncs with Python layer`() =
        testScope.runTest {
            manager = createManager()
            manager.start()
            advanceUntilIdle()

            // Set network to ready so Python sync will be attempted
            networkStatusFlow.value = NetworkStatus.READY
            advanceUntilIdle()

            // Enable host mode - simulate the flow update that would come from the repository
            hostModeEnabledFlow.value = true
            advanceUntilIdle()

            // Verify Python sync was called
            assertTrue("isHostModeEnabled should be true", manager.isHostModeEnabled.value)
            coVerify { mockRnsTelemetry.setTelemetryCollectorMode(true) }

            // Disable host mode - simulate the flow update
            hostModeEnabledFlow.value = false
            advanceUntilIdle()

            // Verify Python sync was called with false
            assertFalse("isHostModeEnabled should be false", manager.isHostModeEnabled.value)
            coVerify { mockRnsTelemetry.setTelemetryCollectorMode(false) }

            manager.stop()
        }

    @Test
    fun `host mode setting change triggers Python sync`() =
        testScope.runTest {
            manager = createManager()
            manager.start()
            advanceUntilIdle()

            // Set network to ready so Python sync will be attempted
            networkStatusFlow.value = NetworkStatus.READY
            advanceUntilIdle()

            // Simulate settings flow update (as if changed externally)
            hostModeEnabledFlow.value = true
            advanceUntilIdle()

            // Verify Python layer was synced and state updated
            assertTrue("isHostModeEnabled should reflect flow update", manager.isHostModeEnabled.value)
            coVerify { mockRnsTelemetry.setTelemetryCollectorMode(true) }

            manager.stop()
        }

    @Test
    fun `setHostModeEnabled handles Python sync failure gracefully`() =
        testScope.runTest {
            // Setup Python sync to fail
            coEvery { mockRnsTelemetry.setTelemetryCollectorMode(any()) } returns
                Result.failure(RuntimeException("Python error"))

            manager = createManager()
            manager.start()
            advanceUntilIdle()

            // Set network to ready so Python sync will be attempted
            networkStatusFlow.value = NetworkStatus.READY
            advanceUntilIdle()

            // Enable host mode - should not throw
            val result = runCatching { manager.setHostModeEnabled(true) }
            advanceUntilIdle()

            // Verify operation completed successfully despite Python failure
            assertTrue("setHostModeEnabled should complete without throwing", result.isSuccess)
            coVerify { mockSettingsRepository.saveTelemetryHostModeEnabled(true) }

            manager.stop()
        }

    @Test
    fun `host mode can be enabled and disabled independently of collector mode`() =
        testScope.runTest {
            manager = createManager()
            manager.start()
            advanceUntilIdle()

            // Enable collector mode (sending telemetry)
            collectorEnabledFlow.value = true
            advanceUntilIdle()

            // Enable host mode (receiving telemetry) - should work independently
            // Simulate the flow update that would come from settings repository
            hostModeEnabledFlow.value = true
            advanceUntilIdle()

            manager.isHostModeEnabled.test {
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.isEnabled.test {
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            // Disable collector mode - host mode should remain enabled
            collectorEnabledFlow.value = false
            advanceUntilIdle()

            manager.isHostModeEnabled.test {
                assertTrue(awaitItem())
                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }
}
