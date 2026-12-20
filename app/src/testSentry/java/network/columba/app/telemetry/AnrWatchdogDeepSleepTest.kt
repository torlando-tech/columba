package network.columba.app.telemetry

import android.app.Application
import android.os.Looper
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * Reproduction of COLUMBA-2V with the production clock wiring: the watchdog must measure stall
 * time on the uptime clock (the domain its tick is scheduled on), so a device that deep-sleeps
 * and wakes with the app visible reports nothing — even though `elapsedRealtime` advanced by the
 * whole sleep.
 *
 * The first test exercises [AnrWatchdog]'s default `nowMillis` (never overridden) and fails if it
 * drifts back to a clock that counts sleep: Robolectric's `ShadowSystemClock.simulateDeepSleep`
 * advances only the realtime clock and leaves uptime frozen, exactly like real CPU suspend, so a
 * reverted default reports a stall whose duration equals the sleep.
 *
 * The second test is the overcorrection control on an explicitly injected real-time clock: a main
 * looper that is never pumped cannot run its tick, and the watchdog must report it as a stall.
 * (It avoids the default clock because the paused-mode shadow clock and the looper scheduler can
 * disagree about uptime across clock jumps; the real-stall reporting path with production
 * defaults is additionally covered by `AnrWatchdogBarrierTest`.)
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AnrWatchdogDeepSleepTest {
    private val stalls = ConcurrentLinkedQueue<ApplicationNotResponding>()
    private lateinit var watchdog: AnrWatchdog

    @Before
    fun setUp() {
        stalls.clear()
    }

    @After
    fun tearDown() {
        if (this::watchdog.isInitialized) watchdog.stop()
    }

    private fun startWatchdog(nowMillis: () -> Long) {
        watchdog =
            AnrWatchdog(
                context = Application(),
                onStall = { stalls.add(it) },
                thresholdMillis = THRESHOLD_MILLIS,
                rateLimitMillis = 0,
                watchIntervalMillis = 50,
                nowMillis = nowMillis,
                visible = { true },
            ).also { it.start() }
    }

    /** Runs the main looper for [wallMillis] of real time so the tick advances and anchors. */
    private fun pumpLooper(wallMillis: Long) {
        val shadow = shadowOf(Looper.getMainLooper())
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(wallMillis)
        while (System.nanoTime() < deadline) {
            shadow.idleFor(250, TimeUnit.MILLISECONDS)
            Thread.sleep(5)
        }
    }

    /**
     * Waits for the MIN_PRIORITY watchdog worker to observe the current clock state, polling up
     * to [timeoutMillis]. The worker can be starved on a loaded box, so a fixed sleep is not a
     * reliable "it looked" signal.
     */
    private fun awaitWorkerObservation(timeoutMillis: Long): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (stalls.isNotEmpty()) return true
            Thread.sleep(50)
        }
        return stalls.isNotEmpty()
    }

    @Test
    fun `deep sleep gap is not reported as a stall by the default clock`() {
        startWatchdog(nowMillis = AnrWatchdog.DEFAULT_NOW_MILLIS)
        pumpLooper(wallMillis = 2 * THRESHOLD_MILLIS)

        // The device sleeps: realtime (elapsed) jumps past the threshold, uptime freezes.
        ShadowSystemClock.simulateDeepSleep(Duration.ofSeconds(10))
        // Give the worker ample opportunity to wrongly report the sleep gap; on a clock that
        // counts sleep (the pre-fix `elapsedRealtime` default) it does, within one cycle.
        val wronglyReported = awaitWorkerObservation(timeoutMillis = 10_000)

        assertTrue(
            "Sleep gap was reported as a main-thread stall: " +
                stalls.joinToString { it.message ?: "" },
            !wronglyReported,
        )
    }

    @Test
    fun `main looper that never runs its tick is still reported as a stall`() {
        // Real-time clock, same as AnrWatchdogBarrierTest: wall time passes while the looper is
        // never pumped, so the tick cannot run and the watchdog must report a genuine stall.
        startWatchdog(nowMillis = { System.nanoTime() / 1_000_000 })

        val reported = awaitWorkerObservation(timeoutMillis = 10_000)

        assertTrue(
            "A genuinely stalled main thread was not reported: " +
                stalls.joinToString { it.message ?: "" },
            reported,
        )
    }

    private companion object {
        const val THRESHOLD_MILLIS = 1_000L
    }
}
