// Context, SharedPreferences and the repository collaborators follow the sibling
// RNodeWizardViewModel tests; the scan-relevant collaborators are stubbed explicitly.
@file:Suppress("NoRelaxedMocks")

package network.columba.app.viewmodel

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import androidx.lifecycle.viewModelScope
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import network.columba.app.repository.InterfaceRepository
import network.columba.app.service.InterfaceConfigManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Reproductions for the ANR Sentry reported against the RNode wizard (COLUMBA-F7) and the
 * cancellation gap its fix introduced:
 *
 * 1. `BluetoothLeScanner.startScan`/`stopScan` block the calling thread on scanner
 *    registration (`BleScanCallbackWrapper.startRegistration` waits on the binder). Called
 *    from a `viewModelScope` launch they ran on the main thread and froze the UI — the start
 *    must happen off the main thread.
 * 2. The stop was a queued IO block after `delay(SCAN_DURATION_MS)`. Cancelling the scope
 *    mid-scan (wizard closed) skipped it and left the scanner registered, draining battery —
 *    the stop must be `NonCancellable`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RNodeWizardViewModelScanLifecycleTest {
    private val testDispatcher = StandardTestDispatcher()

    private lateinit var context: Context
    private lateinit var bluetoothManager: BluetoothManager
    private lateinit var bluetoothAdapter: BluetoothAdapter
    private lateinit var scanner: BluetoothLeScanner
    private lateinit var viewModel: RNodeWizardViewModel

    private lateinit var interfaceRepository: InterfaceRepository
    private lateinit var configManager: InterfaceConfigManager

    private val mainThread = Thread.currentThread()
    private val startScanThread = AtomicReference<Thread>()
    private val startScanCalled = CountDownLatch(1)
    private val stopScanCount = AtomicInteger()
    private val stopScanCalled = CountDownLatch(1)

    private fun runViewModelTest(testBody: suspend TestScope.() -> Unit) =
        runTest {
            viewModel = RNodeWizardViewModel(context, interfaceRepository, configManager)
            testBody()
        }

    /**
     * Lets the IO→Main completion hops of the scan coroutine land, then drains the scheduler,
     * so no background continuation touches Dispatchers.Main after the test resets it.
     */
    private fun settleBackgroundWork() {
        repeat(5) {
            Thread.sleep(25)
            testDispatcher.scheduler.advanceUntilIdle()
        }
    }

    /**
     * Awaits [latch] while re-pumping the scheduler: hops between the real IO dispatcher and
     * the Main test dispatcher can only progress while this thread runs scheduler tasks.
     */
    private fun awaitWithPumping(latch: CountDownLatch): Boolean {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!latch.await(25, TimeUnit.MILLISECONDS)) {
            testDispatcher.scheduler.advanceUntilIdle()
            if (System.nanoTime() > deadline) return false
        }
        return true
    }

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        context = mockk(relaxed = true)
        interfaceRepository = mockk(relaxed = true)
        configManager = mockk(relaxed = true)
        bluetoothManager = mockk(relaxed = true)
        bluetoothAdapter = mockk(relaxed = true)
        scanner = mockk()

        every { context.getSharedPreferences(any(), any()) } returns mockk(relaxed = true)
        every { context.getSystemService(Context.BLUETOOTH_SERVICE) } returns bluetoothManager
        every { bluetoothManager.adapter } returns bluetoothAdapter
        every { bluetoothAdapter.bluetoothLeScanner } returns scanner
        every { bluetoothAdapter.bondedDevices } returns emptySet()

        // The mockable android.jar reduces builders to null-returning stubs; the VM's
        // ScanFilter/ScanSettings chains need self-returning builder mocks.
        mockkConstructor(ScanFilter.Builder::class)
        every { anyConstructed<ScanFilter.Builder>().setServiceUuid(any<ParcelUuid>()) } answers { self as ScanFilter.Builder }
        every { anyConstructed<ScanFilter.Builder>().build() } returns mockk<ScanFilter>()
        mockkConstructor(ScanSettings.Builder::class)
        every { anyConstructed<ScanSettings.Builder>().setScanMode(any<Int>()) } answers { self as ScanSettings.Builder }
        every { anyConstructed<ScanSettings.Builder>().build() } returns mockk<ScanSettings>()

        every {
            scanner.startScan(any<List<ScanFilter>>(), any<ScanSettings>(), any<ScanCallback>())
        } answers {
            startScanThread.set(Thread.currentThread())
            startScanCalled.countDown()
        }
        every { scanner.stopScan(any<ScanCallback>()) } answers {
            stopScanCount.incrementAndGet()
            stopScanCalled.countDown()
        }
    }

    @After
    fun tearDown() {
        testDispatcher.scheduler.advanceUntilIdle()
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `startScan never runs on the main thread`() =
        runViewModelTest {
            viewModel.startDeviceScan()
            runCurrent() // launch → suspends at the IO context
            assertTrue(startScanCalled.await(5, TimeUnit.SECONDS))

            assertTrue(
                "startScan blocked the main thread (COLUMBA-F7): ran on " + startScanThread.get(),
                startScanThread.get() !== mainThread,
            )
            viewModel.viewModelScope.cancel()
            settleBackgroundWork()
        }

    @Test
    fun `cancelling the scope mid-scan still stops the scanner`() =
        runViewModelTest {
            viewModel.startDeviceScan()
            runCurrent()
            assertTrue(startScanCalled.await(5, TimeUnit.SECONDS))
            runCurrent() // resume into delay(SCAN_DURATION_MS)
            // Closing the wizard cancels the scope while the scan is pending.
            viewModel.viewModelScope.cancel()
            // The cancellation surfaces on the test scheduler; pump it so the finally runs.
            advanceUntilIdle()

            assertTrue(
                "Cancelled scan never unregistered the scanner",
                awaitWithPumping(stopScanCalled),
            )
            settleBackgroundWork()
        }

    @Test
    fun `a completed scan stops the scanner exactly once`() =
        runViewModelTest {
            viewModel.startDeviceScan()
            runCurrent()
            assertTrue(startScanCalled.await(5, TimeUnit.SECONDS))
            advanceUntilIdle()
            assertTrue(awaitWithPumping(stopScanCalled))

            assertEquals(1, stopScanCount.get())
            settleBackgroundWork()
        }
}
