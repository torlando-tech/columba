package network.columba.app.domain.scheduling

import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpiryDeadlineSchedulerTest {
    @Test
    fun `policy stops without finite sessions and delays positively before expired boundary`() {
        assertEquals(ExpiryDecision.Stop, ExpiryDeadlinePolicy.decide(ExpiryScheduleState(null, 1000L)))
        assertEquals(
            ExpiryDecision.Delay(101L),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(earliestEndTimeMs = 1900L, nowMs = 1800L)),
        )
        assertEquals(
            ExpiryDecision.Delay(1L),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(earliestEndTimeMs = 1900L, nowMs = 1900L)),
        )
        assertEquals(
            ExpiryDecision.Execute(1900L),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(earliestEndTimeMs = 1900L, nowMs = 1901L)),
        )
    }

    @Test
    fun `policy caps far anchors at the safety bound and saturates Long MAX without overflow`() {
        assertEquals(
            ExpiryDecision.Delay(ExpiryDeadlinePolicy.MAX_SAFE_WAIT_MS),
            ExpiryDeadlinePolicy.decide(
                ExpiryScheduleState(
                    earliestEndTimeMs = 1000L + ExpiryDeadlinePolicy.MAX_SAFE_WAIT_MS * 2,
                    nowMs = 1000L,
                ),
            ),
        )
        assertEquals(
            ExpiryDecision.Delay(ExpiryDeadlinePolicy.MAX_SAFE_WAIT_MS),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(Long.MAX_VALUE, 1000L)),
        )
        assertEquals(
            ExpiryDecision.Execute(Long.MAX_VALUE),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(Long.MAX_VALUE, Long.MAX_VALUE)),
        )
    }

    @Test
    fun `policy clamps negative clock values to a positive safety wait`() {
        assertEquals(
            ExpiryDecision.Delay(ExpiryDeadlinePolicy.MAX_SAFE_WAIT_MS),
            ExpiryDeadlinePolicy.decide(ExpiryScheduleState(earliestEndTimeMs = 1000L, nowMs = -1L)),
        )
    }

    @Test
    fun `worker delays to the strict expiry boundary and stops after executing once`() =
        runTest {
            val clock = MutableSchedulerClock(startAtMillis = 1_000_000L - testScheduler.currentTime)
            clock.scheduler = testScheduler
            val wakeup = WakeupGate()
            var earliestEndTimeMs: Long? = 1_900_000L
            var executeCount = 0
            val decisions = mutableListOf<ExpiryDecision>()
            val worker = ExpiryDeadlineWorker(clock, wakeup)

            backgroundScope.launch {
                worker.run(
                    readState = {
                        ExpiryScheduleState(
                            earliestEndTimeMs = earliestEndTimeMs,
                            nowMs = 0L,
                        )
                    },
                    execute = {
                        executeCount++
                        earliestEndTimeMs = null
                    },
                    onDecision = { decisions += it },
                )
            }
            runCurrent()
            assertEquals(ExpiryDecision.Delay(900_001L), decisions.single())
            assertEquals(0, executeCount)

            advanceTimeBy(900_000L)
            runCurrent()
            assertEquals("expiry still closed at exact endTime equality", 0, executeCount)

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, executeCount)
            assertEquals(
                ExpiryDecision.Execute(1_900_000L),
                decisions.filterIsInstance<ExpiryDecision.Execute>().single(),
            )
            assertEquals(ExpiryDecision.Stop, decisions.last())
            assertTrue(earliestEndTimeMs == null)
        }

    @Test
    fun `worker wakes on session edits and re-arms to the new earliest expiry`() =
        runTest {
            val clock = MutableSchedulerClock(startAtMillis = 1_000_000L - testScheduler.currentTime)
            clock.scheduler = testScheduler
            val wakeup = WakeupGate()
            var earliestEndTimeMs: Long? = 1_010_000L
            var executeCount = 0
            val decisions = mutableListOf<ExpiryDecision>()
            val worker = ExpiryDeadlineWorker(clock, wakeup)

            backgroundScope.launch {
                worker.run(
                    readState = {
                        ExpiryScheduleState(
                            earliestEndTimeMs = earliestEndTimeMs,
                            nowMs = 0L,
                        )
                    },
                    execute = {
                        executeCount++
                        earliestEndTimeMs = null
                    },
                    onDecision = { decisions += it },
                )
            }
            runCurrent()
            assertEquals(ExpiryDecision.Delay(10_001L), decisions.single())

            advanceTimeBy(5_000L)
            runCurrent()
            earliestEndTimeMs = 1_005_000L
            wakeup.signal()
            runCurrent()
            assertEquals(
                "edit at exact expiry equality must wait one millisecond, never zero",
                ExpiryDecision.Delay(1L),
                decisions.last(),
            )
            assertEquals(0, executeCount)

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(1, executeCount)
            assertEquals(ExpiryDecision.Stop, decisions.last())
        }
}

private class MutableSchedulerClock(
    private val startAtMillis: Long,
) : Clock() {
    var scheduler: TestCoroutineScheduler? = null
    private var offsetMillis: Long = startAtMillis

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this

    override fun instant(): Instant {
        val scheduler = scheduler
        return Instant.ofEpochMilli(
            if (scheduler != null) offsetMillis + scheduler.currentTime else offsetMillis,
        )
    }
}
