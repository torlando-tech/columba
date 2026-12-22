package network.columba.app.rns.host

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import network.columba.app.rns.api.BackendCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RNodeBatteryPollerTest {
    private fun capabilities(supported: Boolean): BackendCapabilities =
        BackendCapabilities.UNKNOWN.copy(
            interfaces =
                BackendCapabilities.InterfaceCaps(
                    hotReloadInterfaces = false,
                    rnodeBatteryReporting =
                        if (supported) {
                            BackendCapabilities.Support.FULL
                        } else {
                            BackendCapabilities.Support.UNSUPPORTED
                        },
                ),
        )

    @Test
    fun `ten minutes of TCP-only service costs zero RNode reads and updates`() =
        runTest {
            val caps = MutableStateFlow(capabilities(true))
            val available = MutableStateFlow(false)
            var reads = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        reads++
                        82
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            advanceTimeBy(600_000)

            assertEquals(0, reads)
            assertTrue(published.isEmpty())
            job.cancel()
        }

    @Test
    fun `unsupported capability never reads even when availability reports true`() =
        runTest {
            val caps = MutableStateFlow(capabilities(false))
            val available = MutableStateFlow(true)
            var reads = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        reads++
                        82
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            advanceTimeBy(600_000)

            assertEquals(0, reads)
            assertTrue(published.isEmpty())
            job.cancel()
        }

    @Test
    fun `insertion starts immediately, removal clears once and stops reading`() =
        runTest {
            val caps = MutableStateFlow(capabilities(true))
            val available = MutableStateFlow(false)
            var reads = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        reads++
                        82
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            runCurrent()
            assertEquals(0, reads)

            available.value = true
            runCurrent()
            assertEquals(1, reads)
            assertEquals(listOf(82), published)

            advanceTimeBy(15_001)
            assertEquals(2, reads)
            assertEquals(listOf(82, 82), published)

            available.value = false
            runCurrent()
            assertEquals(2, reads)
            assertEquals(listOf(82, 82, -1), published)

            advanceTimeBy(600_000)
            assertEquals(2, reads)
            assertEquals(listOf(82, 82, -1), published)

            available.value = true
            runCurrent()
            assertEquals(3, reads)
            assertEquals(listOf(82, 82, -1, 82), published)
            job.cancel()
        }

    @Test
    fun `unknown absent battery preserves availability and cadence while relevant`() =
        runTest {
            val caps = MutableStateFlow(capabilities(true))
            val available = MutableStateFlow(true)
            var reads = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        reads++
                        -1
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            runCurrent()
            assertEquals(1, reads)
            assertEquals(listOf(-1), published)
            assertTrue(available.value)

            advanceTimeBy(15_001)
            assertEquals(2, reads)
            assertEquals(listOf(-1, -1), published)
            assertTrue(available.value)

            available.value = false
            runCurrent()
            assertEquals(2, reads)
            assertEquals(listOf(-1, -1, -1), published)
            assertEquals(3, published.size)
            job.cancel()
        }

    @Test
    fun `capability change clears stale value once and resumes on re-support`() =
        runTest {
            val caps = MutableStateFlow(capabilities(true))
            val available = MutableStateFlow(true)
            var reads = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        reads++
                        61
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            runCurrent()
            assertEquals(listOf(61), published)

            caps.value = capabilities(false)
            runCurrent()
            assertEquals(listOf(61, -1), published)
            advanceTimeBy(600_000)
            assertEquals(1, reads)
            assertEquals(listOf(61, -1), published)

            caps.value = capabilities(true)
            runCurrent()
            assertEquals(2, reads)
            assertEquals(listOf(61, -1, 61), published)
            job.cancel()
        }

    @Test
    fun `transient read failure publishes absent but keeps polling while available`() =
        runTest {
            val caps = MutableStateFlow(capabilities(true))
            val available = MutableStateFlow(true)
            var attempts = 0
            val published = mutableListOf<Int>()
            val job =
                RNodeBatteryPoller(
                    capabilities = caps,
                    rnodeAvailable = available,
                    readBattery = {
                        attempts++
                        if (attempts == 1) error("transient read failure")
                        73
                    },
                    publishBattery = { published += it },
                ).start(backgroundScope)

            runCurrent()
            assertEquals(listOf(-1), published)
            assertEquals(1, attempts)

            advanceTimeBy(15_001)
            assertEquals(listOf(-1, 73), published)
            assertEquals(2, attempts)
            job.cancel()
        }
}
