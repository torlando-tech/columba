package network.columba.app.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnrWatchdogTest {
    @Test
    fun `advancing ticks never capture`() {
        val tracker = AnrStallTracker(thresholdMillis = 5_000, rateLimitMillis = 60_000)
        var tick = 0L
        var now = 1_000L
        repeat(40) {
            assertNull(tracker.cycle(tick++, now, visible = true))
            now += 500
        }
    }

    @Test
    fun `captures once a visible stall crosses the threshold`() {
        val tracker = AnrStallTracker(thresholdMillis = 5_000, rateLimitMillis = 60_000)
        assertNull(tracker.cycle(3, 1_000, visible = true))
        // Ticker frozen since 1_000; main thread resumes only on later cycles.
        assertNull(tracker.cycle(3, 5_000, visible = true))
        assertEquals(5_000L, tracker.cycle(3, 6_000, visible = true))
    }

    @Test
    fun `one capture per stall episode even while the block continues`() {
        val tracker = AnrStallTracker(thresholdMillis = 5_000, rateLimitMillis = 0)
        assertNull(tracker.cycle(7, 1_000, visible = true))
        assertEquals(6_000L, tracker.cycle(7, 7_000, visible = true))
        assertNull(tracker.cycle(7, 8_000, visible = true))
        assertNull(tracker.cycle(7, 30_000, visible = true))
        // Recovery resets the episode; a fresh stall captures again.
        assertNull(tracker.cycle(8, 31_000, visible = true))
        assertNull(tracker.cycle(8, 32_000, visible = true))
        assertEquals(6_000L, tracker.cycle(8, 37_000, visible = true))
    }

    @Test
    fun `background stalls never capture and a later foreground stall keeps the full duration`() {
        val tracker = AnrStallTracker(thresholdMillis = 5_000, rateLimitMillis = 60_000)
        assertNull(tracker.cycle(4, 1_000, visible = true))
        for (now in 2_000L..30_000L step 1_000) {
            assertNull(tracker.cycle(4, now, visible = false))
        }
        assertEquals(29_000L, tracker.cycle(4, 30_000, visible = true))
    }

    @Test
    fun `episodes respect the capture rate limit after recovery`() {
        val tracker = AnrStallTracker(thresholdMillis = 1_000, rateLimitMillis = 60_000)
        assertNull(tracker.cycle(1, 10_000, visible = true))
        assertEquals(2_000L, tracker.cycle(1, 12_000, visible = true))
        assertNull(tracker.cycle(2, 13_000, visible = true))
        // Second stall finishes inside the window: suppressed.
        assertNull(tracker.cycle(2, 20_000, visible = true))
        assertNull(tracker.cycle(3, 21_000, visible = true))
        assertNull(tracker.cycle(3, 30_000, visible = true))
        // Still inside the 60_000 window anchored at the 12_000 capture: suppressed.
        assertNull(tracker.cycle(3, 31_000, visible = true))
        assertNull(tracker.cycle(3, 71_000, visible = true))
        // Past the window: captured.
        assertEquals(51_000L, tracker.cycle(3, 72_000, visible = true))
    }

    @Test
    fun `stall event carries numeric message and main thread frames only`() {
        val frames = arrayOf(StackTraceElement("network.columba.app.ui.MapScreen", "draw", "MapScreen.kt", 42))
        val stall = ApplicationNotResponding(5_500, frames)
        assertEquals("Main thread blocked for 5500 ms", stall.message)
        assertEquals(frames.toList(), stall.stackTrace.toList())
    }

    /**
     * COLUMBA-2V / COLUMBA-F4: the caller must pass `uptimeMillis`-domain time — the same clock
     * the tick is scheduled on. A device that sleeps right after the last tick then wakes with
     * the app visible must not report a stall: on uptime, the sleep gap contributes nothing, so
     * the watchdog's first post-wake cycle sees almost no blocked time even though wall time
     * (and the old `elapsedRealtime`-based measurement) says minutes passed. A real awake stall
     * of the same shape still captures.
     */
    @Test
    fun `sleep gap between last tick and post-wake cycle is not blocked time`() {
        val tracker = AnrStallTracker(thresholdMillis = 5_000, rateLimitMillis = 60_000)
        // Last tick just before the device slept; uptime freezes during sleep.
        assertNull(tracker.cycle(10, 1_000, visible = true))
        // First post-wake cycles: only the awake time since the tick counts.
        assertNull(tracker.cycle(10, 1_200, visible = true))
        assertNull(tracker.cycle(10, 1_700, visible = true))
        // A genuinely frozen main thread across awake time still reports: blocked time is
        // measured from the first frozen cycle (1_000), not re-anchored at each post-wake one.
        assertEquals(6_000L, tracker.cycle(10, 7_000, visible = true))
    }
}
