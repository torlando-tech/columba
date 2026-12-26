package network.columba.app.service

import android.app.Application
import app.cash.turbine.test
import network.columba.app.data.db.entity.LocalIdentityEntity
import network.columba.app.data.repository.IdentityRepository
import network.columba.app.repository.SettingsRepository
import network.columba.app.rns.api.RnsCore
import io.mockk.Runs
import io.mockk.clearAllMocks
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.CoroutineContext
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit tests for AutoAnnounceManager.
 * Tests the randomization logic and timer reset functionality.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class AutoAnnounceManagerTest {
    private val testDispatcher = StandardTestDispatcher()
    private lateinit var testScope: TestScope
    private lateinit var mockSettingsRepository: SettingsRepository
    private lateinit var mockIdentityRepository: IdentityRepository
    private lateinit var mockRnsCore: RnsCore
    private lateinit var manager: AutoAnnounceManager

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        testScope = TestScope(testDispatcher)

        mockSettingsRepository = mockk()
        mockIdentityRepository = mockk()
        mockRnsCore = mockk()

        // Default mock behaviors - stub all flows used by AutoAnnounceManager
        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns flowOf(false)
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns flowOf(3)
        every { mockSettingsRepository.networkChangeAnnounceTimeFlow } returns flowOf(null)
        every { mockIdentityRepository.activeIdentity } returns flowOf(null)

        manager =
            AutoAnnounceManager(
                mockSettingsRepository,
                mockIdentityRepository,
                mockRnsCore,
                testScope,
            )
    }

    @After
    fun tearDown() {
        manager.stop()
        testScope.cancel()
        Dispatchers.resetMain()
        clearAllMocks()
    }

    // ========== Randomization Logic Tests ==========
    // Tests for minute-precision randomization: base interval ±60 minutes, clamped to 60-720 minutes

    companion object {
        private const val RANDOMIZATION_RANGE_MINUTES = 60
        private const val MIN_INTERVAL_MINUTES = 60
        private const val MAX_INTERVAL_MINUTES = 720
    }

    @Test
    fun randomizationLogic_baseInterval3h_producesMinuteValuesIn2to4hRange() {
        // Test the randomization formula with minute precision
        // 3h = 180 min, ±60 min = 120-240 min range
        val baseIntervalMinutes = 3 * 60 // 180 minutes
        val results = mutableSetOf<Int>()

        // Run many iterations to verify range
        repeat(1000) {
            val randomOffsetMinutes = Random.nextInt(-RANDOMIZATION_RANGE_MINUTES, RANDOMIZATION_RANGE_MINUTES + 1)
            val actualDelayMinutes =
                (baseIntervalMinutes + randomOffsetMinutes)
                    .coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)
            results.add(actualDelayMinutes)
        }

        // Should produce values from 120 to 240 minutes (2h to 4h)
        assertTrue("Minimum should be 120 (2h)", results.min() == 120)
        assertTrue("Maximum should be 240 (4h)", results.max() == 240)
        assertTrue("All values should be in valid range", results.all { it in 120..240 })
        // Should have more than 3 unique values (minute precision, not just hour buckets)
        assertTrue("Should have minute precision (many unique values)", results.size > 3)
    }

    @Test
    fun randomizationLogic_minimumInterval1h_clampsToMinimum() {
        // 1h = 60 min, 60 - 60 = 0, but should clamp to 60
        val baseIntervalMinutes = 1 * 60 // 60 minutes
        val results = mutableSetOf<Int>()

        repeat(1000) {
            val randomOffsetMinutes = Random.nextInt(-RANDOMIZATION_RANGE_MINUTES, RANDOMIZATION_RANGE_MINUTES + 1)
            val actualDelayMinutes =
                (baseIntervalMinutes + randomOffsetMinutes)
                    .coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)
            results.add(actualDelayMinutes)
        }

        // Minimum should clamp to 60 (1h)
        // Maximum should be 120 (2h)
        assertTrue("Minimum should be clamped to 60 (1h)", results.min() == 60)
        assertTrue("Maximum should be 120 (2h)", results.max() == 120)
        assertTrue("All values should be >= 60", results.all { it >= MIN_INTERVAL_MINUTES })
    }

    @Test
    fun randomizationLogic_maximumInterval12h_clampsToMaximum() {
        // 12h = 720 min, 720 + 60 = 780, but should clamp to 720
        val baseIntervalMinutes = 12 * 60 // 720 minutes
        val results = mutableSetOf<Int>()

        repeat(1000) {
            val randomOffsetMinutes = Random.nextInt(-RANDOMIZATION_RANGE_MINUTES, RANDOMIZATION_RANGE_MINUTES + 1)
            val actualDelayMinutes =
                (baseIntervalMinutes + randomOffsetMinutes)
                    .coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)
            results.add(actualDelayMinutes)
        }

        // Minimum should be 660 (11h)
        // Maximum should clamp to 720 (12h)
        assertTrue("Minimum should be 660 (11h)", results.min() == 660)
        assertTrue("Maximum should be clamped to 720 (12h)", results.max() == 720)
        assertTrue("All values should be <= 720", results.all { it <= MAX_INTERVAL_MINUTES })
    }

    @Test
    fun randomizationLogic_randomOffsetRange_coversFullMinuteRange() {
        // Verify Random.nextInt(-60, 61) produces values from -60 to 60
        val offsets = mutableSetOf<Int>()

        repeat(10000) {
            offsets.add(Random.nextInt(-RANDOMIZATION_RANGE_MINUTES, RANDOMIZATION_RANGE_MINUTES + 1))
        }

        assertTrue("Should include -60", -60 in offsets)
        assertTrue("Should include 0", 0 in offsets)
        assertTrue("Should include 60", 60 in offsets)
        assertTrue("All offsets should be in range", offsets.all { it in -60..60 })
        // Should have many unique values (121 possible: -60 to 60 inclusive)
        assertTrue("Should have many unique offset values", offsets.size > 100)
    }

    // ========== Timer Reset Tests ==========

    @Test
    fun resetTimer_emitsSignal() =
        runTest {
            // Access the internal resetTimerSignal via reflection for testing
            val field = AutoAnnounceManager::class.java.getDeclaredField("resetTimerSignal")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val resetTimerSignal = field.get(manager) as kotlinx.coroutines.flow.MutableSharedFlow<Unit>

            resetTimerSignal.test(timeout = 5.seconds) {
                // Call resetTimer
                manager.resetTimer()

                // Should receive the signal
                awaitItem()

                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun resetTimer_multipleCallsEmitMultipleSignals() =
        runTest {
            val field = AutoAnnounceManager::class.java.getDeclaredField("resetTimerSignal")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val resetTimerSignal = field.get(manager) as kotlinx.coroutines.flow.MutableSharedFlow<Unit>

            resetTimerSignal.test(timeout = 5.seconds) {
                manager.resetTimer()
                awaitItem()

                manager.resetTimer()
                awaitItem()

                manager.resetTimer()
                awaitItem()

                cancelAndIgnoreRemainingEvents()
            }
        }

    // ========== Start/Stop Tests ==========

    @Test
    fun start_createsJobs() {
        manager.start()

        // Jobs should be created (we can't directly access them, but start shouldn't throw)
        // The manager should be in a started state
    }

    @Test
    fun stop_cancelsJobs() {
        manager.start()
        manager.stop()

        // Stop should complete without exception
        // Manager should be safe to start again
        manager.start()
        manager.stop()
    }

    @Test
    fun stop_beforeStart_doesNotThrow() {
        // Calling stop before start should be safe
        manager.stop()
    }

    @Test
    fun start_observesSettingsChanges() =
        runTest {
            val enabledFlow = MutableStateFlow(false)
            val intervalFlow = MutableStateFlow(3)

            every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
            every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow

            manager.start()
            testDispatcher.scheduler.advanceUntilIdle()

            // Change interval while disabled - should not throw
            // Note: We don't set enabled=true as that starts an infinite loop
            // that prevents test completion
            intervalFlow.value = 6
            testDispatcher.scheduler.advanceUntilIdle()

            intervalFlow.value = 12
            testDispatcher.scheduler.advanceUntilIdle()

            manager.stop()
        }

    @Test
    fun startTwice_doesNotDuplicateAnnounceLoop() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        manager.start()
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Calling start() twice must not create a second announce loop",
            1,
            announcedNames.size,
        )
    }

    @Test
    fun concurrentStarts_doNotDuplicateAnnounceLoop() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        // Hold the first start between its idempotency check and its job
        // assignments so a second start enters concurrently with null job fields.
        val firstDispatchBlocked = CountDownLatch(1)
        val releaseFirstDispatch = CountDownLatch(1)
        val secondStartReturned = CountDownLatch(1)
        val dispatchCount = AtomicInteger(0)
        val gatedDispatcher =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) {
                    if (dispatchCount.incrementAndGet() == 1) {
                        firstDispatchBlocked.countDown()
                        check(releaseFirstDispatch.await(5, TimeUnit.SECONDS)) {
                            "Timed out waiting to release first start dispatch"
                        }
                    }
                    testDispatcher.dispatch(context, block)
                }
            }
        val scope = CoroutineScope(gatedDispatcher + SupervisorJob())
        val localManager =
            AutoAnnounceManager(
                mockSettingsRepository,
                mockIdentityRepository,
                mockRnsCore,
                scope,
            )

        val firstStart = Thread { localManager.start() }
        val secondStart =
            Thread {
                localManager.start()
                secondStartReturned.countDown()
            }
        firstStart.start()
        assertTrue("First start must reach its first launch", firstDispatchBlocked.await(5, TimeUnit.SECONDS))
        secondStart.start()
        secondStartReturned.await(200, TimeUnit.MILLISECONDS)
        releaseFirstDispatch.countDown()
        firstStart.join(5000)
        secondStart.join(5000)

        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Concurrent start() calls must not create a second announce loop",
            1,
            announcedNames.size,
        )

        localManager.stop()
        scope.cancel()
    }

    @Test
    fun disablingAutoAnnounce_stopsActiveLoop() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals("Enabled auto-announce should announce immediately", 1, announcedNames.size)

        enabledFlow.value = false
        testDispatcher.scheduler.runCurrent()

        testDispatcher.scheduler.advanceTimeBy(5 * 60 * 60 * 1000L)
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Disabling auto-announce must cancel the active announce loop",
            1,
            announcedNames.size,
        )
    }

    @Test
    fun changingIntervalWhileEnabled_reschedulesWithoutImmediateAnnounce() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val announcedNames = mutableListOf<String>()
        val scheduledNextTimes = mutableListOf<Long>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } answers {
            scheduledNextTimes.add(firstArg<Long>())
        }
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals("Enabled auto-announce should announce immediately", listOf("Anonymous Peer"), announcedNames)
        assertEquals("Initial schedule must be recorded", 1, scheduledNextTimes.size)

        intervalFlow.value = 12
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Changing the interval must reschedule without announcing immediately",
            listOf("Anonymous Peer"),
            announcedNames,
        )
        assertEquals("Changing interval must reschedule the next announce", 2, scheduledNextTimes.size)
        val delayMillis = scheduledNextTimes.last() - System.currentTimeMillis()
        assertTrue(
            "A 12h interval must schedule 11-12h ahead, got ${delayMillis}ms",
            delayMillis in
                (11 * 60 * 60 * 1000L - 60_000L)..(12 * 60 * 60 * 1000L + 60_000L),
        )
    }

    @Test
    fun networkChangeReset_reschedulesWithoutImmediateAnnounce() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val networkChangeFlow = MutableStateFlow<Long?>(null)
        val announcedNames = mutableListOf<String>()
        val scheduledNextTimes = mutableListOf<Long>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockSettingsRepository.networkChangeAnnounceTimeFlow } returns networkChangeFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } answers {
            scheduledNextTimes.add(firstArg<Long>())
        }
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals("Enabled auto-announce should announce immediately", listOf("Anonymous Peer"), announcedNames)
        assertEquals("Initial schedule must be recorded", 1, scheduledNextTimes.size)

        networkChangeFlow.value = System.currentTimeMillis()
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "A network-change reset must not trigger an additional announcement",
            listOf("Anonymous Peer"),
            announcedNames,
        )
        assertEquals(
            "A network-change reset must reschedule the next announce",
            2,
            scheduledNextTimes.size,
        )
        val delayMillis = scheduledNextTimes.last() - System.currentTimeMillis()
        assertTrue(
            "A network-change reset must schedule a fresh 2-4h interval, got ${delayMillis}ms",
            delayMillis in
                (2 * 60 * 60 * 1000L - 60_000L)..(4 * 60 * 60 * 1000L + 60_000L),
        )
    }

    @Test
    fun reenablingAutoAnnounce_announcesImmediately() {
        val enabledFlow = MutableStateFlow(false)
        val intervalFlow = MutableStateFlow(3)
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertTrue("Disabled auto-announce must not announce", announcedNames.isEmpty())

        enabledFlow.value = true
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Enabling auto-announce should announce immediately",
            listOf("Anonymous Peer"),
            announcedNames,
        )
    }

    @Test
    fun identitySwitchThenIntervalChangeBeforeRestart_neverAnnouncesNewPersona() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(identity("Alice", "aliceHash"))
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        coEvery { mockIdentityRepository.getIdentity("aliceHash") } returns identity("Alice", "aliceHash")
        coEvery { mockIdentityRepository.getIdentity("bobHash") } returns identity("Bob", "bobHash")
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("Alice"), announcedNames)

        // performSwitch flips the active DB row before the service restart lands.
        activeIdentityFlow.value = identity("Bob", "bobHash")
        testDispatcher.scheduler.runCurrent()

        intervalFlow.value = 12
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Interval change during identity switch must not announce Bob or announce again",
            listOf("Alice"),
            announcedNames,
        )
    }

    @Test
    fun identitySwitchWhileDisabled_thenEnableBeforeRestart_announcesBoundIdentity() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(identity("Alice", "aliceHash"))
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        coEvery { mockIdentityRepository.getIdentity("aliceHash") } returns identity("Alice", "aliceHash")
        coEvery { mockIdentityRepository.getIdentity("bobHash") } returns identity("Bob", "bobHash")
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("Alice"), announcedNames)

        enabledFlow.value = false
        testDispatcher.scheduler.runCurrent()

        activeIdentityFlow.value = identity("Bob", "bobHash")
        testDispatcher.scheduler.runCurrent()

        enabledFlow.value = true
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Re-enabling before the service restart must announce Alice, not Bob",
            listOf("Alice", "Alice"),
            announcedNames,
        )
    }

    @Test
    fun restartAfterIdentitySwitch_bindsNewActiveIdentity() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(identity("Alice", "aliceHash"))
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        coEvery { mockIdentityRepository.getIdentity("aliceHash") } returns identity("Alice", "aliceHash")
        coEvery { mockIdentityRepository.getIdentity("bobHash") } returns identity("Bob", "bobHash")
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals(listOf("Alice"), announcedNames)

        manager.stop()
        activeIdentityFlow.value = identity("Bob", "bobHash")
        manager.start()
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Starting after a service restart must bind the newly active identity",
            listOf("Alice", "Bob"),
            announcedNames,
        )
    }

    @Test
    fun identitySwitchWhileEnabled_doesNotAnnounceNewPersonaThroughOldService() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val activeIdentityFlow = MutableStateFlow<LocalIdentityEntity?>(identity("Old Name", "oldHash"))
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        coEvery { mockIdentityRepository.getIdentity("oldHash") } returns identity("Old Name", "oldHash")
        coEvery { mockIdentityRepository.getIdentity("newHash") } returns identity("New Persona", "newHash")
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals("Enabled auto-announce should announce the bound identity", listOf("Old Name"), announcedNames)

        // performSwitch flips the active row before the service restart stops
        // this loop; the old service still holds the old identity.
        activeIdentityFlow.value = identity("New Persona", "newHash")
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "Identity switch must not announce the new persona through the old service",
            listOf("Old Name"),
            announcedNames,
        )
    }

    @Test
    fun identityRowEditWithUnchangedActiveIdentity_doesNotRestartLoop() {
        val enabledFlow = MutableStateFlow(true)
        val intervalFlow = MutableStateFlow(3)
        val activeIdentityFlow = MutableSharedFlow<LocalIdentityEntity?>(replay = 1)
        activeIdentityFlow.tryEmit(identity("Old Name", "oldHash"))
        val announcedNames = mutableListOf<String>()

        every { mockSettingsRepository.autoAnnounceEnabledFlow } returns enabledFlow
        every { mockSettingsRepository.autoAnnounceIntervalHoursFlow } returns intervalFlow
        every { mockIdentityRepository.activeIdentity } returns activeIdentityFlow
        coEvery { mockIdentityRepository.getIdentity("oldHash") } returns identity("Old Name", "oldHash")
        coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
        coEvery { mockSettingsRepository.saveNextAutoAnnounceTime(any()) } just Runs
        coEvery { mockRnsCore.triggerAutoAnnounce(any()) } answers {
            announcedNames.add(firstArg<String>())
            Result.success(Unit)
        }

        manager.start()
        testDispatcher.scheduler.runCurrent()
        assertEquals(1, announcedNames.size)

        // An inactive identity edit invalidates Room's activeIdentity query even
        // though the active hash/name pair did not change.
        activeIdentityFlow.tryEmit(identity("Old Name", "oldHash"))
        testDispatcher.scheduler.runCurrent()

        assertEquals(
            "An unchanged active identity must not restart the announce loop",
            listOf("Old Name"),
            announcedNames,
        )
    }

    // ========== Network Change Observer Tests ==========

    // TODO: This test is flaky due to SharedFlow timing issues with TestDispatcher.
    //       The test verifies internal implementation via reflection, which is an anti-pattern.
    //       The core functionality is already covered by resetTimer_emitsSignal() test.
    //       Refactor to test observable behavior (e.g., actual announce sent) instead.
    @Ignore("Flaky: SharedFlow timing with TestDispatcher when testing via reflection")
    @Test
    fun networkChangeObserver_resetsTimerOnTimestampChange() =
        runTest {
            // Create the flow BEFORE setting up the mock so it can be used consistently
            val networkChangeFlow = MutableStateFlow<Long?>(null)
            every { mockSettingsRepository.networkChangeAnnounceTimeFlow } returns networkChangeFlow

            // Create a fresh manager with the updated mock
            val testManager =
                AutoAnnounceManager(
                    mockSettingsRepository,
                    mockIdentityRepository,
                    mockRnsCore,
                    testScope,
                )

            // Access the private resetTimerSignal
            val field = AutoAnnounceManager::class.java.getDeclaredField("resetTimerSignal")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val resetTimerSignal = field.get(testManager) as kotlinx.coroutines.flow.MutableSharedFlow<Unit>

            // Set up collector BEFORE starting the manager
            var emissionReceived = false
            val collectorJob =
                testScope.launch {
                    resetTimerSignal.collect { emissionReceived = true }
                }

            // Let the collector set up
            testDispatcher.scheduler.runCurrent()

            // Now start the manager which will start its own network change observer
            testManager.start()
            testDispatcher.scheduler.advanceUntilIdle()

            // Emit a network change timestamp (non-null value triggers reset)
            networkChangeFlow.value = System.currentTimeMillis()

            // Advance to process all coroutines
            testDispatcher.scheduler.advanceUntilIdle()

            // Verify reset signal was emitted
            assertTrue("Reset signal should be emitted on network change", emissionReceived)

            collectorJob.cancel()
            testManager.stop()
        }

    @Test
    fun networkChangeObserver_ignoresNullTimestamp() =
        runTest {
            val networkChangeFlow = MutableStateFlow<Long?>(null)
            every { mockSettingsRepository.networkChangeAnnounceTimeFlow } returns networkChangeFlow

            val field = AutoAnnounceManager::class.java.getDeclaredField("resetTimerSignal")
            field.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val resetTimerSignal = field.get(manager) as kotlinx.coroutines.flow.MutableSharedFlow<Unit>

            manager.start()
            testDispatcher.scheduler.advanceUntilIdle()

            resetTimerSignal.test(timeout = 2.seconds) {
                // Emit null - should NOT trigger reset
                networkChangeFlow.value = null
                testDispatcher.scheduler.advanceUntilIdle()

                // Should not receive any signal
                expectNoEvents()

                cancelAndIgnoreRemainingEvents()
            }

            manager.stop()
        }

    // ========== Display-name freshness (stale re-announce regression) ==========
    // A display-name edit does NOT restart the auto-announce loop, so the loop
    // must re-read the bound identity's name each tick. These pin the decision
    // in resolveCurrentDisplayName: a fresh name read by the loop's identity
    // hash wins over the value captured when the loop started, a cleared (blank)
    // name degrades to the fallback, and an identity switch can't hand a fresh
    // name onto a stale destination.
    //
    // (Driving the full infinite while(true) loop under StandardTestDispatcher
    // is the flaky SharedFlow-timing path already @Ignore'd above; a bounded
    // variant of that is kept below as loopLevelPassesFreshNameToAnnounce.)

    private fun identity(
        displayName: String,
        identityHash: String = "hash",
        isActive: Boolean = true,
    ): network.columba.app.data.db.entity.LocalIdentityEntity =
        network.columba.app.data.db.entity.LocalIdentityEntity(
            identityHash = identityHash,
            displayName = displayName,
            destinationHash = "dest",
            filePath = "",
            createdTimestamp = 0,
            lastUsedTimestamp = 0,
            isActive = isActive,
        )

    @Test
    fun resolveCurrentDisplayName_prefersFreshDbNameOverStaleCaptured() =
        runTest {
            // Loop bound to "hash" with the old name; the user has since renamed.
            coEvery { mockIdentityRepository.getIdentity("hash") } returns identity("New Name")

            val resolved = manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Old Name")

            assertEquals("New Name", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_fallsBackToCapturedWhenIdentityMissing() =
        runTest {
            // The bound identity row no longer exists (deleted / not yet written).
            coEvery { mockIdentityRepository.getIdentity("hash") } returns null

            val resolved = manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Captured Name")

            assertEquals("Captured Name", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_fallsBackToAnonymousWhenNoIdentityOrCaptured() =
        runTest {
            // No bound identity hash was captured and nothing is in the DB.
            val resolved = manager.resolveCurrentDisplayName(identityHash = null, fallback = null)

            assertEquals("Anonymous Peer", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_clearedNameAnnouncesAsAnonymous() =
        runTest {
            // The bound row exists but its name is blank: the user cleared a
            // previously nonblank name. Must announce as anonymous, NOT re-broadcast
            // the loop-start fallback (the removed name).
            coEvery { mockIdentityRepository.getIdentity("hash") } returns identity("   ")

            val resolved = manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Captured Name")

            assertEquals("Anonymous Peer", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_clearedEmptyNameAnnouncesAsAnonymous() =
        runTest {
            // Explicitly cleared (empty string) - same as the blank case: the
            // removed name must not be re-announced.
            coEvery { mockIdentityRepository.getIdentity("hash") } returns identity("")

            val resolved = manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Captured Name")

            assertEquals("Anonymous Peer", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_degradesToFallbackWhenRepositoryFails() =
        runTest {
            coEvery { mockIdentityRepository.getIdentity("hash") } throws IllegalStateException("db down")

            val resolved = manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Captured Name")

            assertEquals("Captured Name", resolved)
        }

    @Test
    fun resolveCurrentDisplayName_rethrowsCancellationInsteadOfSwallowingIt() =
        runTest {
            // Stopping the manager cancels the loop; a CancellationException from
            // the read must propagate so the loop ends immediately, not log a
            // spurious "read failure" and continue with the fallback.
            coEvery { mockIdentityRepository.getIdentity("hash") } throws kotlinx.coroutines.CancellationException()

            var thrown: Exception? = null
            try {
                manager.resolveCurrentDisplayName(identityHash = "hash", fallback = "Captured Name")
            } catch (e: kotlinx.coroutines.CancellationException) {
                thrown = e
            }

            assertTrue(
                "Cancellation must be rethrown, not swallowed, but was: $thrown",
                thrown is kotlinx.coroutines.CancellationException,
            )
        }

    @Test
    fun resolveCurrentDisplayName_usesBoundIdentityNotCurrentActiveOnSwitch() =
        runTest {
            // An identity switch rewrites the active row before the old loop's
            // service restart lands. The resolver reads by the loop's identity
            // hash, so it returns the OLD identity's name and never consults the
            // (now different) active identity - the old destination keeps its
            // own name until it is torn down.
            coEvery { mockIdentityRepository.getIdentity("oldHash") } returns identity("Old Name", "oldHash")
            // The active identity has already switched to a different persona.
            coEvery { mockIdentityRepository.getActiveIdentitySync() } returns identity("New Persona", "newHash")

            val resolved = manager.resolveCurrentDisplayName(identityHash = "oldHash", fallback = "Old Name")

            assertEquals("Old Name", resolved)
        }

    // ========== Loop wiring: the announce tick passes the resolved name =======
    // Guards against the announce loop silently stopping using the resolver.
    // performAnnounceTick is the exact code path startAnnounceLoop runs each
    // tick; if it ever stopped using the fresh-name resolver, this test would
    // fail because triggerAutoAnnounce would receive the stale captured name.

    @Test
    fun performAnnounceTickPassesFreshNameToAnnounce() =
        runTest {
            // The loop is bound to "hash" and started with the old name; the user
            // has since renamed it. The tick must re-read the fresh name and pass
            // it to triggerAutoAnnounce - not the stale captured value.
            val announcedNames = mutableListOf<String>()
            coEvery { mockRnsCore.triggerAutoAnnounce(any<String>()) } answers {
                announcedNames.add(firstArg<String>())
                Result.success(Unit)
            }
            coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
            coEvery { mockIdentityRepository.getIdentity("hash") } returns identity("New Name")

            // Drive one real announce tick (the loop's per-tick code path).
            manager.performAnnounceTick(identityHash = "hash", fallback = "Old Name")

            assertEquals(
                "The tick must pass the fresh name, not the stale captured one",
                listOf("New Name"),
                announcedNames,
            )
        }

    @Test
    fun performAnnounceTickPassesFallbackWhenBoundIdentityMissing() =
        runTest {
            // The bound identity row no longer exists: the tick must fall back to
            // the loop-start name rather than an empty/anonymous announce.
            val announcedNames = mutableListOf<String>()
            coEvery { mockRnsCore.triggerAutoAnnounce(any<String>()) } answers {
                announcedNames.add(firstArg<String>())
                Result.success(Unit)
            }
            coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
            coEvery { mockIdentityRepository.getIdentity("hash") } returns null

            manager.performAnnounceTick(identityHash = "hash", fallback = "Captured Name")

            assertEquals(listOf("Captured Name"), announcedNames)
        }

    @Test
    fun performAnnounceTickAnnouncesAnonymousWhenNameCleared() =
        runTest {
            // The loop was bound to "hash" and started with "Old Name"; the user
            // has since CLEARED the name (the DB row now holds a blank string).
            // The tick must announce as anonymous, NOT re-broadcast the removed
            // "Old Name" captured when the loop started.
            val announcedNames = mutableListOf<String>()
            coEvery { mockRnsCore.triggerAutoAnnounce(any<String>()) } answers {
                announcedNames.add(firstArg<String>())
                Result.success(Unit)
            }
            coEvery { mockSettingsRepository.saveLastAutoAnnounceTime(any<Long>()) } just Runs
            coEvery { mockIdentityRepository.getIdentity("hash") } returns identity("")

            manager.performAnnounceTick(identityHash = "hash", fallback = "Old Name")

            assertEquals(
                "A cleared name must announce as anonymous, not the removed name",
                listOf("Anonymous Peer"),
                announcedNames,
            )
        }
}
